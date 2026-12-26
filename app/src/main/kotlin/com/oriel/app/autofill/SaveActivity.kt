package com.oriel.app.autofill

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.oriel.app.ui.ConfirmDialog
import com.oriel.app.ui.VaultViewModel
import com.oriel.app.ui.message
import com.oriel.vault.Problem
import com.oriel.vault.VaultException
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/** Saves a login that the vault was locked for, or that replaces a protected one. */
@AndroidEntryPoint
class SaveActivity : QuickActivity() {
    @Inject lateinit var saver: Saver

    @Inject lateinit var callers: Callers

    @Composable
    override fun Content() {
        var asked by remember { mutableStateOf<VaultViewModel.Confirmation?>(null) }
        val scope = rememberCoroutineScope()
        val key = intent.getStringExtra(KEY).orEmpty()
        val kept = remember { saver.kept(key) }

        /** `false` if it needs the master password. */
        suspend fun save(isConfirmed: Boolean): Boolean {
            if (kept == null) return true
            try {
                saver.save(kept.sent, kept.target, isConfirmed)
            } catch (error: VaultException) {
                if (error.problem != Problem.ConfirmationNeeded) toast(message(error))
                return error.problem != Problem.ConfirmationNeeded
            }
            return true
        }

        fun close() {
            saver.forget(key)
            finish()
        }
        LaunchedEffect(Unit) {
            if (save(isConfirmed = false)) {
                close()
            } else {
                val protected = kept?.let {
                    callers.loginsOf(it.target).find { item -> item.needsConfirmation }
                }
                if (protected == null) close() else asked = VaultViewModel.Confirmation(protected)
            }
        }
        asked?.let { current ->
            ConfirmDialog(
                asked = current,
                onConfirm = { password ->
                    asked = current.copy(isBusy = true, error = null)
                    scope.launch {
                        try {
                            vault.confirm(password)
                            save(isConfirmed = true)
                            close()
                        } catch (error: VaultException) {
                            asked = current.copy(isBusy = false, error = message(error, vault.retryAt))
                        }
                    }
                },
                onTyping = { asked = asked?.copy(error = null) },
                onCancel = ::close
            )
        }
    }

    private fun toast(text: String) =
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()

    companion object {
        const val KEY = "key"
    }
}
