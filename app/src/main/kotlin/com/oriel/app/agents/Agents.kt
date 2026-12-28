package com.oriel.app.agents

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.oriel.agents.AgentHolder
import com.oriel.app.Settings
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps what the user wants, the vault and the service that answers agents together. */
@Singleton
class Agents @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val holder: AgentHolder,
    private val vault: VaultGateway,
    private val settings: Settings,
    private val push: UnifiedPush,
    private val scope: CoroutineScope
) : DefaultLifecycleObserver {
    /** With a core that cannot answer, a phone would only take requests away from other holders. */
    val isOffered get() = holder.isReady

    /** Whether the user wants it. */
    val wishes = settings.current.map { it.servesAgents }.distinctUntilChanged()

    val isOn get() = isOffered && settings.current.value.servesAgents

    fun start() {
        if (!isOffered) return
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        scope.launch { wishes.collectLatest { if (it) serve() else holder.turnOff() } }
        scope.launch {
            vault.state.collect {
                if (it is VaultState.SignedOut) forget()
            }
        }
        scope.launch { follow() }
    }

    /** As long as the user wants it. */
    private suspend fun serve() {
        startService()
        vault.state.distinctUntilChangedBy { it is VaultState.Unlocked }.collect {
            if (it is VaultState.Unlocked) withContext(Dispatchers.IO) { holder.onUnlocked() }
        }
    }

    /** A login may be changed or deleted here or on another device. */
    private suspend fun follow() {
        vault.items.collectLatest {
            if (vault.state.value is VaultState.Unlocked) withContext(Dispatchers.IO) { holder.refresh() }
        }
    }

    /** The user is here, and the system may have ended the service meanwhile. */
    override fun onStart(owner: LifecycleOwner) = resume()

    /** Goes on with what the user has turned on before. */
    fun resume() {
        if (!isOn) return
        startService()
        holder.nudge()
    }

    fun turnOn() = settings.update(settings.current.value.copy(servesAgents = true))

    fun turnOff() {
        holder.turnOff()
        settings.update(settings.current.value.copy(servesAgents = false))
    }

    /** Everything that agents do or may do is over when this returns. */
    fun stop() {
        holder.stopAgents()
        settings.update(settings.current.value.copy(servesAgents = false))
    }

    fun lockNow() {
        if (isOffered) holder.lockNow()
    }

    private fun forget() {
        holder.onSignedOut()
        push.turnOff()
        val current = settings.current.value
        settings.update(current.copy(servesAgents = false, usesUnifiedPush = false))
    }

    private fun startService() = try {
        ContextCompat.startForegroundService(context, AgentHolderService.intent(context))
    } catch (_: IllegalStateException) {
        // Not while the app is in the background. It goes on as soon as the user opens it.
    }
}
