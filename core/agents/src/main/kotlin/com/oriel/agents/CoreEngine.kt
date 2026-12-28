package com.oriel.agents

import com.oriel.core.AgentAccessLevel
import com.oriel.core.AgentBoundGrant
import com.oriel.core.AgentHolderCore
import com.oriel.core.AgentSecretPlace
import com.oriel.core.KnownServiceInfo
import com.oriel.core.findKnownServiceByHost
import com.oriel.vault.AgentGateway
import com.oriel.vault.AgentLogin
import com.oriel.vault.AgentTransport
import com.oriel.vault.Problem
import com.oriel.vault.VaultException
import java.math.BigInteger
import java.security.MessageDigest
import java.time.Clock
import kotlinx.coroutines.CoroutineScope

/** The holder with the real core. */
class CoreEngine(
    private val vault: AgentGateway,
    private val keys: PhoneKeys,
    private val scope: CoroutineScope,
    internal val clock: Clock = Clock.systemUTC(),
    internal val newTransport: () -> AgentTransport = ::AgentTransport
) : HolderEngine {
    /**
     * The value for one approval. Each has a holder of its own, because the core knows a value only by
     * its login: two machines with the same login would otherwise share what one of them may do.
     */
    internal class Kept(val grant: Grant, val holder: AgentHolderCore)

    /** A request that may be on its way. */
    internal class Running(val grant: Grant, val transport: AgentTransport)

    override val isReady = true
    private val lock = Any()
    private var kept = emptyMap<String, Kept>()
    private var running = emptySet<Running>()

    /** Goes up with [forget], so that a value that is still on its way out of the vault is not kept. */
    private var wipes = 0

    override fun open(desk: HolderDesk): HolderSession = CoreSession(this, keys, desk, scope)

    override suspend fun sign(grant: Grant) = try {
        SignedGrant(grant, vault.signGrant(grant.toBytes()))
    } catch (_: VaultException) {
        null
    }

    override suspend fun keep(grants: List<SignedGrant>) {
        val wanted = grants.map { it.grant.id }.toSet()
        val (before, old) = synchronized(lock) {
            drop(kept.filterKeys { it !in wanted }.values)
            wipes to kept
        }
        for (grant in grants.map { it.grant }) {
            val next = old[grant.id] ?: Kept(grant, AgentHolderCore())
            val problem = try {
                vault.lend(next.holder, boundOf(grant))
                null
            } catch (error: VaultException) {
                error.problem
            }
            synchronized(lock) {
                when {
                    wipes != before -> {
                        next.holder.forgetAll()
                        return
                    }

                    problem == null -> kept = kept + (grant.id to next)

                    // The vault has locked itself since, and what was approved before goes on.
                    problem == Problem.Locked && grant.id in kept -> Unit

                    else -> drop(listOf(next))
                }
            }
        }
    }

    override fun forget() = synchronized(lock) {
        wipes += 1
        kept.values.forEach { it.holder.forgetAll() }
        kept = emptyMap()
        running.forEach { it.transport.cancel() }
    }

    private fun drop(gone: Collection<Kept>) {
        gone.forEach { it.holder.forgetAll() }
        val ids = gone.map { it.grant.id }.toSet()
        kept = kept - ids
        // One that is good for a single request is used up as soon as that has started.
        running.filter { it.grant.id in ids && it.grant.mostUses == null }.forEach { it.transport.cancel() }
    }

    internal fun kept(grantId: String) = synchronized(lock) { kept[grantId] }

    /** Before the core gets it, so that nothing can start after it was ended. */
    internal fun <R> running(it: Running, block: () -> R): R {
        synchronized(lock) { running = running + it }
        try {
            return block()
        } finally {
            synchronized(lock) { running = running - it }
        }
    }

    private fun boundOf(grant: Grant) = AgentBoundGrant(
        itemId = grant.itemId,
        handle = handleOf(grant.itemId),
        loginName = "",
        serviceId = serviceOf(grant.hosts)?.id,
        hosts = grant.hosts,
        allowedPort = HTTPS,
        place = grant.place.toCore(),
        access = grant.access.toCore(),
        allowPrivateAddrs = false,
        expiresAtUnix = grant.expiresAt.toULong(),
        // An approval names no keys of hosts, and without them the core signs nothing for SSH.
        sshHosts = emptyList()
    )

    private companion object {
        const val HTTPS: UShort = 443u
    }
}

internal fun serviceOf(hosts: List<String>): KnownServiceInfo? =
    hosts.firstNotNullOfOrNull(::findKnownServiceByHost)

/** Where a website expects the password. */
internal fun placeOf(login: AgentLogin): Place {
    val service = serviceOf(login.hosts)
        ?: return if (login.hasUsername) Place.Basic else Place.Bearer
    return service.authHeaderName?.let(Place::Header)
        ?: if (service.useBasicAuth) Place.Basic else Place.Bearer
}

internal fun Place.toCore() = when (this) {
    Place.Bearer -> AgentSecretPlace.Bearer
    Place.Basic -> AgentSecretPlace.Basic
    is Place.Header -> AgentSecretPlace.Header(name)
}

internal fun Access.toCore() = when (this) {
    Access.Read -> AgentAccessLevel.READ
    Access.Change -> AgentAccessLevel.READ_WRITE
}

/** What agents call a login. Always the same, and says nothing about the item. */
@Suppress("MagicNumber")
internal fun handleOf(itemId: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest("oriel-agent-handle:$itemId".toByteArray())
    // A ULID: 26 letters with five bits each, of which the first one only has three.
    val letters = CharArray(26)
    var rest = BigInteger(1, hash.copyOf(16))
    for (at in letters.indices.reversed()) {
        letters[at] = CROCKFORD[rest.toInt() and 31]
        rest = rest shr 5
    }
    return "pk_ref:" + String(letters)
}

private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
