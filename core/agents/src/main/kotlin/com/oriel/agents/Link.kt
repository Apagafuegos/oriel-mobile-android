package com.oriel.agents

import com.oriel.vault.Problem

/** The connection of this phone to the relay. */
sealed interface Link {
    /** The user does not want it. */
    data object Off : Link

    data object NoNetwork : Link

    /** `failures` is how many tries in a row did not work. */
    data class Connecting(val failures: Int) : Link

    /** Agents reach this phone, if nothing with a higher priority is there. */
    data class Online(val since: Long, val failures: Int) : Link

    /** Tries again at `until`. */
    data class Waiting(val failures: Int, val until: Long) : Link

    /** The server does not know this phone any more. */
    data object SignInNeeded : Link
}

/** Something that changes the connection. */
sealed interface Signal {
    data object TurnOn : Signal

    data object TurnOff : Signal

    /**
     * Another network than before, or `null` for none. Those of one `kind`, such as mobile ones, treat
     * silent connections alike.
     */
    data class Network(val id: String?, val kind: String = id.orEmpty()) : Signal

    data object Opened : Signal

    data class Failed(val problem: Problem) : Signal

    /** The connection has ended, whoever did it. */
    data object Dropped : Signal

    /** The time to wait is over. */
    data object Due : Signal

    /** There is a reason to try at once, such as the user being back. */
    data object Nudge : Signal

    /** Everything that goes on has to end, and agents may come back after it. */
    data object Restart : Signal
}

/**
 * Decides what comes next. Has no clock and no connection of its own. `now` is in milliseconds that
 * nobody can turn back, and `spread` is a number from 0 to 1 that keeps phones from coming back all at
 * once after the server was away.
 */
internal class LinkRules(private val now: () -> Long, private val spread: () -> Double) {
    var link: Link = Link.Off
        private set
    private var network: String? = null

    fun on(signal: Signal): Link {
        link = when (signal) {
            Signal.TurnOff -> Link.Off
            is Signal.Network -> moved(signal.id)
            Signal.TurnOn -> if (link == Link.Off) start() else link
            Signal.Opened -> opened()
            is Signal.Failed -> failed(signal.problem)
            Signal.Dropped -> dropped()
            Signal.Due -> due()
            Signal.Nudge -> nudged()
            Signal.Restart -> if (isTrying()) start() else link
        }
        return link
    }

    private fun start() = if (network == null) Link.NoNetwork else Link.Connecting(0)

    private fun isTrying() = link is Link.Connecting || link is Link.Online

    private fun moved(next: String?): Link {
        if (next == network) return link
        network = next
        return when (link) {
            Link.Off, Link.SignInNeeded -> link

            // What was open belongs to the network that is gone.
            else -> start()
        }
    }

    private fun opened(): Link {
        val connecting = link as? Link.Connecting ?: return link
        return Link.Online(now(), connecting.failures)
    }

    private fun failed(problem: Problem): Link {
        val connecting = link as? Link.Connecting ?: return link
        return if (problem == Problem.SignInNeeded) Link.SignInNeeded else wait(connecting.failures + 1)
    }

    private fun dropped(): Link {
        val online = link as? Link.Online ?: return link
        // The relay ends a connection after an agent has left it, and wants the next one soon. One
        // that never lasts is a failure like any other.
        val hasWorked = now() - online.since >= STEADY_MS
        return if (hasWorked) Link.Connecting(0) else wait(online.failures + 1)
    }

    private fun due(): Link {
        val waiting = link as? Link.Waiting ?: return link
        return if (now() >= waiting.until) Link.Connecting(waiting.failures) else waiting
    }

    private fun nudged() = when (link) {
        is Link.Waiting, Link.SignInNeeded -> start()
        else -> link
    }

    private fun wait(failures: Int): Link {
        val longest = minOf(FIRST_WAIT_MS shl (failures - 1).coerceAtMost(MOST_DOUBLINGS), LONGEST_WAIT_MS)
        val length = longest / 2 + (longest / 2 * spread()).toLong()
        return Link.Waiting(failures, now() + length)
    }

    companion object {
        const val STEADY_MS = 30_000L
        const val FIRST_WAIT_MS = 1000L
        const val LONGEST_WAIT_MS = 5 * 60_000L
        private const val MOST_DOUBLINGS = 10
    }
}

/**
 * How long a connection may be silent before the phone has to wake up for it. Routers forget silent
 * connections, some sooner than others, and every waking costs battery. So this finds out for each
 * network what it can get away with.
 */
internal class KeepAlive {
    private class Learned(var length: Long = FIRST_MS, var tooLong: Long = Long.MAX_VALUE)

    private val networks = mutableMapOf<String, Learned>()

    fun length(network: String) = networks[network]?.length ?: FIRST_MS

    /** The connection was still there after it was silent for this long, a few times in a row. */
    fun held(network: String) {
        val it = networks.getOrPut(network, ::Learned)
        val next = minOf(it.length + it.length / 2, LONGEST_MS)
        if (next < it.tooLong) it.length = next
    }

    /** The connection was gone without a word. */
    fun lost(network: String) {
        val it = networks.getOrPut(network, ::Learned)
        it.tooLong = minOf(it.tooLong, it.length)
        it.length = maxOf(it.length / 2, SHORTEST_MS)
    }

    companion object {
        const val FIRST_MS = 5 * 60_000L
        const val SHORTEST_MS = 2 * 60_000L
        const val LONGEST_MS = 15 * 60_000L
    }
}
