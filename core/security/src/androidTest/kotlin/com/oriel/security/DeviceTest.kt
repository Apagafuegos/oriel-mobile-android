package com.oriel.security

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    @Test
    fun sealsForThisDeviceOnly() {
        val sealer = DeviceSealer("test.device")
        val text = "zqxmarker".toByteArray()
        val sealed = sealer.seal(text)
        assertFalse("zqxmarker" in sealed.toString(Charsets.ISO_8859_1))
        assertFalse(sealed.contentEquals(sealer.seal(text)))
        assertArrayEquals(text, DeviceSealer("test.device").open(sealed))
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        assertNull(sealer.open(sealed))
        assertNull(sealer.open(ByteArray(3)))
        DeviceKeys.delete("test.device")
        assertNull(sealer.open(sealer.seal(text).also { DeviceKeys.delete("test.device") }))
    }

    @Test
    fun keysDoNotLeaveTheKeystore() {
        val key = DeviceKeys.create(KeyProperties.KEY_ALGORITHM_AES) {
            DeviceKeys.aes("test.key", it).build()
        }
        assertNull(key.encoded)
        DeviceKeys.delete("test.key")
        assertNull(DeviceKeys.find("test.key"))
    }

    @Test
    fun offersNoBiometricsWithoutAny() {
        val biometrics = BiometricUnlock(context, FakeVault())
        assertNotEquals(BiometricUnlock.Availability.Ready, biometrics.availability())
        assertFalse(biometrics.isOn)
    }

    /** The test has no window, so the system lets it write but not read. */
    @Test
    fun clearsOnlyItsOwnClip() = instrumentation.runOnMainSync {
        val clipboard = SecretClipboard(context)
        val memory = context.getSharedPreferences("clipboard", Context.MODE_PRIVATE)
        clipboard.copy("Password", "zqxmarker", clearAfter = null)
        val id = memory.getString("com.oriel.clip", null)
        clipboard.clear("another")
        assertEquals(id, memory.getString("com.oriel.clip", null))
        clipboard.clear(checkNotNull(id))
        assertNull(memory.getString("com.oriel.clip", null))
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("", ""))
    }
}
