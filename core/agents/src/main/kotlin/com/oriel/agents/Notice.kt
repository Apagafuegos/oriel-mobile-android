package com.oriel.agents

/**
 * What a notification says. Others can see the screen, and other apps can read notifications, so it
 * has nothing to put a login, a website or the words of an agent in.
 */
sealed interface Notice {
    /** Nobody needs the phone at the moment. */
    data object Ready : Notice

    /** There is no connection to the server. */
    data object Connecting : Notice

    data class Serving(val machine: String) : Notice

    /** The user has to decide. */
    data class Asking(val askId: String, val machine: String) : Notice

    companion object {
        fun of(ask: Ask) = Asking(ask.id, ask.machine.name)

        /** The one that stays as long as the phone answers agents. */
        fun of(link: Link, serving: Machine?) = when {
            link !is Link.Online -> Connecting
            serving != null -> Serving(serving.name)
            else -> Ready
        }
    }
}
