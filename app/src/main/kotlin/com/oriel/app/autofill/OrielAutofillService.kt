package com.oriel.app.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillContext
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.util.Log
import android.view.autofill.AutofillId
import androidx.annotation.RequiresApi
import com.oriel.app.AutoLock
import com.oriel.app.R
import com.oriel.autofill.Classifier
import com.oriel.autofill.FieldKind
import com.oriel.autofill.Form
import com.oriel.autofill.FormReader
import com.oriel.autofill.Lexicon
import com.oriel.autofill.Purpose
import com.oriel.autofill.SignIn
import com.oriel.autofill.Target
import com.oriel.autofill.toNodes
import com.oriel.design.R as D
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.Problem
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Understands the forms of other apps. */
@Singleton
class Forms @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val reader by lazy {
        val words = context.resources.openRawResource(D.raw.oriel_lexicon).bufferedReader().use {
            it.readText()
        }
        FormReader(Classifier(Lexicon.read(words)))
    }

    suspend fun read(shown: FillContext): Form? =
        withContext(Dispatchers.Default) { reader.read(shown.structure.toNodes()) }
}

/**
 * Offers what is in the vault to other apps. Its answers never have secrets: every suggestion leads to
 * [FillActivity], which gets them after the user has chosen.
 */
@AndroidEntryPoint
class OrielAutofillService : AutofillService() {
    @Inject lateinit var vault: VaultGateway

    @Inject lateinit var autoLock: AutoLock

    @Inject lateinit var forms: Forms

    @Inject lateinit var callers: Callers

    @Inject lateinit var linked: LinkedApps

    @Inject lateinit var saver: Saver

    @Inject lateinit var scope: CoroutineScope

    // Filling

    override fun onFillRequest(
        request: FillRequest,
        cancellation: CancellationSignal,
        callback: FillCallback
    ) {
        val work = scope.launch {
            val answer = safely { withTimeoutOrNull(LIMIT_MS) { answer(request) } }
            if (!cancellation.isCanceled) callback.onSuccess(answer)
        }
        cancellation.setOnCancelListener { work.cancel() }
    }

