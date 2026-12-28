package com.oriel.agents

import com.oriel.vault.AgentGateway
import com.oriel.vault.Problem
import com.oriel.vault.RelayEnd
import com.oriel.vault.RelayLine
import com.oriel.vault.RelayListener
import com.oriel.vault.VaultException
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** How it ends without a machine. `RealAgentTest` has one. */
@OptIn(ExperimentalCoroutinesApi::class)
class MachinePairingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private object Line : RelayLine {
        override val backlog = 0L

        override fun send(frame: ByteArray) = true

        override fun close() = Unit
    }

    private suspend fun pair(meet: suspend (RelayListener) -> RelayEnd): MachinePairing.Result {
        val relay = object : AgentGateway by FakeRelay() {
            override suspend fun meetAtRelay(code: String, listener: RelayListener) = meet(listener)
        }
        val keys = PhoneKeys(File(folder.root, "identity"), Xor)
        return MachinePairing(relay, keys).pair("code", "name", 0, { error("No words") }, { error("Nobody") })
    }

    @Test
    fun endsWithTheConnection() = runTest {
        assertEquals(MachinePairing.Result.Failed, pair { RelayEnd.Closed })
        val opened = pair {
            it.onOpen(Line)
            RelayEnd.Closed
        }
        assertEquals(MachinePairing.Result.Failed, opened)
        assertEquals(0, currentTime)
        try {
            pair { throw VaultException(Problem.Offline) }
            fail("There is no connection")
        } catch (error: VaultException) {
            assertEquals(Problem.Offline, error.problem)
        }
    }

    @Test
    fun givesUpAfterTwoMinutes() = runTest {
        val result = pair {
            it.onOpen(Line)
            awaitCancellation()
        }
        assertEquals(MachinePairing.Result.TooLate, result)
        assertMinutes(2)
    }

    private fun TestScope.assertMinutes(minutes: Int) = assertEquals(minutes * MINUTE, currentTime)

    @Test
    fun everyCodeIsAnotherOne() {
        val codes = List(1000) { MachinePairing.newCode() }
        assertEquals(codes.size, codes.toSet().size)
        assertTrue(
            codes.first(),
            codes.all {
                Regex("([A-HJKMNP-Z2-9]{4}-){2}[A-HJKMNP-Z2-9]{4}").matches(it)
            }
        )
    }
}
