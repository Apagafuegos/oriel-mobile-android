package com.oriel.app.autofill

import android.content.Context
import android.os.Build
import android.service.autofill.Dataset
import android.widget.Toast
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.oriel.app.R
import com.oriel.app.Settings
import com.oriel.app.ui.Maker
import com.oriel.app.ui.VaultViewModel
import com.oriel.app.ui.message
import com.oriel.autofill.FieldKind
import com.oriel.autofill.Purpose
import com.oriel.autofill.Target
import com.oriel.design.R as D
import com.oriel.security.SecretClipboard
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Finds what a form gets, and asks where something could be wrong. */
@HiltViewModel
class FillViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val callers: Callers,
    private val linked: LinkedApps,
    private val contents: Contents,
    private val clipboard: SecretClipboard,
    private val settings: Settings
) : ViewModel() {
    /** What to choose from. */
    data class Choices(
        val target: String,
        val likely: List<ListedItem>,
        val others: List<ListedItem>,
        val query: String = ""
    ) {
        val found get() = VaultViewModel.found(likely + others, query)
    }

    /** A question before something goes where it was not saved for. */
    class Warning(val text: String, val action: String, val item: ListedItem)

    /** A new password. `replaces` is the login that it can be stored in at once. */
    class Making(val target: String, val maker: Maker, val replaces: ListedItem?)

    data class State(
        val choices: Choices? = null,
        val making: Making? = null,
        val warning: Warning? = null,
        val confirmation: VaultViewModel.Confirmation? = null,
        val note: String? = null,
        /** Closes the window. */
        val answer: Dataset? = null,
        val isOver: Boolean = false
    )

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private var ask: Ask? = null
    private var target: Target? = null

    /** What to do after the master password. */
    private var next: (suspend () -> Unit)? = null

    /** With the item that the user has chosen already, if any. */
    fun start(ask: Ask, itemId: String?) {
        if (this.ask != null) return
        this.ask = ask
        run {
            val target = callers.targetOf(ask.packageName, ask.webDomain, ask.webScheme)
            this.target = target
            if (target == null) {
                mutable.update { it.copy(isOver = true) }
                return@run
            }
            val own = ownOf(ask, target)
            val chosen = vault.items.value.find { it.id == itemId } ?: own.singleOrNull()
                // The user wants to look for another one, and has seen this one.
                .takeIf { itemId == null && wasLocked }
            when {
                ask.purpose == Purpose.NewPassword -> make(target, own.takeIf { ask.isChange }.orEmpty())
                chosen != null -> choose(chosen)
                else -> list(target, own)
            }
        }
    }

    /** The vault had to be opened first, so nobody has seen any suggestions yet. */
    var wasLocked = false

    private suspend fun ownOf(ask: Ask, target: Target): List<ListedItem> = when (ask.purpose) {
        Purpose.Card -> vault.items.value.filter { it.kind == ItemKind.PAYMENT_CARD }
        Purpose.Identity -> vault.items.value.filter { it.kind == ItemKind.IDENTITY }
        else -> callers.loginsOf(target)
    }

    private suspend fun list(target: Target, own: List<ListedItem>) {
        val isLogin = ask?.purpose == Purpose.Login
        val likely = if (isLogin) (own + callers.guessesFor(target)).distinctBy { it.id } else own
        val known = likely.map { it.id }.toSet()
        val others = if (isLogin) {
            vault.items.value.filter { it.kind == ItemKind.LOGIN && it.id !in known }
        } else {
            emptyList()
        }
        val choices = Choices(callers.nameOf(target), likely, VaultViewModel.found(others, ""))
        mutable.update { it.copy(choices = choices) }
    }

    fun search(query: String) = mutable.update { it.copy(choices = it.choices?.copy(query = query)) }

    fun choose(item: ListedItem) = run {
        val warning = warningAbout(item)
        if (warning == null) fill(item) else mutable.update { it.copy(warning = warning) }
    }

    private suspend fun warningAbout(item: ListedItem): Warning? {
        val target = target ?: return null
        val name = callers.nameOf(target)
        val anyway = context.getString(D.string.oriel_fill_confirm_action)
        val insecure = context.getString(D.string.oriel_fill_warn_insecure, name)
        if (item.kind != ItemKind.LOGIN) {
            val isPlain = target is Target.Site && target.scheme != "https"
            return if (isPlain) Warning(insecure, anyway, item) else null
        }
        if (callers.loginsOf(target).any { it.id == item.id }) return null
        if (target is Target.Native) {
            val question = context.getString(R.string.fill_new_app, item.name, name)
            return Warning(question, context.getString(D.string.oriel_action_fill), item)
        }
        // Saved for this website, but for its encrypted address.
        if (callers.guessesFor(target).any { it.id == item.id }) return Warning(insecure, anyway, item)
        val savedFor = item.addresses.firstOrNull()?.substringAfter("://")?.substringBefore('/')
        val text = if (savedFor == null) {
            context.getString(R.string.fill_new_site, item.name, name)
        } else {
            context.getString(D.string.oriel_fill_warn_origin_mismatch, savedFor, name)
        }
        return Warning(text, anyway, item)
    }

    fun accept() {
        val warning = mutable.value.warning ?: return
        mutable.update { it.copy(warning = null) }
        run {
            (target as? Target.Native)?.takeIf { warning.item.kind == ItemKind.LOGIN }
                ?.let { linked.link(it.app, warning.item.id) }
            fill(warning.item)
        }
    }

    fun refuse() {
        mutable.update { it.copy(warning = null, isOver = it.choices == null) }
    }

    private suspend fun fill(item: ListedItem) = confirmed(item) { isConfirmed ->
        val ask = checkNotNull(ask)
        val answer = ask.answer(context, contents.of(item.id, ask.parts, isConfirmed))
        if (answer != null && item.hasTotp && FieldKind.Totp !in ask.parts) copyCode(item, isConfirmed)
        if (answer == null) list(checkNotNull(target), ownOf(ask, checkNotNull(target)))
        mutable.update {
            // Such as a login that has only a passkey.
            val note = if (answer == null) context.getString(R.string.nothing_to_fill, item.name) else null
            it.copy(answer = answer, note = note)
        }
    }

    /** For the next page, which asks for it. */
    private suspend fun copyCode(item: ListedItem, isConfirmed: Boolean) {
        val label = context.getString(D.string.oriel_totp_code)
        clipboard.copy(label, vault.totp(item.id, isConfirmed).code, settings.current.value.clearClipboard)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(
                context,
                context.getString(D.string.oriel_clipboard_copied, label),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun make(target: Target, own: List<ListedItem>) = mutable.update {
        it.copy(making = Making(callers.nameOf(target), Maker(TextFieldState()), own.singleOrNull()))
    }

    /** Fills in the new password. The item keeps the old one in its history. */
    fun use(making: Making, isReplacing: Boolean) = run {
        val password = making.maker.made
        val finish = {
            val answer = ask?.answer(context, mapOf(FieldKind.NewPassword to password))
            mutable.update { it.copy(answer = answer, isOver = answer == null) }
        }
        val item = making.replaces?.takeIf { isReplacing }
        if (item == null) {
            finish()
        } else {
            confirmed(item) { isConfirmed ->
                val draft = vault.draft(item.id, isConfirmed)
                draft[Input.Password] = password
                vault.save(draft, isConfirmed)
                finish()
            }
        }
    }

    // Protected items

    private suspend fun confirmed(item: ListedItem, block: suspend (isConfirmed: Boolean) -> Unit) {
        if (!item.needsConfirmation) {
            block(false)
            return
        }
        next = { block(true) }
        mutable.update { it.copy(confirmation = VaultViewModel.Confirmation(item)) }
    }

    fun confirm(password: ByteArray) {
        val asked = mutable.value.confirmation?.takeIf { !it.isBusy } ?: return
        mutable.update { it.copy(confirmation = asked.copy(isBusy = true, error = null)) }
        viewModelScope.launch {
            try {
                vault.confirm(password)
                next?.invoke()
                next = null
                mutable.update { it.copy(confirmation = null) }
            } catch (error: VaultException) {
                val message = context.message(error, vault.retryAt)
                mutable.update { it.copy(confirmation = asked.copy(isBusy = false, error = message)) }
            }
        }
    }

    fun clearError() = mutable.update { it.copy(confirmation = it.confirmation?.copy(error = null)) }

    fun cancelConfirmation() {
        next = null
        mutable.update { it.copy(confirmation = null, isOver = it.choices == null && it.making == null) }
    }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: VaultException) {
                val isOver = mutable.value.choices == null && mutable.value.making == null
                mutable.update { it.copy(note = context.message(error), isOver = isOver) }
            }
        }
    }
}
