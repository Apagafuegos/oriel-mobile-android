package com.oriel.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.oriel.security.PinUnlock.Result
import com.oriel.vault.replaceBytes
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PinUnlockTest {
    private val vault = FakeVault()

    /** As after a new start of the app: nothing is only in memory. */
    private val pin get() = PinUnlock(vault, needsHardware = false)

    private suspend fun tryPin(digits: String) = pin.unlock(digits.toByteArray())

    @Test
    fun opensTheVaultWithTheRightPin() = runBlocking {
        val typed = "271828".toByteArray()
        assertTrue(pin.turnOn(typed))
        assertArrayEquals(ByteArray(6), typed)
        assertTrue(pin.isOn)
        assertEquals(Result.Done, tryPin("271828"))
        assertEquals(FakeVault.KEY, vault.openedWith)
        for (file in vault.unlockDirectory.listFiles().orEmpty()) {
            assertFalse("zqxmarker" in file.readBytes().toString(Charsets.ISO_8859_1))
        }
    }

    @Test
    fun turnsOffAfterFiveWrongAttemptsAcrossStarts() = runBlocking {
        pin.turnOn("271828".toByteArray())
        for (left in 4 downTo 1) assertEquals(Result.Wrong(left), tryPin("000000"))
        assertEquals(Result.TurnedOff, tryPin("000000"))
        assertFalse(pin.isOn)
        assertEquals(Result.TurnedOff, tryPin("271828"))
        assertNull(vault.openedWith)
        assertTrue(vault.unlockDirectory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun theRightPinGivesAllAttemptsBack() = runBlocking {
        pin.turnOn("271828".toByteArray())
        repeat(4) { tryPin("000000") }
        assertEquals(Result.Done, tryPin("271828"))
        assertEquals(Result.Wrong(4), tryPin("000000"))
    }

    @Test
    fun anAttemptCountsEvenIfTheAppEndsDuringIt() = runBlocking {
        pin.turnOn("271828".toByteArray())
        // What is stored before the PIN is tried.
        File(vault.unlockDirectory, "pin-attempts").replaceBytes(byteArrayOf(5))
        assertEquals(Result.TurnedOff, tryPin("271828"))
    }

    @Test
    fun turnsOffWithoutTheNumberOfAttempts() = runBlocking {
        pin.turnOn("271828".toByteArray())
        File(vault.unlockDirectory, "pin-attempts").delete()
        assertEquals(Result.TurnedOff, tryPin("271828"))
        assertNull(vault.openedWith)
    }

    @Test
    fun turnsOffWithoutItsKey() = runBlocking {
        pin.turnOn("271828".toByteArray())
        DeviceKeys.delete("oriel.pin")
        assertEquals(Result.TurnedOff, tryPin("271828"))
        assertFalse(pin.isOn)
    }

    @Test
    fun needsSixDigits() {
        assertFalse(PinUnlock.isPin("12345".toByteArray()))
        assertFalse(PinUnlock.isPin("12345a".toByteArray()))
        assertTrue(PinUnlock.isPin("123456".toByteArray()))
    }

    @Test
    fun anIncompletePinCostsNoAttempt() = runBlocking {
        pin.turnOn("271828".toByteArray())
        for (typed in listOf("", "27182")) {
            assertTrue(runCatching { tryPin(typed) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(Result.Wrong(4), tryPin("000000"))
    }
}
