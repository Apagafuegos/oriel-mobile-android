package com.oriel.app.passkeys

import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import com.oriel.app.AutoLock
import com.oriel.app.R
import com.oriel.app.autofill.Marks
import com.oriel.design.R as D
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Offers passkeys and passwords in the list of the system. What is chosen comes from an activity. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class OrielCredentialService : CredentialProviderService() {
    @Inject lateinit var vault: VaultGateway

    @Inject lateinit var autoLock: AutoLock

    @Inject lateinit var offers: Offers

    @Inject lateinit var scope: CoroutineScope

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>
    ) = answer(cancellationSignal, callback, GetCredentialUnknownException()) {
        when (vault.state.value) {
            is VaultState.SignedOut -> BeginGetCredentialResponse()

            is VaultState.Locked -> {
                val unlock = offers.pending(Intent(this, UnlockForCredentialsActivity::class.java))
                val action = AuthenticationAction(getString(D.string.oriel_unlock_title), unlock)
                BeginGetCredentialResponse(authenticationActions = listOf(action))
            }

            is VaultState.Unlocked -> offers.answer(request)
        }
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>
    ) = answer(cancellationSignal, callback, CreateCredentialUnknownException()) {
        val email = when (val state = vault.state.value) {
            is VaultState.SignedOut -> null
            is VaultState.Locked -> state.email
            is VaultState.Unlocked -> state.email
        }
        val isKnown =
            request is BeginCreatePublicKeyCredentialRequest ||
                request is BeginCreatePasswordCredentialRequest
        if (email == null || !isKnown) return@answer BeginCreateCredentialResponse()
        val entry = CreateEntry(
            accountName = email,
            pendingIntent = offers.pending(Intent(this, CreateCredentialActivity::class.java)),
            icon = Marks(this).of(R.drawable.logo_mark)
        )
        BeginCreateCredentialResponse(listOf(entry))
    }

    /** Nothing of a sign-in is kept, so there is nothing to forget. */
    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>
    ) = callback.onResult(null)

    /** Whatever goes wrong here must not disturb the other app. */
    @Suppress("TooGenericExceptionCaught")
    private fun <T, E : Throwable> answer(
        cancellation: CancellationSignal,
        callback: OutcomeReceiver<T, E>,
        otherwise: E,
        run: suspend () -> T
    ) {
        autoLock.lockIfLate()
        val work = scope.launch {
            try {
                callback.onResult(run())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("Oriel", "No credentials: ${error.javaClass.name}")
                callback.onError(otherwise)
            }
        }
        cancellation.setOnCancelListener { work.cancel() }
    }
}
