package com.oriel.vault

import java.io.File
import java.util.Base64
import org.json.JSONException
import org.json.JSONObject

/** The account in use, or the last one after signing out. */
internal data class Account(
    val server: String,
    val email: String,
    val userId: String,
    val deviceId: String,
    /** Opens the vault together with the password. `null` after signing out. */
    val unlockRecord: ByteArray?
)

internal class AccountFile(private val file: File) {
    fun read(): Account? {
        val bytes = file.readBytesOrNull() ?: return null
        return try {
            val json = JSONObject(bytes.decodeToString())
            Account(
                server = json.getString("server"),
                email = json.getString("email"),
                userId = json.getString("userId"),
                deviceId = json.getString("deviceId"),
                unlockRecord = json.optString("unlockRecord")
                    .takeIf(String::isNotEmpty)
                    ?.let(Base64.getDecoder()::decode)
            )
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun write(account: Account) {
        val json = JSONObject()
            .put("server", account.server)
            .put("email", account.email)
            .put("userId", account.userId)
            .put("deviceId", account.deviceId)
            .put("unlockRecord", account.unlockRecord?.let(Base64.getEncoder()::encodeToString))
        file.replaceBytes(json.toString().toByteArray())
    }
}

/** Wrong passwords in a row. Guessing on the device itself gets slower with each. */
internal class Attempts(private val file: File, private val now: () -> Long) {
    private var count = 0

    /** Milliseconds since 1970. */
    var retryAt = 0L
        private set

    init {
        val parts = file.readBytesOrNull()?.decodeToString()?.split(' ')
        count = parts?.getOrNull(0)?.toIntOrNull() ?: 0
        // Not longer than it can be, in case the clock was wrong.
        retryAt = minOf(parts?.getOrNull(1)?.toLongOrNull() ?: 0, now() + MAX_DELAY_MS)
    }

    /** Before the password is tried, so that ending the app does not help. */
    fun begin() {
        if (retryAt > now()) throw VaultException(Problem.TooManyAttempts)
        count += 1
        val exponent = (count - FREE).coerceAtMost(MAX_EXPONENT)
        retryAt = if (exponent < 0) 0 else now() + minOf(1000L shl exponent, MAX_DELAY_MS)
        file.replaceBytes("$count $retryAt".toByteArray())
    }

    fun clear() {
        count = 0
        retryAt = 0
        file.delete()
    }

    private companion object {
        const val FREE = 3
        const val MAX_EXPONENT = 10
        const val MAX_DELAY_MS = 5 * 60_000L
    }
}