    private suspend fun answer(request: FillRequest): FillResponse? {
        val shown = request.fillContexts.last()
        val asking = shown.structure.activityComponent.packageName
        if (asking == packageName || vault.state.value is VaultState.SignedOut) return null
        val form = forms.read(shown) ?: return null
        val target = callers.targetOf(asking, form.webDomain, form.webScheme) ?: return null
        autoLock.lockIfLate()

        val response = FillResponse.Builder()
        val ask = Ask.of(form, asking)
        if (ask != null) {
            val inline = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                request.inlineSuggestionsRequest
            } else {
                null
            }
            val drawn = Suggestions(this, inline)
            offers(ask, target, drawn.room).forEachIndexed { position, offer ->
                response.addDataset(drawn.toDataset(ask, offer, position))
            }
        }
        val isCompatible = request.flags and FillRequest.FLAG_COMPATIBILITY_MODE_REQUEST != 0
        val saving = savingOf(form, target, isCompatible)
        if (ask == null && saving == null) return null
        saving?.let(response::setSaveInfo)
        return response.build()
    }

    private suspend fun offers(ask: Ask, target: Target, room: Int): List<Suggestion> {
        val marks = Marks(this)
        if (vault.state.value !is VaultState.Unlocked) {
            return listOf(open(ask, null, getString(D.string.oriel_unlock_title), marks))
        }
        if (ask.purpose == Purpose.NewPassword) {
            return listOf(open(ask, null, getString(R.string.generator_new), marks))
        }
        val items = when (ask.purpose) {
            Purpose.Card -> vault.items.value.filter {
                it.kind == ItemKind.PAYMENT_CARD
            }.sortedBy { !it.isFavorite }

            Purpose.Identity -> vault.items.value.filter { it.kind == ItemKind.IDENTITY }

            else -> callers.loginsOf(target)
        }
        // Nothing to look for.
        if (items.isEmpty() && ask.purpose != Purpose.Login) return emptyList()
        val offered = withContext(Dispatchers.Default) {
            items.take((room - 1).coerceIn(1, MOST)).map { of(ask, it, marks) }
        }
        return offered + open(ask, null, getString(R.string.search_vault), marks)
    }

    private fun of(ask: Ask, item: ListedItem, marks: Marks) = Suggestion(
        title = item.name,
        subtitle = item.subtitle?.takeIf { it.isNotEmpty() && it != item.name },
        mark = marks.of(item),
        onChoose = FillActivity.intent(this, requests.incrementAndGet(), ask, item.id)
    )

    private fun open(ask: Ask, itemId: String?, title: String, marks: Marks) = Suggestion(
        title = title,
        subtitle = null,
        mark = marks.of(R.drawable.logo_mark),
        onChoose = FillActivity.intent(this, requests.incrementAndGet(), ask, itemId)
    )

    // Saving

    private fun savingOf(form: Form, target: Target, isCompatible: Boolean): SaveInfo? {
        if (LinkedApps.keyOf(target) in linked.refused) return null
        val fields = form.fields.filter { it.kind != null && !it.isAmbiguous }
        fun idsOf(kinds: List<FieldKind>) =
            fields.filter { it.kind in kinds }.map { it.node.key as AutofillId }.toTypedArray()

        val passwords = idsOf(NEW_PASSWORDS).ifEmpty { idsOf(listOf(FieldKind.CurrentPassword)) }
        val names = idsOf(Classifier.IDENTIFIERS)
        // In the other mode, nobody says reliably what is visible.
        val flags = if (isCompatible) 0 else SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE
        val builder = when {
            passwords.isNotEmpty() -> {
                val type = SaveInfo.SAVE_DATA_TYPE_USERNAME or SaveInfo.SAVE_DATA_TYPE_PASSWORD
                SaveInfo.Builder(type, passwords.sliceArray(0..0)).setFlags(flags)
                    .also { if (names.isNotEmpty()) it.setOptionalIds(names) }
            }

            // The password is on the next screen.
            names.isNotEmpty() && form.purpose == Purpose.Login ->
                SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_USERNAME, names.sliceArray(0..0))
                    .setFlags(flags or SaveInfo.FLAG_DELAY_SAVE)

            else -> return null
        }
        builder.setDescription(callers.nameOf(target))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) letRefuse(builder, target)
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun letRefuse(builder: SaveInfo.Builder, target: Target) {
        val never = PendingIntent.getBroadcast(
            this,
            requests.incrementAndGet(),
            NeverReceiver.intent(this, LinkedApps.keyOf(target)),
            ONE_USE
        )
        builder.setNegativeAction(SaveInfo.NEGATIVE_BUTTON_STYLE_NEVER, never.intentSender)
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        scope.launch {
            val next = safely { save(request) }
            if (next == null) callback.onSuccess() else callback.onSuccess(next.intentSender)
        }
    }

    /** Stores it, or returns the window that can. */
    private suspend fun save(request: SaveRequest): PendingIntent? {
        val read = request.fillContexts.mapNotNull { forms.read(it) }
        val asking = request.fillContexts.last().structure.activityComponent.packageName
        val form = read.lastOrNull() ?: return null
        val target = callers.targetOf(asking, form.webDomain, form.webScheme) ?: return null
        // What was typed on another website does not belong to this one.
        val sent = SignIn.of(read.filter { it.webDomain == form.webDomain }) ?: return null
        autoLock.lockIfLate()
        return try {
            saver.save(sent, target, isConfirmed = false)
            null
        } catch (error: VaultException) {
            if (error.problem != Problem.Locked && error.problem != Problem.ConfirmationNeeded) throw error
            val key = saver.keep(sent, target)
            val intent = Intent(this, SaveActivity::class.java).putExtra(SaveActivity.KEY, key)
            PendingIntent.getActivity(this, requests.incrementAndGet(), intent, ONE_USE)
        }
    }

    /** Whatever goes wrong here must not disturb the other app. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> safely(run: suspend () -> T?): T? = try {
        run()
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (error: Exception) {
        // Its message could have something of the form.
        Log.w("Oriel", "No autofill: ${error.javaClass.name}")
        null
    }

    private companion object {
        /** After five seconds, Android gives up. */
        const val LIMIT_MS = 4000L
        const val MOST = 5
        val NEW_PASSWORDS = listOf(FieldKind.NewPassword, FieldKind.ConfirmPassword)

        /** Two that differ only in their extras would be the same. A new process does not start again. */
        val requests = AtomicInteger(SecureRandom().nextInt())
    }
}
