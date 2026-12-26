package com.oriel.app.passkeys

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.BiometricPromptData
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.oriel.app.autofill.Callers
import com.oriel.app.autofill.Marks
import com.oriel.autofill.App
import com.oriel.autofill.PasskeyMessages
import com.oriel.autofill.PasskeyMessages.Verification
import com.oriel.autofill.Target
import com.oriel.vault.VaultGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Who asks for a credential. */
sealed interface Asking {
    val target: Target

    /** A trusted browser, for the site at `origin`. */
    class Browser(val origin: String, override val target: Target.Site) : Asking

    class Native(val app: App) : Asking {
        override val target = Target.Native(app)
    }
}

/** Which credentials of the vault go to whom. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Singleton
class Offers @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val callers: Callers
) {
    /** `null` for an app that speaks for websites without being a trusted browser. */
    fun askingOf(info: CallingAppInfo): Asking? {
        if (!info.isOriginPopulated()) return callers.appOf(info.packageName)?.let(Asking::Native)
        val origin = try {
            info.getOrigin(callers.browserList)
        } catch (_: IllegalStateException) {
            null
        }?.trimEnd('/') ?: return null
        val (scheme, rest) = origin.split("://").takeIf { it.size == 2 } ?: return null
        return Asking.Browser(origin, Target.Site(scheme, rest.substringBefore('/').substringBefore(':')))
    }

    /** Whether the site lets this app use its passkeys. The core checks the origin of a browser. */
    suspend fun mayUse(site: String, asking: Asking) = when (asking) {
        is Asking.Browser -> true
        is Asking.Native -> callers.connects(site, asking.app)
    }

    /** With the vault open. */
    suspend fun answer(request: BeginGetCredentialRequest): BeginGetCredentialResponse {
        val asking = request.callingAppInfo?.let(::askingOf) ?: return BeginGetCredentialResponse()
        val marks = Marks(context)
        val entries = request.beginGetCredentialOptions.flatMap { option ->
            when (option) {
                is BeginGetPublicKeyCredentialOption -> passkeys(option, asking, marks)
                is BeginGetPasswordOption -> passwords(option, asking, marks)
                else -> emptyList()
            }
        }
        return BeginGetCredentialResponse(entries)
    }

    private suspend fun passkeys(
        option: BeginGetPublicKeyCredentialOption,
        asking: Asking,
        marks: Marks
    ): List<CredentialEntry> {
        val site = PasskeyMessages.siteOf(option.requestJson) ?: return emptyList()
        val found = vault.passkeys(site, PasskeyMessages.allowedIn(option.requestJson))
        if (found.isEmpty() || !mayUse(site, asking)) return emptyList()
        val prompt = promptFor(PasskeyMessages.verificationIn(option.requestJson))
        return found.mapNotNull { passkey ->
            val item = vault.items.value.find { it.id == passkey.itemId } ?: return@mapNotNull null
            PublicKeyCredentialEntry.Builder(
                context,
                passkey.userName ?: passkey.userDisplayName ?: passkey.itemName,
                intent(item.id, passkey.credentialId),
                option
            )
                .setDisplayName(passkey.itemName)
                .setIcon(withContext(Dispatchers.Default) { marks.of(item) })
                .setAutoSelectAllowed(false)
                .apply {
                    // A protected item asks for the master password anyway.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                        !item.needsConfirmation
                    ) {
                        prompt?.let(::setBiometricPromptData)
                    }
                }
                .build()
        }
    }

    private suspend fun passwords(
        option: BeginGetPasswordOption,
        asking: Asking,
        marks: Marks
    ): List<CredentialEntry> = callers.loginsOf(asking.target).filter {
        val name = it.subtitle
        !name.isNullOrEmpty() && (option.allowedUserIds.isEmpty() || name in option.allowedUserIds)
    }.map { item ->
        PasswordCredentialEntry(
            context = context,
            username = item.subtitle.orEmpty(),
            pendingIntent = intent(item.id, null),
            beginGetPasswordOption = option,
            displayName = item.name,
            icon = withContext(Dispatchers.Default) { marks.of(item) },
            isAutoSelectAllowed = false
        )
    }

    /** Lets the list of the system check the fingerprint itself. */
    private fun promptFor(verification: Verification): BiometricPromptData? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
        if (verification == Verification.Discouraged || !UserCheck.isPossible(context)) return null
        return BiometricPromptData(allowedAuthenticators = UserCheck.WAYS)
    }

    private fun intent(itemId: String, credentialId: String?) = pending(
        Intent(context, UseCredentialActivity::class.java)
            .putExtra(UseCredentialActivity.ITEM, itemId)
            .putExtra(UseCredentialActivity.CREDENTIAL, credentialId)
    )

    /** The system adds the request to it, so it has to be mutable. It only leads into this app. */
    fun pending(intent: Intent): PendingIntent = PendingIntent.getActivity(
        context,
        codes.incrementAndGet(),
        intent,
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
    )

    private companion object {
        val codes = AtomicInteger(SecureRandom().nextInt())
    }
}

/** Whether it is really the user of this phone. */
object UserCheck {
    const val WAYS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun isPossible(context: Context) =
        BiometricManager.from(context).canAuthenticate(WAYS) == BiometricManager.BIOMETRIC_SUCCESS
}
