package com.oriel.security

import androidx.test.platform.app.InstrumentationRegistry
import com.oriel.vault.KeyVault
import java.io.File

/** Remembers which key has opened it. */
internal class FakeVault : KeyVault {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    override val unlockDirectory = File(context.noBackupFilesDir, "unlock-test").also(File::deleteRecursively)
    var openedWith: String? = null

    override suspend fun exportKey() = KEY.toByteArray()

    override suspend fun unlockWithKey(key: ByteArray) {
        openedWith = key.decodeToString()
    }

    companion object {
        const val KEY = "zqxmarker-the-key-of-the-vault"
    }
}
