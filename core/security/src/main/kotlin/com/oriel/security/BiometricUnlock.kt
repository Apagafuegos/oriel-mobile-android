package com.oriel.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.oriel.vault.KeyVault
import com.oriel.vault.readBytesOrNull
import com.oriel.vault.replaceBytes
import java.io.File
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.Cipher
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Opens the vault with a key that the hardware releases for one use after a strong biometric. The
 * answer of the prompt alone opens nothing.
 */
class BiometricUnlock(
    context: Context,
    private val vault: KeyVault,
    /** Only for tests on an emulator, which has no such hardware. */
    private val needsHardware: Boolean = true
) {
    enum class Availability { Ready, NotEnrolled, WeakOnly, None }

    private val manager = BiometricManager.from(context)
    private val file get() = File(vault.unlockDirectory, "biometric")

    val isOn get() = file.isFile

    fun availability(): Availability = when (manager.canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> Availability.Ready

        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
            if (hasWeak()) Availability.WeakOnly else Availability.NotEnrolled

        else -> if (hasWeak()) Availability.WeakOnly else Availability.None
    }

    private fun hasWeak() = manager.canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

    /** Asks for a biometric and stores the key of the open vault. `false` if this is not possible. */
    suspend fun turnOn(activity: FragmentActivity, title: String, cancel: String): Boolean {
        val cipher = withContext(Dispatchers.IO) { newCipher() } ?: return false
        val released = ask(activity, cipher, title, cancel) ?: return false
        val key = vault.exportKey()
        try {
            withContext(Dispatchers.IO) { file.replaceBytes(DeviceKeys.seal(released, key)) }
        } finally {
            key.fill(0)
        }
        return true
    }

    private fun newCipher(): Cipher? = try {
        val key = DeviceKeys.create(KeyProperties.KEY_ALGORITHM_AES) { strongBox ->
            val spec = DeviceKeys.aes(ALIAS, strongBox)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
            // Before API 30, asking for every use already meant a strong biometric.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            }
            spec.build()
        }
        if (needsHardware && !DeviceKeys.isInHardware(key)) {
            DeviceKeys.delete(ALIAS)
            null
        } else {
            DeviceKeys.encrypting(key)
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        // Some phones fail here although they said that they can do it.
        null
    }

    /**
     * Asks for a biometric and opens the vault. `false` if the user cancels, or if biometrics have
     * changed, which turns this off.
     */
    suspend fun unlock(activity: FragmentActivity, title: String, cancel: String): Boolean {
        val sealed = withContext(Dispatchers.IO) { file.readBytesOrNull() } ?: return false
        val cipher = withContext(Dispatchers.IO) { cipherFor(sealed) }
        if (cipher == null) {
            turnOff()
            return false
        }
        val released = ask(activity, cipher, title, cancel) ?: return false
        val key = try {
            withContext(Dispatchers.IO) { DeviceKeys.open(released, sealed) }
        } catch (_: GeneralSecurityException) {
            turnOff()
            return false
        }
        vault.unlockWithKey(key)
        return true
    }

    private fun cipherFor(sealed: ByteArray): Cipher? = try {
        DeviceKeys.find(ALIAS)?.let { DeviceKeys.decrypting(it, sealed) }
    } catch (_: KeyPermanentlyInvalidatedException) {
        null
    } catch (_: GeneralSecurityException) {
        null
    }

    fun turnOff() {
        file.delete()
        DeviceKeys.delete(ALIAS)
    }

    private suspend fun ask(
        activity: FragmentActivity,
        cipher: Cipher,
        title: String,
        cancel: String
    ): Cipher? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { waiting ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                    waiting.resume(result.cryptoObject?.cipher)

                override fun onAuthenticationError(code: Int, message: CharSequence) = waiting.resume(null)
            }
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setNegativeButtonText(cancel)
                .setAllowedAuthenticators(BIOMETRIC_STRONG)
                .setConfirmationRequired(false)
                .build()
            waiting.invokeOnCancellation { prompt.cancelAuthentication() }
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }
    }

    private companion object {
        const val ALIAS = "oriel.biometric"
    }
}
