package com.oriel.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.oriel.agents.AgentHolder
import com.oriel.agents.MachinePairing
import com.oriel.app.R
import com.oriel.app.Settings
import com.oriel.security.SecretClipboard
import com.oriel.vault.AgentLogin
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Adds machines, and chooses what agents on them may ask for. */
@HiltViewModel
class AgentSetupViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val holder: AgentHolder,
    private val pairing: MachinePairing,
    private val clipboard: SecretClipboard,
    private val settings: Settings
) : ViewModel() {
    sealed interface Step {
        /** The user says what the machine is called. */
        data class Naming(val name: String = "", val error: String? = null) : Step

        /** `command` is `null` until the server has answered. */
        data class Waiting(val command: String? = null, val isCopied: Boolean = false) : Step

        data class Comparing(val name: String, val words: List<String>) : Step
    }

    private val mutableStep = MutableStateFlow<Step?>(null)

    /** `null` while no machine is added. */
    val step = mutableStep.asStateFlow()
    private val mutableLogins = MutableStateFlow<List<AgentLogin>?>(null)

    /** Everything that can be chosen, or `null` while the user is not choosing. */
    val logins = mutableLogins.asStateFlow()
    private var work: Job? = null
    private var code = ""
    private var isSame = CompletableDeferred<Boolean>()

    init {
        // Whoever has the phone then may be somebody else.
        viewModelScope.launch { vault.state.collect { if (it !is VaultState.Unlocked) close() } }
    }

    fun add() {
        mutableStep.value = Step.Naming()
    }

    /** Leaves whatever is open. */
    fun close() {
        work?.cancel()
        mutableStep.value = null
        mutableLogins.value = null
    }

    // Machines

    fun connect(name: String) {
        work?.cancel()
        code = MachinePairing.newCode()
        isSame = CompletableDeferred()
        mutableStep.value = Step.Waiting()
        work = viewModelScope.launch {
            val error = try {
                when (meet(name)) {
                    is MachinePairing.Result.Paired, MachinePairing.Result.Refused -> null
                    MachinePairing.Result.TooLate -> context.getString(R.string.agents_expired)
                    MachinePairing.Result.Failed -> context.getString(R.string.agents_failed)
                }
            } catch (problem: VaultException) {
                context.message(problem)
            }
            mutableStep.value = error?.let { Step.Naming(name, it) }
        }
    }

    private suspend fun meet(name: String) = coroutineScope {
        // What the server gives out for the command is only good for half a minute.
        val commands = launch {
            while (true) {
                val next = command()
                mutableStep.value = Step.Waiting(next, isCopied = false)
                delay(RENEW_MS)
            }
        }
        val result = withContext(Dispatchers.IO) {
            pairing.pair(
                code = code,
                name = name,
                now = System.currentTimeMillis(),
                compare = { words ->
                    commands.cancel()
                    mutableStep.value = Step.Comparing(name, words)
                    isSame.await()
                },
                add = holder::add
            )
        }
        commands.cancel()
        result
    }

    private suspend fun command(): String {
        val server = when (val state = vault.state.value) {
            is VaultState.Unlocked -> state.server
            else -> ""
        }
        return "oriel link --server $server --code $code --ticket ${vault.relayTicket()}"
    }

    /** With the full half minute from now on. */
    fun copy() {
        viewModelScope.launch {
            val command = try {
                command()
            } catch (_: VaultException) {
                // The one that is there may still work.
                (step.value as? Step.Waiting)?.command ?: return@launch
            }
            if (step.value !is Step.Waiting) return@launch
            clipboard.copy("oriel link", command, settings.current.value.clearClipboard)
            mutableStep.value = Step.Waiting(command, isCopied = true)
        }
    }

    /** What the user says about the words. */
    fun answer(areSame: Boolean) {
        isSame.complete(areSame)
    }

    // Logins

    fun choose() {
        viewModelScope.launch {
            try {
                mutableLogins.value = vault.agentLogins().sortedBy { it.name.lowercase() }
            } catch (_: VaultException) {
                // Locked. Nothing of this is on the screen any more.
            }
        }
    }

    fun share(login: AgentLogin, isShared: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (isShared) holder.share(login) else holder.unshare(login.itemId)
            }
        }
    }

    private companion object {
        const val RENEW_MS = 20_000L
    }
}
