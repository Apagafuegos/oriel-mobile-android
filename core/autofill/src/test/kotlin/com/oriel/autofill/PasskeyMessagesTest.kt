package com.oriel.autofill

import java.security.MessageDigest
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasskeyMessagesTest {
    private val create = """{"rp": {"id": "mail.example", "name": "Mail"}, "challenge": "Y2hhbGxlbmdl",
        "user": {"id": "AQID", "name": "jane", "displayName": "Jane"},
        "pubKeyCredParams": [{"type": "public-key", "alg": -7}, {"type": "public-key", "alg": -257}],
        "excludeCredentials": [{"type": "public-key", "id": "b2xk"}],
        "authenticatorSelection": {"userVerification": "required"}}"""
    private val get = """{"rpId": "mail.example", "challenge": "Y2hhbGxlbmdl",
        "allowCredentials": [{"type": "public-key", "id": "b2xk"}]}"""
    private val app = App("com.mail", setOf("00:01:FF"))

    private fun decoded(text: String) = Base64.getUrlDecoder().decode(text)

    @Test
    fun signsForAnApp() {
        val caller = checkNotNull(PasskeyCaller.ofApp(app, isNew = true, create))
        val asked = JSONObject(PasskeyMessages.createRequest(create, caller, isVerified = true))
        assertEquals("https://mail.example", asked.getString("origin"))
        assertEquals("mail.example", asked.getString("rp_id"))
        assertEquals("[-7,-257]", asked.getJSONArray("algorithms").toString())
        assertTrue(asked.getBoolean("user_verified"))

        val made = """{"credential_id": "bmV3", "client_data_json": "", "authenticator_data": "YQ",
            "attestation_object": "Yg", "public_key": "Yw", "public_key_algorithm": -7}"""
        val answer = JSONObject(PasskeyMessages.createResponse(made, caller))
        val shown = decoded(answer.getJSONObject("response").getString("clientDataJSON"))
        val hash = MessageDigest.getInstance("SHA-256").digest(shown)
        assertEquals(
            asked.getString("client_data_hash"),
            Base64.getUrlEncoder().withoutPadding().encodeToString(hash)
        )
        val data = JSONObject(shown.decodeToString())
        assertEquals("webauthn.create", data.getString("type"))
        assertEquals("Y2hhbGxlbmdl", data.getString("challenge"))
        assertEquals("android:apk-key-hash:AAH_", data.getString("origin"))
        assertEquals("com.mail", data.getString("androidPackageName"))
        assertEquals("bmV3", answer.getString("rawId"))

        assertNull(PasskeyCaller.ofApp(app.copy(certificates = setOf("00", "01")), true, create))
    }

    @Test
    fun usesWhatABrowserHasHashed() {
        val caller = PasskeyCaller.ofBrowser("https://login.mail.example", ByteArray(32) { 1 })
        val asked = JSONObject(PasskeyMessages.getRequest(get, caller, isVerified = false))
        assertEquals("https://login.mail.example", asked.getString("origin"))
        assertEquals(32, decoded(asked.getString("client_data_hash")).size)
        assertEquals("""["b2xk"]""", asked.getJSONArray("allow_credentials").toString())
        val used = """{"credential_id": "b2xk", "client_data_json": "", "authenticator_data": "YQ",
            "signature": "Yg", "user_handle": null}"""
        val answer = JSONObject(PasskeyMessages.getResponse(used, caller)).getJSONObject("response")
        assertTrue(!answer.has("userHandle") && answer.getString("signature") == "Yg")
    }

    @Test
    fun readsWhatASiteAsks() {
        assertEquals("mail.example", PasskeyMessages.siteOf(create))
        assertEquals("mail.example", PasskeyMessages.siteOf(get))
        assertNull(PasskeyMessages.siteOf("{}") ?: PasskeyMessages.siteOf("nonsense"))
        assertEquals(PasskeyMessages.Verification.Required, PasskeyMessages.verificationIn(create))
        assertEquals(PasskeyMessages.Verification.Preferred, PasskeyMessages.verificationIn(get))
        assertEquals(listOf("b2xk"), PasskeyMessages.excludedIn(create))
        assertEquals("jane", PasskeyMessages.userNameIn(create))
    }
}
