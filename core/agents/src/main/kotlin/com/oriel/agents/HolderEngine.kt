package com.oriel.agents

/**
 * The part of the holder that is in oriel-core: it talks to the machines in Noise, takes values out of
 * the vault, makes the requests and SSH signatures, and signs approvals with the key of the account.
 * Secrets stay in there. Nothing here ever gets to see one.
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

/**
 * What the engine may ask this phone. A machine is the one whose keys the engine has checked, and not
 * the one that it says it is.
 */
interface HolderDesk {
    /** `false` if it is not possible any more. */
    fun send(frame: ByteArray): Boolean

    /** This machine is there now. `false` if the user has not paired it, or has removed it. */
    fun welcome(machineId: String): Boolean

    /** The machine has left. */
    fun goodbye()

    /** Returns when the user has decided. Nothing if they do not want it, or were asked too often. */
    suspend fun ask(run: String?, logins: List<AskedLogin>, reason: String): List<SignedGrant>

    /** For every single request, right before it is made. `null` if it needs another approval. */
    fun use(itemId: String, access: Access): SignedGrant?

    /** For the record. */
    fun note(login: Named?, act: Act)
}

/** Until the core can do more. Nobody gets an answer from it. */
class NoEngine : HolderEngine {
    override val isReady = false

    override fun open(desk: HolderDesk) = object : HolderSession {
        override fun onFrame(frame: ByteArray) = Unit

        override fun close() = Unit
    }

    override suspend fun sign(grant: Grant): SignedGrant? = null

    override suspend fun keep(grants: List<SignedGrant>) = Unit

    override fun forget() = Unit
}
