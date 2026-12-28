package com.oriel.agents

import com.oriel.core.AgentEstablishedChannel
import com.oriel.core.AgentIncomingMessage
import com.oriel.core.AgentOutgoingMessage
import com.oriel.core.AgentRefusal
import com.oriel.core.OrielException
import com.oriel.core.agentHandshakeAccept
import com.oriel.core.agentHandshakeFinish
import com.oriel.core.agentProtocolVersion
import com.oriel.core.decodeAgentMessage
import com.oriel.core.encodeHolderMessage
import com.oriel.vault.RelayGateway
import com.oriel.vault.RelayLine
import com.oriel.vault.RelayListener
import com.oriel.vault.VaultException
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lets a machine that runs `oriel link` know this phone. The relay could put itself in between, so the
 * user compares five words that both sides have worked out by themselves. There is one try for each
 * code, because every other one would give the relay another chance to guess them.
 */
class MachinePairing(private val relay: RelayGateway, private val keys: PhoneKeys) {
    sealed interface Result {
        data class Paired(val machine: Machine) : Result

        /** The words are not the same, or the user does not want it any more. */
        data object Refused : Result

        data object TooLate : Result

        /** The connection has ended, or the other side is something else. */
        data object Failed : Result
    }

    private class Visit : RelayListener {
        val line = CompletableDeferred<RelayLine>()
        val frames = Channel<ByteArray>(MOST_FRAMES)

        override fun onOpen(line: RelayLine) {
            this.line.complete(line)
        }

        override fun onFrame(frame: ByteArray) {
            // No machine says so much at once.
            if (frames.trySend(frame).isFailure) frames.close()
        }
    }

    /**
     * Waits for the machine with this `code` from [newCode], and calls `compare` with the words. `add`
     * makes the machine known. Fails with a [VaultException] if the relay cannot be reached.
     */
    suspend fun pair(
        code: String,
        name: String,
        now: Long,
        compare: suspend (List<String>) -> Boolean,
        add: (Machine) -> Unit
    ): Result = withTimeoutOrNull(MOST_MS) {
        try {
            coroutineScope { meet(code, name, now, compare, add) }
        } catch (_: OrielException) {
            Result.Failed
        } catch (_: ClosedReceiveChannelException) {
            Result.Failed
        }
    } ?: Result.TooLate

    private suspend fun CoroutineScope.meet(
        code: String,
        name: String,
        now: Long,
        compare: suspend (List<String>) -> Boolean,
        add: (Machine) -> Unit
    ): Result {
        val visit = Visit()
        val connection = launch {
            try {
                relay.meetAtRelay(code, visit)
            } finally {
                visit.frames.close()
                // If it has ended before it was there.
                visit.line.completeExceptionally(ClosedReceiveChannelException("No connection"))
            }
        }
        try {
            val line = visit.line.await()
            val met = shakeHands(visit, line)
            val isSame = ask(connection) { compare(met.pairingWords) } ?: return Result.Failed
            if (!isSame) {
                // Or the machine would go on waiting.
                val no = AgentOutgoingMessage.Reset(0u, AgentRefusal.DeniedByUser)
                if (line.send(met.channel.seal(encodeHolderMessage(no)))) leave(connection)
                return Result.Refused
            }
            val hello = decodeAgentMessage(met.channel.open(visit.frames.receive()))
            if (hello != AgentIncomingMessage.Hello(agentProtocolVersion())) return Result.Failed
            val machine = Machine(
                id = met.peerId,
                name = plain(name, MOST_LETTERS),
                pairedAt = now,
                key = Base64.getEncoder().encodeToString(met.peerPublicBytes)
            )
            // The machine takes this for the yes of the user.
            val yes = encodeHolderMessage(AgentOutgoingMessage.Hello(agentProtocolVersion()))
            if (!line.send(met.channel.seal(yes))) return Result.Failed
            add(machine)
            leave(connection)
            return Result.Paired(machine)
        } finally {
            connection.cancelAndJoin()
        }
    }

    /** The machine goes as soon as it has the answer. Cutting the connection could be faster than that. */
    private suspend fun leave(connection: Job) = withTimeoutOrNull(LAST_WORDS_MS) { connection.join() }

    private suspend fun shakeHands(visit: Visit, line: RelayLine): AgentEstablishedChannel =
        keys.readOrCreate().use { identity ->
            val step = agentHandshakeAccept(identity, visit.frames.receive())
            line.send(step.msg2)
            val last = visit.frames.receive()
            agentHandshakeFinish(identity, step.state, last, emptyList(), allowUnpaired = true)
        }

    /** `null` if the machine has left before the user has answered. */
    private suspend fun ask(connection: Job, question: suspend () -> Boolean): Boolean? = coroutineScope {
        val answer = async { question() }
        select {
            answer.onAwait { it }
            connection.onJoin {
                answer.cancel()
                null
            }
        }
    }

    companion object {
        private const val MOST_MS = 2 * 60_000L
        private const val LAST_WORDS_MS = 5000L
        private const val MOST_FRAMES = 4
        private const val MOST_LETTERS = 60

        /** Without letters and digits that look alike. */
        private const val LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        private const val CODE_LETTERS = 12
        private const val PART = 4

        /** Nobody can guess it within the two minutes. */
        fun newCode(): String {
            val random = SecureRandom()
            val letters = List(CODE_LETTERS) { LETTERS[random.nextInt(LETTERS.length)] }
            return letters.chunked(PART).joinToString("-") { it.joinToString("") }
        }
    }
}
