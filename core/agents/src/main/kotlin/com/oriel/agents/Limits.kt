package com.oriel.agents

/** How often a machine may bother the user. `now` is in milliseconds that nobody can turn back. */
internal class Limits {
    private class Denied(val machineId: String, val run: String?, val itemId: String, val at: Long)

    private val prompts = mutableMapOf<String, MutableList<Long>>()
    private val denied = mutableListOf<Denied>()

    /** Counts one more prompt of this machine. Returns whether it may appear. */
    fun mayAsk(machineId: String, now: Long): Boolean {
        val shown = prompts.getOrPut(machineId, ::mutableListOf)
        shown.removeAll { now - it >= WITHIN_MS }
        return (shown.size < PROMPTS).also { if (it) shown += now }
    }

    /** The user does not want this machine to have the login. */
    fun deny(machineId: String, run: String?, itemId: String, now: Long) {
        denied.removeAll { now - it.at >= FORGET_AFTER_MS }
        denied += Denied(machineId, run, itemId, now)
    }

    /** Whether the user has said no already, in this run or just before. */
    fun isDenied(machineId: String, run: String?, itemId: String, now: Long) = denied.any {
        it.machineId == machineId && it.itemId == itemId &&
            if (it.run != null && run != null) it.run == run else now - it.at < WITHIN_MS
    }

    private companion object {
        const val PROMPTS = 3
        const val WITHIN_MS = 10 * 60_000L

        /** No run is longer. It also keeps the list short. */
        const val FORGET_AFTER_MS = 24 * 3600_000L
    }
}
