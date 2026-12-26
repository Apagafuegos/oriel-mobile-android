package com.oriel.autofill

import java.security.MessageDigest
import java.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Who a passkey is used for, and what gets signed about it. */
class PasskeyCaller private constructor(
    /** The website, also for its app. */
    val siteOrigin: String,
    private val clientData: String?,
    private val clientDataHash: ByteArray
) {
    internal val hash get() = encode(clientDataHash)

    /** What the site gets as `clientDataJSON`. A browser puts its own there. */
    internal val shown get() = encode((clientData ?: "{}").toByteArray())

    companion object {
        /** A trusted browser at `origin`, which has its own client data. */
        fun ofBrowser(origin: String, clientDataHash: ByteArray) = PasskeyCaller(origin, null, clientDataHash)

        /** A trusted browser that leaves the client data to us. */
        fun ofBrowser(origin: String, isNew: Boolean, request: String): PasskeyCaller =
            of(origin, dataOf(isNew, request, origin))

        /** An app that the site has already confirmed. */
        fun ofApp(app: App, isNew: Boolean, request: String): PasskeyCaller? {
            // Only one signature can be named.
            val certificate = app.certificates.singleOrNull() ?: return null
            val key = certificate.split(':').map { it.toInt(HEX).toByte() }.toByteArray()
            val data = dataOf(isNew, request, "android:apk-key-hash:${encode(key)}")
                .put("androidPackageName", app.packageName)
            return of("https://${PasskeyMessages.siteOf(request)}", data)
        }

        private fun of(origin: String, data: JSONObject): PasskeyCaller {
            // Slashes do not need it, and some sites compare the text.
            val text = data.toString().replace("\\/", "/")
            return PasskeyCaller(
                origin,
                text,
                MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            )
        }

        private fun dataOf(isNew: Boolean, request: String, origin: String) = JSONObject()
            .put("type", if (isNew) "webauthn.create" else "webauthn.get")
            .put("challenge", JSONObject(request).getString("challenge").trimEnd('='))
            .put("origin", origin)
            .put("crossOrigin", false)

        private const val HEX = 16
    }
}

/** Translates between the messages of WebAuthn and those of the core. */
object PasskeyMessages {
    enum class Verification { Required, Preferred, Discouraged }

    /** The `rpId`. */
    fun siteOf(request: String): String? = parsed(request)?.let {
        it.optString("rpId").ifEmpty { it.optJSONObject("rp")?.optString("id").orEmpty() }.ifEmpty { null }
    }

    /** The passkeys that the site accepts, or none if it takes any. */
    fun allowedIn(request: String): List<String> = idsIn(request, "allowCredentials")

    /** Those that it has already, so that nobody gets a second one in the same vault. */
    fun excludedIn(request: String): List<String> = idsIn(request, "excludeCredentials")

    fun userNameIn(request: String): String? =
        parsed(request)?.optJSONObject("user")?.optString("name")?.ifEmpty { null }

    fun verificationIn(request: String): Verification {
        val it = parsed(request)
        val asked = it?.optString("userVerification").orEmpty().ifEmpty {
            it?.optJSONObject("authenticatorSelection")?.optString("userVerification").orEmpty()
        }
        return when (asked) {
            "required" -> Verification.Required
            "discouraged" -> Verification.Discouraged
            else -> Verification.Preferred
        }
    }

    fun createRequest(request: String, caller: PasskeyCaller, isVerified: Boolean): String {
        val it = JSONObject(request)
        val user = it.getJSONObject("user")
        val algorithms = it.getJSONArray("pubKeyCredParams").objects().filter {
            it.optString("type") ==
                "public-key"
        }
        return common(it, siteOf(request), caller, isVerified)
            .putOpt("rp_name", it.optJSONObject("rp")?.optString("name"))
            .put("user_handle", user.getString("id").trimEnd('='))
            .putOpt("user_name", user.optString("name").ifEmpty { null })
            .putOpt("user_display_name", user.optString("displayName").ifEmpty { null })
            .put("algorithms", JSONArray(algorithms.map { it.getLong("alg") }))
            .put("discoverable", true)
            .toString()
    }

    fun getRequest(request: String, caller: PasskeyCaller, isVerified: Boolean): String =
        common(JSONObject(request), siteOf(request), caller, isVerified)
            .put("allow_credentials", JSONArray(allowedIn(request)))
            .toString()

    private fun common(request: JSONObject, site: String?, caller: PasskeyCaller, isVerified: Boolean) =
        JSONObject()
            .put("origin", caller.siteOrigin)
            .putOpt("rp_id", site)
            .put("challenge", request.getString("challenge").trimEnd('='))
            .put("client_data_hash", caller.hash)
            .put("cross_origin", false)
            .put("user_verified", isVerified)

    /** `made` is the answer of the core. */
    fun createResponse(made: String, caller: PasskeyCaller): String {
        val it = JSONObject(made)
        val response = JSONObject()
            .put("clientDataJSON", caller.shown)
            .put("attestationObject", it.getString("attestation_object"))
            .put("authenticatorData", it.getString("authenticator_data"))
            .put("publicKey", it.getString("public_key"))
            .put("publicKeyAlgorithm", it.getLong("public_key_algorithm"))
            .put("transports", JSONArray(listOf("internal", "hybrid")))
        val extensions = JSONObject().put("credProps", JSONObject().put("rk", true))
        return credential(it.getString("credential_id"), response, extensions)
    }

    fun getResponse(used: String, caller: PasskeyCaller): String {
        val it = JSONObject(used)
        val response = JSONObject()
            .put("clientDataJSON", caller.shown)
            .put("authenticatorData", it.getString("authenticator_data"))
            .put("signature", it.getString("signature"))
        if (!it.isNull("user_handle")) response.put("userHandle", it.getString("user_handle"))
        return credential(it.getString("credential_id"), response, JSONObject())
    }

    private fun credential(id: String, response: JSONObject, extensions: JSONObject) = JSONObject()
        .put("id", id)
        .put("rawId", id)
        .put("type", "public-key")
        .put("authenticatorAttachment", "platform")
        .put("response", response)
        .put("clientExtensionResults", extensions)
        .toString()

    private fun idsIn(request: String, key: String) =
        parsed(request)?.optJSONArray(key)?.objects().orEmpty().map { it.optString("id").trimEnd('=') }

    private fun parsed(request: String): JSONObject? = try {
        JSONObject(request)
    } catch (_: JSONException) {
        null
    }
}

private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
