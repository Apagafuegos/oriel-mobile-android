package com.oriel.agents

import com.oriel.vault.RelayEnd
import com.oriel.vault.RelayGateway
import com.oriel.vault.RelayLine
import com.oriel.vault.RelayListener
import com.oriel.vault.VaultException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Does what [LinkRules] decide. Only one connection is there at a time. */
internal class HolderLink(
    private val relay: RelayGateway,
    private val scope: CoroutineScope,
    /** Protects this and its owner. */
    private val lock: Any,
    private val now: () -> Long,
    spread: () -> Double,
    private val owner: Owner
) {
    interface Owner {
        fun connect(line: RelayLine): HolderSession

        /** The [link] is another one. */
        fun onLink()
    }

    private val rules = LinkRules(now, spread)
    private val keepAlive = KeepAlive()

    /** The kind of the network. */
    private var network = ""
    private var current: Connection? = null
    private var timer: Job? = null

    val link get() = rules.link

    /** In how many milliseconds the phone has to be awake for [wake]. `null` if there is no need. */
    val wakeIn: Long?
        get() = when (val it = link) {
            is Link.Online -> keepAlive.length(network)
            is Link.Waiting -> (it.until - now()).coerceAtLeast(0)
            else -> null
        }

    fun signal(signal: Signal): Unit = synchronized(lock) {
        val before = rules.link
        val after = rules.on(signal)
        if (signal is Signal.Network) network = signal.kind
        // The same state again can still be another connection.
        if (after === before) return
        if (after !is Link.Online) cut()
        timer?.cancel()
        when (after) {
            is Link.Connecting -> current = Connection().also { it.job.start() }
            is Link.Waiting -> timer = scope.launch { waitFor(after) }
            else -> Unit
        }
        owner.onLink()
    }

    /** The phone is awake for the connection. */
    fun wake(): Unit = synchronized(lock) {
        when (link) {
            is Link.Online -> current?.beat()
            is Link.Waiting -> signal(Signal.Due)
            else -> Unit
        }
    }

    private suspend fun waitFor(waiting: Link.Waiting) {
        do delay((waiting.until - now()).coerceAtLeast(1)) while (now() < waiting.until)
        signal(Signal.Due)
    }

    /** Cancelling closes the socket before it returns. */
    private fun cut() {
        val it = current ?: return
        current = null
        it.job.cancel()
        it.session?.close()
    }

    private inner class Connection : RelayListener {
        val job = scope.launch(start = CoroutineStart.LAZY) { serve() }

        @Volatile
        var session: HolderSession? = null
            private set
        private val network = this@HolderLink.network
        private var beats = 0

        private suspend fun serve() {
            val signal = try {
                val end = relay.serveRelay(this)
                if (end == RelayEnd.Silent) synchronized(lock) { wasSilent() }
                Signal.Dropped
            } catch (error: VaultException) {
                Signal.Failed(error.problem)
            }
            synchronized(lock) { if (current === this) signal(signal) }
        }

        override fun onOpen(line: RelayLine): Unit = synchronized(lock) {
            if (current !== this) return line.close()
            session = owner.connect(line)
            signal(Signal.Opened)
        }

        override fun onFrame(frame: ByteArray) {
            // Not with the lock, because the engine may work on it for a while.
            if (current === this) session?.onFrame(frame)
        }

        fun beat() {
            beats += 1
            if (beats % BEATS_TO_TRUST == 0) keepAlive.held(network)
        }

        /** It says something about the network only if it had been silent for as long as we allow. */
        private fun wasSilent() {
            if (current === this && beats > 0) keepAlive.lost(network)
        }
    }

    private companion object {
        /** So many times in a row, before the phone sleeps longer. */
        const val BEATS_TO_TRUST = 3
    }
}
