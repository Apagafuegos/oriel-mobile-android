package com.oriel.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.oriel.core.stretchPin
import com.oriel.vault.KeyVault
import com.oriel.vault.readBytesOrNull
import com.oriel.vault.replaceBytes
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Opens the vault with a PIN. What it stores is useless without a key in the hardware of this
 * device, so all guessing has to happen here, where it ends after [ATTEMPTS] times.
 */
class PinUnlock(
    private val vault: KeyVault,
    /** Only for tests on an emulator, which has no such hardware. */
    private val needsHardware: Boolean = true
) {
    sealed interface Result {
        data object Done : Result

        data class Wrong(val attemptsLeft: Int) : Result

        /** Only the master password opens the vault now. */
        data object TurnedOff : Result
    }

    private val file get() = File(vault.unlockDirectory, "pin")
    private val attempts get() = File(vault.unlockDirectory, "pin-attempts")
    private val mutex = Mutex()

    val isOn get() = file.isFile

    /** `false` if this device has no hardware for it. Wipes `pin`. */
    suspend fun turnOn(pin: ByteArray): Boolean = locked(pin) {
        require(isPin(pin))
        val key = DeviceKeys.create(KeyProperties.KEY_ALGORITHM_HMAC_SHA256) { strongBox ->
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setIsStrongBoxBacked(strongBox)
                .build()
        }
        if (needsHardware && !DeviceKeys.isInHardware(key)) {
            forget()
            return@locked false
        }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val exported = vault.exportKey()
        try {
            val sealed = DeviceKeys.seal(DeviceKeys.encrypting(wrappingKey(key, pin, salt)), exported)
            attempts.replaceBytes(byteArrayOf(0))
            file.replaceBytes(salt + sealed)
        } finally {
            exported.fill(0)
        }
        true
    }

    /** Wipes `pin`, which has to be one: no attempt gets lost on anything else. */
    suspend fun unlock(pin: ByteArray): Result = locked(pin) {
        require(isPin(pin))
        val stored = file.readBytesOrNull()
        // Without its file, somebody has tampered with the number.
        val used = attempts.readBytesOrNull()?.singleOrNull()?.toInt() ?: ATTEMPTS
        val key = DeviceKeys.find(ALIAS)
        if (stored == null || key == null || used !in 0..<ATTEMPTS) {
            forget()
            return@locked Result.TurnedOff
        }
        // Counted before it is tried, so that ending the app does not give another one.
        attempts.replaceBytes(byteArrayOf((used + 1).toByte()))
        val salt = stored.copyOf(SALT_BYTES)
        val sealed = stored.copyOfRange(SALT_BYTES, stored.size)
        val exported = try {
            DeviceKeys.open(DeviceKeys.decrypting(wrappingKey(key, pin, salt), sealed), sealed)
        } catch (_: GeneralSecurityException) {
            val left = ATTEMPTS - used - 1
            if (left > 0) return@locked Result.Wrong(left)
            forget()
            return@locked Result.TurnedOff
        }
        attempts.replaceBytes(byteArrayOf(0))
        vault.unlockWithKey(exported)
        Result.Done
    }

    suspend fun turnOff() = locked { forget() }

    private fun forget() {
        file.delete()
        attempts.delete()
        DeviceKeys.delete(ALIAS)
    }

    private fun wrappingKey(key: SecretKey, pin: ByteArray, salt: ByteArray): SecretKey {
        val stretched = stretchPin(pin, salt)
        val mac = Mac.getInstance("HmacSHA256").apply { init(key) }
        val raw = mac.doFinal(stretched)
        try {
            return SecretKeySpec(raw, "AES")
        } finally {
            stretched.fill(0)
            raw.fill(0)
        }
    }

    private suspend fun <R> locked(pin: ByteArray? = null, run: suspend () -> R): R = try {
        mutex.withLock { withContext(Dispatchers.IO) { run() } }
    } finally {
        pin?.fill(0)
    }

    companion object {
        const val ATTEMPTS = 5
        const val MIN_DIGITS = 6
        private const val SALT_BYTES = 32
        private const val ALIAS = "oriel.pin"

        fun isPin(pin: ByteArray) = pin.size >= MIN_DIGITS && pin.all { it in '0'.code..'9'.code }
    }
}
