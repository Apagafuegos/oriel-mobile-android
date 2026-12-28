package com.oriel.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/** Keys that never leave the hardware of this device. */
internal object DeviceKeys {
    private const val PROVIDER = "AndroidKeyStore"
    private const val TAG_BITS = 128
    const val IV_BYTES = 12

    /** In the security chip if there is one, otherwise in the trusted part of the processor. */
    fun create(algorithm: String, spec: (strongBox: Boolean) -> KeyGenParameterSpec): SecretKey {
        val generator = KeyGenerator.getInstance(algorithm, PROVIDER)
        return try {
            generator.init(spec(true))
            generator.generateKey()
        } catch (_: StrongBoxUnavailableException) {
            generator.init(spec(false))
            generator.generateKey()
        }
    }

    /** `null` if there is none, or the system has invalidated it. */
    fun find(alias: String): SecretKey? = try {
        store().getKey(alias, null) as? SecretKey
    } catch (_: GeneralSecurityException) {
        null
    }

    /** Also if the system does not let anybody use it any more. */
    fun isThere(alias: String) = store().containsAlias(alias)

    fun delete(alias: String) = store().deleteEntry(alias)

    fun isInHardware(key: SecretKey): Boolean {
        val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER)
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            return info.isInsideSecureHardware
        }
        return info.securityLevel in setOf(
            KeyProperties.SECURITY_LEVEL_STRONGBOX,
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
            KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE
        )
    }

    /**
     * A new key that the hardware releases for one use after a strong biometric, and never again once
     * somebody adds another one. `null` if this phone cannot do that.
     */
    fun createForBiometric(alias: String, needsHardware: Boolean): Cipher? = try {
        val key = create(KeyProperties.KEY_ALGORITHM_AES) { strongBox ->
            val spec = aes(alias, strongBox)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
            // Before API 30, asking for every use already meant a strong biometric.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            }
            spec.build()
        }
        if (needsHardware && !isInHardware(key)) {
            delete(alias)
            null
        } else {
            encrypting(key)
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        // Some phones fail here although they said that they can do it.
        null
    }

    fun aes(alias: String, strongBox: Boolean): KeyGenParameterSpec.Builder {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenParameterSpec.Builder(alias, purposes)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setIsStrongBoxBacked(strongBox)
    }

    fun encrypting(key: SecretKey): Cipher = gcm().apply { init(Cipher.ENCRYPT_MODE, key) }

    fun decrypting(key: SecretKey, sealed: ByteArray): Cipher =
        gcm().apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES)) }

    /** The IV and what `cipher` makes of `bytes`. */
    fun seal(cipher: Cipher, bytes: ByteArray): ByteArray = cipher.iv + cipher.doFinal(bytes)

    fun open(cipher: Cipher, sealed: ByteArray): ByteArray =
        cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)

    private fun gcm() = Cipher.getInstance("AES/GCM/NoPadding")

    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }
}
