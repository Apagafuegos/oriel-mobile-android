package com.oriel.app.passkeys

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotAllowedError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.provider.ProviderCreateCredentialRequest
import androidx.credentials.provider.ProviderGetCredentialRequest
import androidx.lifecycle.lifecycleScope
import com.oriel.app.autofill.Contents
import com.oriel.app.autofill.QuickActivity
import com.oriel.app.autofill.Saver
import com.oriel.app.ui.ConfirmDialog
import com.oriel.app.ui.VaultViewModel
import com.oriel.app.ui.message
import com.oriel.autofill.FieldKind
import com.oriel.autofill.PasskeyCaller
import com.oriel.autofill.PasskeyMessages
import com.oriel.autofill.PasskeyMessages.Verification
import com.oriel.autofill.SignIn
import com.oriel.design.R as D
import com.oriel.vault.ListedItem
import com.oriel.vault.VaultException
import com.oriel.vault.VaultState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** Opens the vault, and then the list of the system again. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class UnlockForCredentialsActivity : QuickActivity() {
    @Inject lateinit var offers: Offers

    @Composable
    override fun Content() = LaunchedEffect(Unit) {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent)
        val answer = try {
            request?.let { offers.answer(it) }
        } catch (_: VaultException) {
            null
        }
        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, answer ?: BeginGetCredentialResponse())
        setResult(RESULT_OK, result)
        finish()
    }
}

/** What both of the following need: the user has to prove who they are, in one way or another. */
abstract class CheckingActivity : QuickActivity() {
    /** The user has just opened the vault with a password, a PIN or a biometric. */
    private var hasUnlocked = false

    protected var asked by mutableStateOf<VaultViewModel.Confirmation?>(null)
    private var confirmed: CompletableDeferred<Boolean>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasUnlocked = vault.state.value is VaultState.Locked
    }

    @Composable
    override fun Content() {
        LaunchedEffect(Unit) { answer() }
        asked?.let {
            ConfirmDialog(
                asked = it,
                onConfirm = ::confirm,
                onTyping = { asked = asked?.copy(error = null) },
                onCancel = { confirmed?.complete(false) }
            )
        }
    }

    protected abstract suspend fun answer()

    /** Asks for the master password. */
    protected suspend fun askForPassword(item: ListedItem?): Boolean {
        val waiting = CompletableDeferred<Boolean>().also { confirmed = it }
        asked = VaultViewModel.Confirmation(item)
        return waiting.await().also { asked = null }
    }

    private fun confirm(password: ByteArray) {
        val current = asked?.takeIf { !it.isBusy } ?: return
        asked = current.copy(isBusy = true, error = null)
        lifecycleScope.launch {
            try {
                vault.confirm(password)
                confirmed?.complete(true)
            } catch (error: VaultException) {
                asked = current.copy(isBusy = false, error = message(error, vault.retryAt))
            }
        }
    }

    /**
     * Whether the user is verified, for the site. `null` if they did not want to. `isDone` if the system
     * has done it already.
     */
    protected suspend fun verify(wanted: Verification, isDone: Boolean): Boolean? = when {
        isDone || hasUnlocked -> true
        wanted == Verification.Discouraged -> false
        UserCheck.isPossible(this) -> if (prompt()) true else null
        wanted == Verification.Required -> if (askForPassword(null)) true else null
        else -> false
    }

    private suspend fun prompt(): Boolean = suspendCancellableCoroutine { waiting ->
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                waiting.resume(true)

            override fun onAuthenticationError(code: Int, message: CharSequence) = waiting.resume(false)
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback)
        waiting.invokeOnCancellation { prompt.cancelAuthentication() }
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(D.string.oriel_reprompt_title))
                .setAllowedAuthenticators(UserCheck.WAYS)
                .setConfirmationRequired(false)
                .build()
        )
    }

    /** Runs `block`, and gives everything that goes wrong to the app that asked. */
    @Suppress("TooGenericExceptionCaught")
    protected suspend fun reporting(onError: (Intent, Exception) -> Unit, block: suspend (Intent) -> Unit) {
        val result = Intent()
        try {
            block(result)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("Oriel", "No credential: ${error.javaClass.name}")
            onError(result, error)
        }
        setResult(RESULT_OK, result)
        finish()
    }
}

