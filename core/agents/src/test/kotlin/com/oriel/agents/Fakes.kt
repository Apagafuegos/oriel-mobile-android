package com.oriel.agents

import com.oriel.core.AgentBoundGrant
import com.oriel.core.AgentHolderCore
import com.oriel.vault.AgentGateway
import com.oriel.vault.AgentLogin
import com.oriel.vault.Problem
import com.oriel.vault.RelayEnd
import com.oriel.vault.RelayLine
import com.oriel.vault.RelayListener
import com.oriel.vault.Sealer
import com.oriel.vault.VaultException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime

/** Noon, so that a day has room on both sides. */
val NOON: Instant = Instant.parse("2026-12-28T12:00:00Z")
const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE

val SERVER = Machine("machine-1", "build-server", NOON.toEpochMilli(), "a2V5")
val GITHUB = AskedLogin("item-gh", "GitHub of Jane", listOf("api.github.com", "github.com"), Access.Read)
val BANK = AskedLogin("item-bank", "Bank", listOf("bank.example"), Access.Change, isProtected = true)

fun AskedLogin.inVault() = AgentLogin(itemId, name, hosts, hasUsername = true, isProtected)

fun ask(vararg logins: AskedLogin, reason: String = "to list pull requests", run: String? = "run-1") =
    Ask("ask-1", SERVER, run, logins.toList(), reason)

/** Not encryption, but enough to see that the files use it. */
object Xor : Sealer {
    override fun seal(bytes: ByteArray) = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5a).toByte() }

    override fun open(sealed: ByteArray) = seal(sealed)
}

/** Both clocks go with the time of the test. */
@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.times() = Times(
    clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId) = this

        override fun instant(): Instant = NOON.plusMillis(currentTime)
    },
    elapsed = { currentTime }
)

/** The relay, and a vault with two logins. */
class FakeRelay : AgentGateway {
    inner class Connection(private val listener: RelayListener) : RelayLine {
        private val end = CompletableDeferred<RelayEnd>()
        val sent = mutableListOf<String>()
        var isOpen = true
            private set

        fun receive(text: String) = listener.onFrame(text.toByteArray())

        fun end(how: RelayEnd) {
            isOpen = false
            end.complete(how)
        }

        override fun send(frame: ByteArray): Boolean {
            if (isOpen) sent += frame.decodeToString()
            return isOpen
        }

        override val backlog = 0L

        override fun close() = end(RelayEnd.Closed)

        suspend fun last() = end.await()
    }

    /** Every connection so far. */
    val all = mutableListOf<Connection>()
    val last get() = all.last()
    var tries = 0
        private set

    /** What goes wrong, until it is `null`. */
    var problem: Problem? = null
    var logins = listOf(GITHUB, BANK).map { it.inVault() }

    override suspend fun agentLogins() = logins

    override suspend fun meetAtRelay(code: String, listener: RelayListener) = error("Not here")

    override suspend fun relayTicket() = error("Not here")

    override suspend fun signGrant(grant: ByteArray) = error("The engine is not real")

    override suspend fun lend(holder: AgentHolderCore, grant: AgentBoundGrant) =
        error("The engine is not real")

    override suspend fun serveRelay(listener: RelayListener): RelayEnd {
        tries += 1
        problem?.let { throw VaultException(it) }
        val it = Connection(listener).also(all::add)
        listener.onOpen(it)
        try {
            return it.last()
        } finally {
            it.end(RelayEnd.Closed)
        }
    }
}

/** Plays the core. Its secrets are what a test looks for afterwards. */
class FakeEngine : HolderEngine {
    override var isReady = true
    var desks = mutableListOf<HolderDesk>()
    val desk get() = desks.last()

    /** The items whose values are in memory. */
    var values = emptySet<String>()
        private set
    var signs = true

    /** Something to happen in the middle of the work. */
    var whileSigning = {}
    var whileKeeping = {}

    override fun open(desk: HolderDesk): HolderSession {
        desks += desk
        return object : HolderSession {
            override fun onFrame(frame: ByteArray) {
                desk.send("answer to ${frame.decodeToString()}".toByteArray())
            }

            override fun close() = Unit
        }
    }

    override suspend fun sign(grant: Grant): SignedGrant? {
        whileSigning()
        return if (signs) SignedGrant(grant, grant.toBytes().reversedArray()) else null
    }

    override suspend fun keep(grants: List<SignedGrant>) {
        whileKeeping()
        values = grants.map { it.grant.itemId }.toSet()
    }

    override fun forget() {
        values = emptySet()
    }
}
