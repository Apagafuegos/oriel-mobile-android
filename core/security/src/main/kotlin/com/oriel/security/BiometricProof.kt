package com.oriel.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.fragment.app.FragmentActivity
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Proves that the user is there and wants exactly this. As with [BiometricUnlock], the answer of the
 * prompt alone proves nothing: the hardware has to work on the facts, which it does once for each
 * strong biometric.
 */
class BiometricProof(
    context: Context,
    /** Only for tests on an emulator, which has no such hardware. */
    private val needsHardware: Boolean = true
) {
    enum class Result {
        Proven,
        Cancelled,

        /** Biometrics are new or have changed, so somebody else may have added theirs. */
        PasswordNeeded
    }

    private val manager = BiometricManager.from(context)

    val isAvailable
        get() = manager.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    suspend fun prove(
        activity: FragmentActivity,
        title: String,
        text: String,
        cancel: String,
        facts: ByteArray
    ): Result {
        val cipher = withContext(Dispatchers.IO) { cipher() } ?: return Result.PasswordNeeded
        val released = askForBiometric(activity, cipher, title, cancel, text) ?: return Result.Cancelled
        return try {
            withContext(Dispatchers.IO) { released.doFinal(facts) }
            Result.Proven
        } catch (_: GeneralSecurityException) {
            Result.PasswordNeeded
        }
    }

    /** After the master password: from now on, the biometrics of this moment count. */
    suspend fun trustAgain() = withContext(Dispatchers.IO) {
        DeviceKeys.delete(ALIAS)
        if (isAvailable) DeviceKeys.createForBiometric(ALIAS, needsHardware)
        Unit
    }

    private fun cipher(): Cipher? {
        if (!DeviceKeys.isThere(ALIAS)) return null
        return try {
            DeviceKeys.find(ALIAS)?.let(DeviceKeys::encrypting)
        } catch (_: GeneralSecurityException) {
            // Such as after somebody has added a finger.
            null
        }
    }

    private companion object {
        const val ALIAS = "oriel.agents.proof"
    }
}
