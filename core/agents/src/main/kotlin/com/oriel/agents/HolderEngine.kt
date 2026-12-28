package com.oriel.agents

import com.oriel.vault.AgentLogin

/**
 * The part of the holder that uses oriel-core: it talks to the machines in Noise, takes values out of
 * the vault, makes the requests, and signs approvals with the key of the account. Secrets stay in the
 * core. Only a request that is on its way to its website has one, see `AgentTransport`.
 */
interface HolderEngine {
    /** Whether the core of this version can do that. If not, no agent may believe that it can. */
    val isReady: Boolean

    /** Somebody has come to the relay. One connection can have several machines after each other. */
    fun open(desk: HolderDesk): HolderSession

    /** With the key of the account, which needs an open vault. `null` if it is not possible. */
    suspend fun sign(grant: Grant): SignedGrant?

    /** Takes the values for exactly these approvals out of the open vault, and forgets all others. */
    suspend fun keep(grants: List<SignedGrant>)

    /**
     * Wipes every value and placeholder and gives up every request, before it returns. Must not wait for
     * a call to a [HolderDesk], because that waits for this.
     */
    fun forget()
}

/** What the engine does with one connection. */
interface HolderSession {
    fun onFrame(frame: ByteArray)

    /** The connection is gone. As with [HolderEngine.forget], this must not wait for the desk. */
    fun close()
}

/** What an agent hears about its question. */
sealed interface Answer {
    data class Granted(val grants: List<SignedGrant>) : Answer

    data class Refused(val why: Refusal) : Answer
}

enum class Refusal {
    /** The user has said no. */
    Denied,

    /** Nobody has answered. */
    Unanswered,
    TooOften,

    /** The user has ended everything, or has removed this machine. */
    Stopped
}

/**
 * What the engine may ask this phone. A machine is the one whose keys the engine has checked, and not
 * the one that it says it is.
 */
interface HolderDesk {
    /** The public keys of the machines that the user has paired. */
    val keys: List<ByteArray>

    /** How many bytes still wait to be sent. */
    val backlog: Long

    /** `false` if it is not possible any more. */
    fun send(frame: ByteArray): Boolean

    /** Ends the connection. */
    fun hangUp()

    /** This machine is there now. `false` if the user has not paired it, or has removed it. */
    fun welcome(machineId: String): Boolean

    /** The machine has left. */
    fun goodbye()

    /** Whether the machine is doing something, for the user to see. It is after [welcome]. */
    fun work(isGoingOn: Boolean)

    /** What the user lets agents ask for. `null` while the user has to open the vault first. */
    fun logins(): List<AgentLogin>?

    /** What this machine may use already. `null` like [logins]. */
    fun granted(): List<SignedGrant>?

    /** Returns when the user has decided, or does not have to. */
    suspend fun ask(run: String?, logins: List<AskedLogin>, reason: String): Answer

    /** For every single request, right before it is made. `null` if it needs another approval. */
    fun use(itemId: String, access: Access): SignedGrant?

    /** For the record. */
    fun note(itemId: String?, act: Act)
}
