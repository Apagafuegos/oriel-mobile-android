package com.oriel.agents

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** A computer with agents, as the user has paired it. Nothing that it says itself changes this. */
data class Machine(
    /** Of its pinned keys. */
    val id: String,
    val name: String,
    /** Milliseconds since 1970. */
    val pairedAt: Long,
    /** Its public keys, in Base64. */
    val key: String
)

/** A login that an agent wants. Everything but [wants] comes from the vault and the core. */
data class AskedLogin(
    val itemId: String,
    val name: String,
    /** Of the login or of a known service, never from the agent. */
    val hosts: List<String>,
    val wants: Access,
    /** It asks for the master password every time. */
    val isProtected: Boolean = false,
    val uses: List<Use> = listOf(Use.Http),
    val place: Place = Place.Bearer
)

/** What an agent asks for. Several logins fit in one question. */
class Ask(
    val id: String,
    val machine: Machine,
    /** One `oriel run`, if it belongs to one. */
    val run: String?,
    val logins: List<AskedLogin>,
    reason: String
) {
    init {
        require(logins.isNotEmpty())
    }

    /** In the words of the agent, which can be a lie. Only ever shown as a quote. */
    val quote = plain(reason, MOST_LETTERS)

    private companion object {
        const val MOST_LETTERS = 280
    }
}

enum class Lasts { Once, Today, Always }

/** How the user proves who they are. */
enum class Proof { Biometric, Password }

/** What the user is about to allow. */
data class Approval(val ask: Ask, val lasts: Lasts = Lasts.Today) {
    private val isProtected = ask.logins.any { it.isProtected }

    fun isPossible(lasts: Lasts) = lasts != Lasts.Always || !isProtected

    /** Stays as it is if that is not possible. */
    fun lasting(next: Lasts) = if (isPossible(next)) copy(lasts = next) else this

    /** A login that asks for the master password gets nothing less. */
    fun proof(hasBiometrics: Boolean) = if (isProtected || !hasBiometrics) Proof.Password else Proof.Biometric

    /** One for each login. `after` is the last stop, which nothing from before survives. */
    fun grants(
        now: Instant,
        zone: ZoneId,
        after: Long = 0,
        newId: () -> String = { UUID.randomUUID().toString() }
    ): List<Grant> {
        check(isPossible(lasts))
        val issuedAt = maxOf(now.epochSecond, after + 1)
        return ask.logins.map {
            Grant(
                id = newId(),
                machineId = ask.machine.id,
                itemId = it.itemId,
                hosts = it.hosts,
                uses = it.uses,
                issuedAt = issuedAt,
                expiresAt = maxOf(end(now, zone), issuedAt + 1),
                mostUses = if (lasts == Lasts.Once) 1 else null,
                access = it.wants,
                place = it.place
            )
        }
    }

    private fun end(now: Instant, zone: ZoneId) = when (lasts) {
        Lasts.Once -> now.epochSecond + ONCE_SECS
        Lasts.Today -> now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toEpochSecond()
        Lasts.Always -> now.epochSecond + ALWAYS_SECS
    }

    private companion object {
        /** An agent that does not use it by then will ask again. */
        const val ONCE_SECS = 3600L

        /** Until the user ends it. A grant has to have an end. */
        const val ALWAYS_SECS = 10L * 365 * 86_400
    }
}
