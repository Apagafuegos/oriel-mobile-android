package com.oriel.agents

import com.oriel.vault.Sealer
import com.oriel.vault.readBytesOrNull
import com.oriel.vault.replaceBytes
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A list that a key of this phone encrypts, because it names logins. Goes with the account. */
internal class Notebook(private val file: () -> File, private val sealer: Sealer) {
    /** `null` if there is none, or nobody can read it any more. */
    fun read(): JSONObject? = try {
        file().readBytesOrNull()?.let(sealer::open)?.let { JSONObject(it.decodeToString()) }
    } catch (_: JSONException) {
        null
    } catch (_: IOException) {
        null
    }

    fun delete() = file().delete()

    /** Returns whether it is stored. */
    fun write(content: JSONObject): Boolean = try {
        file().replaceBytes(sealer.seal(content.toString().toByteArray()))
        true
    } catch (_: IOException) {
        false
    }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

internal fun JSONArray?.texts(): List<String> =
    if (this == null) emptyList() else (0 until length()).map(::getString)

/** Leaves out what this version cannot read, such as something from a newer one. */
internal fun <T : Any> List<JSONObject>.readable(read: (JSONObject) -> T): List<T> = mapNotNull {
    try {
        read(it)
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
