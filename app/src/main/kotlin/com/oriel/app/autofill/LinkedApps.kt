package com.oriel.app.autofill

import com.oriel.autofill.App
import com.oriel.autofill.Target
import com.oriel.vault.Sealer
import com.oriel.vault.readBytesOrNull
import com.oriel.vault.replaceBytes
import java.io.File
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What the user has decided about apps and websites on this phone: which logins an app gets, and where
 * never to save anything. Goes with the account.
 */
class LinkedApps(private val directory: File, private val sealer: Sealer) {
    private val file get() = File(directory, "apps")

    @Synchronized
    fun itemsOf(app: App): Set<String> =
        read().optJSONObject(LINKS)?.optJSONArray(app.identity).strings().toSet()

    @Synchronized
    fun link(app: App, itemId: String) = change { all ->
        val links = all.optJSONObject(LINKS) ?: JSONObject().also { all.put(LINKS, it) }
        links.put(app.identity, JSONArray((links.optJSONArray(app.identity).strings() + itemId).distinct()))
    }

    /** Where never to save, as [keyOf] writes it. */
    @get:Synchronized
    val refused: List<String> get() = read().optJSONArray(REFUSED).strings()

    @Synchronized
    fun refuse(key: String) = change {
        it.put(REFUSED, JSONArray((it.optJSONArray(REFUSED).strings() + key).distinct()))
    }

    @Synchronized
    fun allow(key: String) = change { it.put(REFUSED, JSONArray(it.optJSONArray(REFUSED).strings() - key)) }

    private fun change(change: (JSONObject) -> Unit) =
        file.replaceBytes(sealer.seal(read().also(change).toString().toByteArray()))

    private fun read(): JSONObject = try {
        JSONObject(file.readBytesOrNull()?.let(sealer::open)?.decodeToString() ?: "{}")
    } catch (_: JSONException) {
        JSONObject()
    }

    companion object {
        private const val LINKS = "links"
        private const val REFUSED = "refused"

        /** The name of a website, or `androidapp://` and the name of a package. */
        fun keyOf(target: Target) = when (target) {
            is Target.Site -> target.host
            is Target.Native -> Callers.addressOf(target.app)
        }
    }
}

private fun JSONArray?.strings() = (0 until (this?.length() ?: 0)).map { this!!.getString(it) }
