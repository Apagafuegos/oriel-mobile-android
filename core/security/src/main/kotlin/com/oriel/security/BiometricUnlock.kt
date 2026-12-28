package com.oriel.security

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.fragment.app.FragmentActivity
import com.oriel.vault.KeyVault
import com.oriel.vault.readBytesOrNull
import com.oriel.vault.replaceBytes
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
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
        val released = askForBiometric(activity, cipher, title, cancel) ?: return false
        val key = vault.exportKey()
        try {
            withContext(Dispatchers.IO) { file.replaceBytes(DeviceKeys.seal(released, key)) }
        } finally {
            key.fill(0)
        }
        return true
    }

    private fun newCipher() = DeviceKeys.createForBiometric(ALIAS, needsHardware)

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
        val released = askForBiometric(activity, cipher, title, cancel) ?: return false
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

    private companion object {
        const val ALIAS = "oriel.biometric"
    }
}
