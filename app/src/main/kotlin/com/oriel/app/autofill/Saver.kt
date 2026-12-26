package com.oriel.app.autofill

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.oriel.app.R
import com.oriel.autofill.Saving
import com.oriel.autofill.SignIn
import com.oriel.autofill.Target
import com.oriel.vault.Draft
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem
import com.oriel.vault.Problem
import com.oriel.vault.Site
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Stores what the user has signed in with. */
@Singleton
class Saver @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val callers: Callers,
    private val linked: LinkedApps,
    private val scope: CoroutineScope
) {
    class Waiting(val sent: SignIn, val target: Target)

    private val waiting = HashMap<String, Waiting>()

    /** Until the user has unlocked the vault. Only in memory, so that it is never written anywhere. */
    fun keep(sent: SignIn, target: Target): String {
        val key = UUID.randomUUID().toString()
        synchronized(waiting) { waiting[key] = Waiting(sent, target) }
        scope.launch {
            delay(KEPT_MS)
            forget(key)
        }
        return key
    }

    fun kept(key: String): Waiting? = synchronized(waiting) { waiting[key] }

    fun forget(key: String) {
        synchronized(waiting) { waiting.remove(key) }
    }

    /** Fails with [Problem.ConfirmationNeeded] if it would have to look into a protected item. */
    suspend fun save(sent: SignIn, target: Target, isConfirmed: Boolean) {
        if (vault.state.value !is VaultState.Unlocked) throw VaultException(Problem.Locked)
        val own = callers.loginsOf(target)
        val saving = Saving.of(sent, own.filter { isSameUser(it, sent) }.map { savedOf(it, isConfirmed) })
        val text = when (saving) {
            Saving.Known -> R.string.already_saved

            is Saving.Changed -> {
                val draft = vault.draft(saving.itemId, isConfirmed)
                draft[Input.Password] = sent.password
                vault.save(draft, isConfirmed)
                R.string.password_updated
            }

            Saving.New -> {
                // The user has just typed it into this app, so it belongs there.
                val typed = (target as? Target.Native)?.let { typedElsewhere(sent) }
                val id = typed ?: vault.save(draftOf(sent, target), isConfirmed = false)
                if (target is Target.Native) linked.link(target.app, id)
                if (typed == null) R.string.login_saved else R.string.already_saved
            }
        }
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        scope.launch { vault.sync() }
    }

    private fun isSameUser(item: ListedItem, sent: SignIn) =
        sent.username == null || item.subtitle.orEmpty().equals(sent.username, ignoreCase = true)

    private suspend fun savedOf(item: ListedItem, isConfirmed: Boolean) = Saving.Saved(
        item.id,
        item.subtitle.orEmpty(),
        if (vault.detail(item.id).fields.any { it.path == PASSWORD }) {
            vault.withSecret(item.id, PASSWORD, isConfirmed) { it.decodeToString() }
        } else {
            ""
        }
    )

    /** The same login, which nobody has used in this app yet. */
    private suspend fun typedElsewhere(sent: SignIn): String? {
        if (sent.username == null) return null
        return vault.items.value
            .filter { it.kind == ItemKind.LOGIN && !it.needsConfirmation && isSameUser(it, sent) }
            .find { savedOf(it, isConfirmed = false).password == sent.password }?.id
    }

    private fun draftOf(sent: SignIn, target: Target) = Draft.new(ItemKind.LOGIN).apply {
        name = callers.nameOf(target)
        this[Input.Username] = sent.username.orEmpty()
        this[Input.Password] = sent.password
        sites = listOf(
            Site(
                when (target) {
                    is Target.Site -> target.origin
                    is Target.Native -> Callers.addressOf(target.app)
                }
            )
        )
    }

    private companion object {
        const val PASSWORD = "/data/login/password"
        const val KEPT_MS = 5 * 60 * 1000L
    }
}

/** After "Never" in the question of the system whether to save. */
@AndroidEntryPoint
class NeverReceiver : BroadcastReceiver() {
    @Inject lateinit var linked: LinkedApps

    override fun onReceive(context: Context, intent: Intent) {
        linked.refuse(intent.getStringExtra(WHERE) ?: return)
    }

    companion object {
        private const val WHERE = "where"

        fun intent(context: Context, key: String): Intent =
            Intent(context, NeverReceiver::class.java).putExtra(WHERE, key)
    }
}
