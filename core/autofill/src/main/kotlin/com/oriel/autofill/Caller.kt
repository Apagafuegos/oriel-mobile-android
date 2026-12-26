package com.oriel.autofill

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** An app that asks for something, as the system knows it. */
data class App(
    val packageName: String,
    /** SHA-256 of what it is signed with, as `AB:CD:…`. Never empty. */
    val certificates: Set<String>
) {
    /** The same for every version of the app, and different for a copy by somebody else. */
    val identity get() = "$packageName|${certificates.sorted().joinToString("|")}"
}

/** Who gets what is filled in. */
sealed interface Target {
    /** A website in a trusted browser. */
    data class Site(val scheme: String, val host: String) : Target {
        val origin get() = "$scheme://$host"
    }

    data class Native(val app: App) : Target
}

/** The browsers that are believed when they say which website they show. */
class Browsers(json: String) {
    private val known: Map<String, Set<String>>

    init {
        val apps = JSONObject(json).getJSONArray("apps")
        known = apps.objects().filter { it.optString("type") == "android" }
            .map { it.getJSONObject("info") }
            .groupBy({ it.getString("package_name") }) { info ->
                // Whoever has a phone for developers may sign system apps themselves.
                info.getJSONArray("signatures").objects().filter { it.optString("build") != "userdebug" }
                    .map { it.getString("cert_fingerprint_sha256").uppercase() }
            }
            .mapValues { (_, lists) -> lists.flatten().toSet() }
    }

    fun trusts(app: App) = known[app.packageName]?.containsAll(app.certificates) == true

    /** The target of a form. What any other app says about websites is ignored. */
    fun targetOf(app: App, webDomain: String?, webScheme: String?): Target {
        if (webDomain == null || !trusts(app)) return Target.Native(app)
        // One that does not say how it is connected may be connected without encryption.
        val scheme = if (webScheme.equals("https", ignoreCase = true)) "https" else "http"
        return Target.Site(scheme, webDomain.lowercase().trimEnd('.'))
    }
}

/**
 * Digital Asset Links: what a website says about the apps that belong to it. The website is asked
 * directly, and only when its own app is already open.
 */
class AssetLinks(
    /** The text at an address, or `null`. Must not follow redirects. */
    private val fetch: suspend (address: String) -> String?,
    private val now: () -> Long
) {
    private class Known(val statements: List<JSONObject>?, val until: Long)

    private val cache = HashMap<String, Known>()

    /** Whether the website lets this app use its logins. */
    suspend fun connects(host: String, app: App): Boolean =
        app.certificates.isNotEmpty() && statementsOf(host).orEmpty().any { isAbout(it, app) }

    private suspend fun statementsOf(host: String): List<JSONObject>? {
        synchronized(cache) { cache[host]?.takeIf { it.until > now() } }?.let { return it.statements }
        val statements = read("https://$host/.well-known/assetlinks.json")?.let { found ->
            // A list may point to others, but not for ever.
            found + found.mapNotNull { it.optString("include").takeIf { url -> url.startsWith("https://") } }
                .take(MAX_INCLUDES).flatMap { read(it).orEmpty() }
        }
        val valid = if (statements == null) FAILED_MS else FOUND_MS
        synchronized(cache) { cache[host] = Known(statements, now() + valid) }
        return statements
    }

    private suspend fun read(address: String): List<JSONObject>? = try {
        fetch(address)?.let { JSONArray(it).objects() }
    } catch (_: JSONException) {
        null
    }

    private fun isAbout(statement: JSONObject, app: App): Boolean {
        val relations = statement.optJSONArray("relation")?.strings().orEmpty()
        val target = statement.optJSONObject("target") ?: return false
        val certificates = target.optJSONArray("sha256_cert_fingerprints")?.strings().orEmpty()
            .map(String::uppercase)
        return LOGINS in relations && target.optString("namespace") == "android_app" &&
            target.optString("package_name") == app.packageName && certificates.containsAll(app.certificates)
    }

    companion object {
        private const val LOGINS = "delegate_permission/common.get_login_creds"
        private const val MAX_INCLUDES = 5
        private val NAME_LENGTHS = listOf(2, 3)
        private const val FOUND_MS = 24 * 60 * 60 * 1000L
        private const val FAILED_MS = 60 * 60 * 1000L

        /** Where an app may belong to by its name: `twitter.com` for `com.twitter.android`. */
        fun hostsIn(packageName: String): List<String> {
            val parts = packageName.lowercase().split('.')
            return NAME_LENGTHS.filter { it <= parts.size }
                .map { parts.take(it).reversed().joinToString(".") }
        }

        /** The websites that an app names in its own `asset_statements`. Only a hint where to ask. */
        fun hostsInStatements(json: String): List<String> = try {
            JSONArray(json).objects().mapNotNull { it.optJSONObject("target")?.optString("site") }
                .filter { it.startsWith("https://") }
                .map { it.removePrefix("https://").substringBefore('/').substringBefore(':').lowercase() }
        } catch (_: JSONException) {
            emptyList()
        }
    }
}

internal fun JSONArray.objects() = (0 until length()).mapNotNull(::optJSONObject)

private fun JSONArray.strings() = (0 until length()).map(::optString)
