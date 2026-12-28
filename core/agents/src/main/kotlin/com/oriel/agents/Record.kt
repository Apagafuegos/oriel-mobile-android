package com.oriel.agents

import org.json.JSONArray
import org.json.JSONObject

/** The name is the one of that moment. */
data class Named(val id: String, val name: String)

/** One thing that happened. Never has a secret, a header or a body. */
data class Entry(
    /** Milliseconds since 1970. */
    val at: Long,
    /** `null` for what is about all of them. */
    val machine: Named?,
    val login: Named?,
    val act: Act
)

sealed interface Act {
    data class Request(
        val method: String,
        val host: String,
        /** Without its query. */
        val path: String,
        /** What the website has answered. `null` if this phone did not make the request. */
        val status: Int?,
        /** How often the secret was removed from the answer. */
        val removed: Int
    ) : Act {
        companion object {
            private const val METHOD_LETTERS = 16

            /** No name of a website is longer. */
            private const val HOST_LETTERS = 253
            private const val PATH_LETTERS = 300

            /** Leaves out everything that could hold a secret or draw something else than it is. */
            fun of(method: String, host: String, path: String, status: Int?, removed: Int) = Request(
                method = plain(method, METHOD_LETTERS).uppercase(),
                host = plain(host, HOST_LETTERS).lowercase(),
                path = plain(path.substringBefore('?').substringBefore('#'), PATH_LETTERS),
                status = status,
                removed = removed
            )
        }
    }

    data class Signed(val host: String) : Act

    data class Approved(val access: Access, val lasts: Lasts) : Act

    data object Denied : Act

    /** The user has ended an approval. */
    data object Ended : Act

    data object Stopped : Act

    /** The machine has sent something that agents may not send, and was cut off. */
    data object CutOff : Act
}

/** What agents have done, the newest first. */
internal class Record(private val notebook: Notebook) {
    var entries = notebook.read()?.optJSONArray("entries").objects().readable(::read)
        private set
    private var isSaved = true

    fun add(entry: Entry) {
        entries = listOf(entry) + entries
        if (entries.size > MOST) {
            // Requests that changed nothing go first, so that no agent can push out what matters by
            // asking for something harmless a few hundred times.
            val spare = entries.indexOfLast { it.act.isRoutine }.takeIf { it >= 0 } ?: entries.lastIndex
            entries = entries.filterIndexed { at, _ -> at != spare }
        }
        isSaved = false
    }

    fun save() {
        if (!isSaved) isSaved = notebook.write(JSONObject().put("entries", JSONArray(entries.map(::write))))
    }

    private val Act.isRoutine
        get() = when (this) {
            is Act.Request -> status == null || method in setOf("GET", "HEAD", "OPTIONS")
            is Act.CutOff -> true
            else -> false
        }

    private fun write(it: Entry): JSONObject {
        val json = JSONObject().put("at", it.at)
        it.machine?.let { json.put("machine", it.id).put("machineName", it.name) }
        it.login?.let { json.put("login", it.id).put("loginName", it.name) }
        return when (val act = it.act) {
            is Act.Request ->
                json.put("act", "request").put("method", act.method).put("host", act.host)
                    .put("path", act.path).put("status", act.status ?: 0).put("removed", act.removed)

            is Act.Signed -> json.put("act", "signed").put("host", act.host)

            is Act.Approved ->
                json.put("act", "approved").put("access", act.access.name).put("lasts", act.lasts.name)

            Act.Denied -> json.put("act", "denied")

            Act.Ended -> json.put("act", "ended")

            Act.Stopped -> json.put("act", "stopped")

            Act.CutOff -> json.put("act", "cutOff")
        }
    }

    private fun read(from: JSONObject): Entry {
        fun named(key: String) =
            if (from.has(key)) Named(from.getString(key), from.getString("${key}Name")) else null
        return Entry(
            at = from.getLong("at"),
            machine = named("machine"),
            login = named("login"),
            act = when (val act = from.getString("act")) {
                "request" -> Act.Request(
                    from.getString("method"),
                    from.getString("host"),
                    from.getString("path"),
                    from.getInt("status").takeIf { it > 0 },
                    from.getInt("removed")
                )

                "signed" -> Act.Signed(from.getString("host"))

                "approved" -> Act.Approved(
                    Access.valueOf(from.getString("access")),
                    Lasts.valueOf(from.getString("lasts"))
                )

                "denied" -> Act.Denied

                "ended" -> Act.Ended

                "stopped" -> Act.Stopped

                "cutOff" -> Act.CutOff

                else -> throw IllegalArgumentException(act)
            }
        )
    }

    private companion object {
        const val MOST = 500
    }
}
