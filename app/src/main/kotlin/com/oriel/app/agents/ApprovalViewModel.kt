package com.oriel.app.agents

import android.content.Context
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.oriel.agents.AgentHolder
import com.oriel.agents.Approval
import com.oriel.agents.Grant
import com.oriel.agents.Lasts
import com.oriel.agents.Proof
import com.oriel.app.R
import com.oriel.app.ui.VaultViewModel.Confirmation
import com.oriel.app.ui.message
import com.oriel.design.R as D
import com.oriel.security.BiometricProof
import com.oriel.vault.ListedItem
import com.oriel.vault.VaultException
import com.oriel.vault.VaultGateway
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One question of an agent. Nothing is allowed without a proof of the user for exactly that. */
@HiltViewModel
class ApprovalViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val holder: AgentHolder,
    private val vault: VaultGateway,
    private val proof: BiometricProof
) : ViewModel() {
    data class State(
        val approval: Approval? = null,
        /** The logins as they are in the vault, by their IDs. */
        val items: Map<String, ListedItem> = emptyMap(),
        val isBusy: Boolean = false,
        val error: String? = null,
        val confirmation: Confirmation? = null,
        /** There is nothing to decide any more. */
        val isOver: Boolean = false
    )

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    fun start(askId: String?) {
        if (mutable.value.approval != null) return
        val ask = holder.state.value.asks.find { it.id == askId }
        if (ask == null) {
            mutable.value = State(isOver = true)
            return
        }
        val items = vault.items.value.associateBy { it.id }
        mutable.value = State(Approval(ask), items.filterKeys { id -> ask.logins.any { it.itemId == id } })
        viewModelScope.launch {
            // The user may stop agents, or the agent may give up, while this is open.
            holder.state.collect { now ->
                if (now.asks.none { it === ask }) mutable.update { it.copy(isOver = true) }
            }
        }
    }

    fun choose(lasts: Lasts) = mutable.update { it.copy(approval = it.approval?.lasting(lasts)) }

    fun deny() {
        mutable.value.approval?.let { holder.deny(it.ask) }
        mutable.update { it.copy(isOver = true) }
    }

    fun allow(activity: FragmentActivity) = run(activity.lifecycleScope) { approval ->
        if (approval.proof(proof.isAvailable) == Proof.Password) {
            askForPassword()
            return@run
        }
        val grants = holder.draw(approval) ?: return@run
        val result = proof.prove(
            activity = activity,
            title = context.getString(D.string.oriel_agent_request_title, approval.ask.machine.name),
            text = approval.ask.logins.joinToString { it.name },
            cancel = context.getString(D.string.oriel_action_cancel),
            facts = grants.map(Grant::toBytes).reduce(ByteArray::plus)
        )
        when (result) {
            BiometricProof.Result.Proven -> approve(approval, grants)
            BiometricProof.Result.PasswordNeeded -> askForPassword()
            BiometricProof.Result.Cancelled -> Unit
        }
    }

    private fun askForPassword() = mutable.update { state ->
        val protected = state.approval?.ask?.logins?.find { it.isProtected }
        state.copy(confirmation = Confirmation(protected?.let { state.items[it.itemId] }))
    }

    fun confirm(password: ByteArray) = run { approval ->
        val asked = mutable.value.confirmation ?: return@run
        mutable.update { it.copy(confirmation = asked.copy(isBusy = true, error = null)) }
        try {
            vault.confirm(password)
        } catch (error: VaultException) {
            val message = context.message(error, vault.retryAt)
            mutable.update { it.copy(confirmation = asked.copy(isBusy = false, error = message)) }
            return@run
        }
        proof.trustAgain()
        // Cancelled while the password was checked.
        if (mutable.value.confirmation == null) return@run
        mutable.update { it.copy(confirmation = null) }
        holder.draw(approval)?.let { approve(approval, it) }
    }

    fun clearError() = mutable.update { it.copy(confirmation = it.confirmation?.copy(error = null)) }

    fun cancelConfirmation() = mutable.update { it.copy(confirmation = null) }

    private suspend fun approve(approval: Approval, grants: List<Grant>) {
        val isDone = holder.approve(approval, grants)
        mutable.update {
            if (isDone) it.copy(isOver = true) else it.copy(error = context.getString(R.string.error_server))
        }
    }

    private fun run(scope: CoroutineScope = viewModelScope, block: suspend (Approval) -> Unit) {
        val approval = mutable.value.approval ?: return
        if (mutable.value.isBusy) return
        mutable.update { it.copy(isBusy = true, error = null) }
        scope.launch {
            try {
                block(approval)
            } finally {
                mutable.update { it.copy(isBusy = false) }
            }
        }
    }
}
