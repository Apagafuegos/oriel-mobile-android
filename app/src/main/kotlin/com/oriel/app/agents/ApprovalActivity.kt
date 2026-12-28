package com.oriel.app.agents

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.autofill.ONE_USE
import com.oriel.app.autofill.QuickActivity
import com.oriel.app.ui.ApprovalScreen
import com.oriel.app.ui.ConfirmDialog
import dagger.hilt.android.AndroidEntryPoint

/** Asks the user whether an agent may use logins. Unlocks the vault before it names any of them. */
@AndroidEntryPoint
class ApprovalActivity : QuickActivity() {
    private val model: ApprovalViewModel by viewModels()

    @Composable
    override fun Content() {
        val state by model.state.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { model.start(intent.data?.schemeSpecificPart) }
        LaunchedEffect(state.isOver) { if (state.isOver) finish() }
        val approval = state.approval ?: return
        ApprovalScreen(
            approval = approval,
            items = state.items,
            isBusy = state.isBusy,
            error = state.error,
            onLasting = model::choose,
            onAllow = { model.allow(this) },
            onDeny = model::deny,
            onClose = ::finish
        )
        state.confirmation?.let {
            ConfirmDialog(it, model::confirm, model::clearError, model::cancelConfirmation)
        }
    }

    companion object {
        fun intent(context: Context, askId: String): Intent =
            // As data and not as an extra, so that every question has a window of its own.
            Intent(context, ApprovalActivity::class.java).setData("ask:$askId".toUri())

        fun pending(context: Context, askId: String): PendingIntent =
            PendingIntent.getActivity(context, 0, intent(context, askId), ONE_USE)
    }
}
