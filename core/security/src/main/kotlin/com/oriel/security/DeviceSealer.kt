package com.oriel.security

import android.security.keystore.KeyProperties
import com.oriel.vault.Sealer
import java.security.GeneralSecurityException

/** Encrypts what this device needs while the vault is locked. */
class DeviceSealer(private val alias: String = "oriel.device") : Sealer {
    @Synchronized
    override fun seal(bytes: ByteArray): ByteArray {
        val key = DeviceKeys.find(alias)
            // Used for every request, which a security chip is too slow for.
            ?: DeviceKeys.create(KeyProperties.KEY_ALGORITHM_AES) {
                DeviceKeys.aes(alias, strongBox = false).build()
            }
        return DeviceKeys.seal(DeviceKeys.encrypting(key), bytes)
    }

    @Synchronized
    override fun open(sealed: ByteArray): ByteArray? {
        val key = DeviceKeys.find(alias) ?: return null
        if (sealed.size <= DeviceKeys.IV_BYTES) return null
        return try {
            DeviceKeys.open(DeviceKeys.decrypting(key, sealed), sealed)
        } catch (_: GeneralSecurityException) {
            null
        }
    }
}
