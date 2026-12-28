package com.oriel.agents

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** An approval that is in use, with the names that the user has seen. */
class Active(
    val signed: SignedGrant,
    val loginName: String,
    val lasts: Lasts,
    /** How often it was used. Counted by the ID, because one grant can have several signatures. */
    val used: Int = 0
) {
    val grant get() = signed.grant

    internal fun isOver(now: Long) = now >= grant.expiresAt || grant.mostUses?.let { used >= it } == true

    internal fun usedAgain() = Active(signed, loginName, lasts, used + 1)
}

/**
 * The approvals on this phone. Decides by itself what still counts, and does not trust the server with
 * that: what was ended or used up, or is from before the last stop, never works again. Times are
 * seconds since 1970.
 */
internal class GrantBook(private val notebook: Notebook, now: Long) {
    private var active = emptyList<Active>()
    private var ended = emptyMap<String, Long>()

    /** Nothing from this second or before counts. */
    var stoppedAt = now
        private set

    val all: List<Active> get() = active

    init {
        // Without a file, this phone cannot know what was stopped before, so all of that is.
        val stored = notebook.read()
        if (stored == null) save() else read(stored)
    }

    /** `false` if it does not count, whoever has sent it. */
    fun add(signed: SignedGrant, loginName: String, lasts: Lasts, now: Long): Boolean {
        val grant = signed.grant
        val isRefused = grant.issuedAt <= stoppedAt || now >= grant.expiresAt || grant.id in ended ||
            active.any { it.grant.id == grant.id }
        if (isRefused) return false
        // The new one takes the place of the old one.
        val (replaced, others) = active.partition {
            it.grant.machineId == grant.machineId && it.grant.itemId == grant.itemId
        }
        remember(replaced)
        active = others + Active(signed, loginName, lasts)
        save()
        return true
    }

    /** Whether there is one for this, without using it. */
    fun has(machineId: String, itemId: String, access: Access, now: Long) =
        find(machineId, itemId, access, now) != null

    /** Everything that this machine may use now. */
    fun of(machineId: String, now: Long) =
        active.filter { it.grant.machineId == machineId && !it.isOver(now) }.map { it.signed }

    /** The approval for one request, which counts as used with this. */
    fun use(machineId: String, itemId: String, access: Access, now: Long): SignedGrant? {
        val found = find(machineId, itemId, access, now) ?: return null
        if (found.grant.mostUses != null) {
            val next = found.usedAgain()
            active = active.map { if (it === found) next else it }
            // Before it is used, so that ending the app does not give it back.
            drop(now)
            if (!save()) return null
        }
        return found.signed
    }

    private fun find(machineId: String, itemId: String, access: Access, now: Long) = active.firstOrNull {
        it.grant.machineId == machineId && it.grant.itemId == itemId && it.grant.access.allows(access) &&
            now >= it.grant.issuedAt && !it.isOver(now)
    }

    fun end(id: String) = endWhere { it.grant.id == id }

    fun endAllOf(machineId: String) = endWhere { it.grant.machineId == machineId }

    private fun endWhere(which: (Active) -> Boolean) {
        val (gone, left) = active.partition(which)
        remember(gone)
        active = left
        save()
    }

    private fun remember(gone: List<Active>) {
        ended = ended + gone.associate { it.grant.id to it.grant.expiresAt }
    }

    /** Ends everything until now, also what somebody else still has. */
    fun stop(now: Long) {
        active = emptyList()
        stoppedAt = maxOf(stoppedAt, now)
        // The next start would find the old ones. Without a file, it knows that nothing counts.
        if (!save()) notebook.delete()
    }

    /** Forgets what is over. Returns whether there was something. */
    fun drop(now: Long): Boolean {
        val (over, left) = active.partition { it.isOver(now) }
        // Those that have expired are refused anyway.
        ended = ended.filterValues { it > now } +
            over.filter { it.grant.expiresAt > now }.associate { it.grant.id to it.grant.expiresAt }
        active = left
        return over.isNotEmpty()
    }

    fun save(): Boolean {
        val gone = JSONObject()
        for ((id, until) in ended) gone.put(id, until)
        return notebook.write(
            JSONObject()
                .put("stoppedAt", stoppedAt)
                .put("ended", gone)
                .put("active", JSONArray(active.map(::write)))
        )
    }

    private fun read(stored: JSONObject) {
        stoppedAt = stored.optLong("stoppedAt", stoppedAt)
        val gone = stored.optJSONObject("ended") ?: JSONObject()
        ended = gone.keys().asSequence().associateWith(gone::getLong)
        active = stored.optJSONArray("active").objects().readable(::readActive)
    }

    private fun write(it: Active) = JSONObject()
        .put("id", it.grant.id)
        .put("machine", it.grant.machineId)
        .put("item", it.grant.itemId)
        .put("hosts", JSONArray(it.grant.hosts))
        .put("uses", JSONArray(it.grant.uses.map(Use::name)))
        .put("issuedAt", it.grant.issuedAt)
        .put("expiresAt", it.grant.expiresAt)
        .put("mostUses", it.grant.mostUses ?: 0)
        .put("access", it.grant.access.name)
        .put(
            "place",
            when (val place = it.grant.place) {
                Place.Bearer -> "bearer"
                Place.Basic -> "basic"
                is Place.Header -> HEADER + place.name
            }
        )
        .put("signature", Base64.getEncoder().encodeToString(it.signed.signature))
        .put("name", it.loginName)
        .put("lasts", it.lasts.name)
        .put("used", it.used)

    private fun readActive(from: JSONObject): Active {
        val place = from.getString("place")
        val grant = Grant(
            id = from.getString("id"),
            machineId = from.getString("machine"),
            itemId = from.getString("item"),
            hosts = from.getJSONArray("hosts").texts(),
            uses = from.getJSONArray("uses").texts().map(Use::valueOf),
            issuedAt = from.getLong("issuedAt"),
            expiresAt = from.getLong("expiresAt"),
            mostUses = from.getInt("mostUses").takeIf { it > 0 },
            access = Access.valueOf(from.getString("access")),
            place = when {
                place == "bearer" -> Place.Bearer
                place == "basic" -> Place.Basic
                else -> Place.Header(place.removePrefix(HEADER))
            }
        )
        return Active(
            SignedGrant(grant, Base64.getDecoder().decode(from.getString("signature"))),
            loginName = from.getString("name"),
            lasts = Lasts.valueOf(from.getString("lasts")),
            used = from.getInt("used")
        )
    }

    private companion object {
        const val HEADER = "header "
    }
}
