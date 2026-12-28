package com.oriel.agents

import com.oriel.core.AgentHandshakeState
import com.oriel.core.AgentNoiseChannel
import com.oriel.core.AgentOutgoingMessage
import com.oriel.core.OrielException
import com.oriel.core.agentHandshakeAccept
import com.oriel.core.agentHandshakeFinish
import com.oriel.core.decodeAgentMessage
import com.oriel.core.encodeHolderMessage
import kotlinx.coroutines.CoroutineScope

/** One connection to the relay: who is there, and what is sealed for them. */
internal class CoreSession(
    private val engine: CoreEngine,
    private val keys: PhoneKeys,
    private val desk: HolderDesk,
    private val scope: CoroutineScope
) : HolderSession {
    private sealed interface Stage

    private data object Waiting : Stage

    /** The machine has said hello, and has to prove who it is. */
    private class Meeting(val state: AgentHandshakeState) : Stage

    private class Talking(val channel: AgentNoiseChannel, val talk: Conversation) : Stage

    /** Only frames change it, which come one after the other, and the end. */
    @Volatile
    private var stage: Stage = Waiting

    @Volatile
    private var isOver = false

    override fun onFrame(frame: ByteArray) {
        if (isOver) return
        try {
            when (val now = stage) {
                Waiting -> accept(frame)
                is Meeting -> meet(now.state, frame)
                is Talking -> hear(now, frame)
            }
        } catch (_: OrielException) {
            // Altered, repeated, or not for us. Nothing of it counts.
            desk.hangUp()
        }
    }

    private fun accept(frame: ByteArray) {
        val identity = keys.read() ?: return desk.hangUp()
        identity.use {
            val step = agentHandshakeAccept(it, frame)
            stage = Meeting(step.state)
            desk.send(step.msg2)
        }
    }

    private fun meet(state: AgentHandshakeState, frame: ByteArray) {
        val identity = keys.read() ?: return desk.hangUp()
        val met = try {
            identity.use { agentHandshakeFinish(it, state, frame, desk.keys, allowUnpaired = false) }
        } catch (_: OrielException.ConfirmationNeeded) {
            return cutOff()
        }
        if (!desk.welcome(met.peerId)) return desk.hangUp()
        val channel = met.channel
        val talk = Conversation(met.peerId, desk, engine, scope) { send(channel, it) }
        val next = Talking(channel, talk)
        stage = next
        // The user may have stopped it just now.
        if (isOver) next.talk.end()
    }

    private fun hear(now: Talking, frame: ByteArray) {
        val message = try {
            now.channel.open(frame)
        } catch (_: OrielException) {
            // The relay does not say when one machine leaves and the next one comes. That one starts
            // from the beginning, and everything else ends the connection.
            leave(now)
            return accept(frame)
        }
        val isUnderstood = try {
            now.talk.hear(decodeAgentMessage(message))
        } catch (_: OrielException) {
            false
        }
        if (!isUnderstood) cutOff()
    }

    private fun leave(now: Talking) {
        stage = Waiting
        now.talk.end()
        desk.goodbye()
    }

    /** It is not paired, or it has said what agents do not say. */
    private fun cutOff() {
        desk.note(null, Act.CutOff)
        desk.hangUp()
    }

    /** The other side counts the frames, so they have to leave in the order in which they were sealed. */
    private fun send(channel: AgentNoiseChannel, message: AgentOutgoingMessage): Boolean = try {
        val content = encodeHolderMessage(message)
        synchronized(channel) { desk.send(channel.seal(content)) }
    } catch (_: OrielException) {
        false
    }

    override fun close() {
        isOver = true
        (stage as? Talking)?.talk?.end()
    }
}