/** Signs in with the passkey or the password that the user has chosen in the list. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class UseCredentialActivity : CheckingActivity() {
    @Inject lateinit var offers: Offers

    @Inject lateinit var contents: Contents

    override suspend fun answer() = reporting(
        { result, error ->
            val reason = error as? GetCredentialException ?: GetCredentialUnknownException()
            PendingIntentHandler.setGetCredentialException(result, reason)
        }
    ) { result ->
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
        val item = vault.items.value.find { it.id == intent.getStringExtra(ITEM) }
        if (request == null || item == null) throw GetCredentialUnknownException()
        val isConfirmed = item.needsConfirmation
        if (isConfirmed && !askForPassword(item)) throw GetCredentialCancellationException()
        val credential = intent.getStringExtra(CREDENTIAL)?.let { passkey(request, item, it, isConfirmed) }
            ?: password(item, isConfirmed)
        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(credential))
    }

    private suspend fun passkey(
        request: ProviderGetCredentialRequest,
        item: ListedItem,
        credentialId: String,
        isConfirmed: Boolean
    ): PublicKeyCredential {
        val option = request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().single()
        val asking = offers.askingOf(request.callingAppInfo)
        val site = PasskeyMessages.siteOf(option.requestJson)
        if (asking == null || site == null || !offers.mayUse(site, asking)) {
            throw GetPublicKeyCredentialDomException(NotAllowedError())
        }
        val caller = when (asking) {
            is Asking.Native -> PasskeyCaller.ofApp(asking.app, isNew = false, option.requestJson)

            is Asking.Browser -> option.clientDataHash?.let { PasskeyCaller.ofBrowser(asking.origin, it) }
                ?: PasskeyCaller.ofBrowser(asking.origin, isNew = false, option.requestJson)
        } ?: throw GetPublicKeyCredentialDomException(NotAllowedError())
        val isDone = isConfirmed || request.biometricPromptResult?.isSuccessful == true
        val isVerified = verify(PasskeyMessages.verificationIn(option.requestJson), isDone)
            ?: throw GetCredentialCancellationException()
        val asked = PasskeyMessages.getRequest(option.requestJson, caller, isVerified)
        val used = vault.usePasskey(item.id, credentialId, asked)
        return PublicKeyCredential(PasskeyMessages.getResponse(used, caller))
    }

    private suspend fun password(item: ListedItem, isConfirmed: Boolean): PasswordCredential {
        val values = contents.of(item.id, setOf(FieldKind.Username, FieldKind.CurrentPassword), isConfirmed)
        val password = values[FieldKind.CurrentPassword] ?: throw GetCredentialUnknownException()
        return PasswordCredential(values[FieldKind.Username].orEmpty(), password)
    }

    companion object {
        const val ITEM = "item"
        const val CREDENTIAL = "credential"
    }
}

/** Makes a passkey, or saves a password, after the user has chosen this app for it. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class CreateCredentialActivity : CheckingActivity() {
    @Inject lateinit var offers: Offers

    @Inject lateinit var saver: Saver

    override suspend fun answer() = reporting(
        { result, error ->
            val reason = error as? CreateCredentialException ?: CreateCredentialUnknownException()
            PendingIntentHandler.setCreateCredentialException(result, reason)
        }
    ) { result ->
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
            ?: throw CreateCredentialUnknownException()
        val asking = offers.askingOf(request.callingAppInfo) ?: throw notAllowed()
        val response = when (val wanted = request.callingRequest) {
            is CreatePublicKeyCredentialRequest -> passkey(request, wanted, asking)
            is CreatePasswordRequest -> password(wanted, asking)
            else -> throw CreateCredentialUnknownException()
        }
        PendingIntentHandler.setCreateCredentialResponse(result, response)
        lifecycleScope.launch { vault.sync() }
    }

    private fun notAllowed() = CreatePublicKeyCredentialDomException(NotAllowedError())

    private suspend fun passkey(
        request: ProviderCreateCredentialRequest,
        wanted: CreatePublicKeyCredentialRequest,
        asking: Asking
    ): CreatePublicKeyCredentialResponse {
        val json = wanted.requestJson
        val site = PasskeyMessages.siteOf(json) ?: (asking as? Asking.Browser)?.target?.host
        if (site == null || !offers.mayUse(site, asking)) throw notAllowed()
        val caller = when (asking) {
            is Asking.Native -> PasskeyCaller.ofApp(asking.app, isNew = true, json)

            is Asking.Browser -> wanted.clientDataHash?.let { PasskeyCaller.ofBrowser(asking.origin, it) }
                ?: PasskeyCaller.ofBrowser(asking.origin, isNew = true, json)
        } ?: throw notAllowed()
        val excluded = PasskeyMessages.excludedIn(json)
        if (excluded.isNotEmpty() && vault.passkeys(site, excluded).isNotEmpty()) {
            throw CreatePublicKeyCredentialDomException(InvalidStateError())
        }
        val isVerified = verify(
            PasskeyMessages.verificationIn(json),
            isDone = request.biometricPromptResult?.isSuccessful == true
        ) ?: throw CreateCredentialCancellationException()
        val made = vault.createPasskey(
            homeOf(site, PasskeyMessages.userNameIn(json))?.id,
            caller.siteOrigin,
            PasskeyMessages.createRequest(json, caller, isVerified)
        )
        return CreatePublicKeyCredentialResponse(PasskeyMessages.createResponse(made, caller))
    }

    /** The login of the same user, if there is one. */
    private suspend fun homeOf(site: String, userName: String?): ListedItem? {
        if (userName == null) return null
        return vault.matches("https://$site").map { it.item }
            .find { !it.needsConfirmation && it.subtitle.equals(userName, ignoreCase = true) }
    }

    private suspend fun password(wanted: CreatePasswordRequest, asking: Asking): CreatePasswordResponse {
        val sent = SignIn(wanted.id, wanted.password)
        try {
            saver.save(sent, asking.target, isConfirmed = false)
        } catch (error: VaultException) {
            if (error.problem != com.oriel.vault.Problem.ConfirmationNeeded) throw error
            if (!askForPassword(null)) throw CreateCredentialCancellationException()
            saver.save(sent, asking.target, isConfirmed = true)
        }
        return CreatePasswordResponse()
    }
}
