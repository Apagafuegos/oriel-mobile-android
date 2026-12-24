package com.oriel.vault

import com.oriel.core.Tokens
import com.oriel.core.isDeviceRevoked
import com.oriel.core.refreshRequest
import com.oriel.core.tokensFromAnswer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * What the server accepts instead of the password. A key of this device encrypts it, and not the
 * vault, so that a locked phone can fetch changes too.
 */
internal class TokenStore(
    private val file: File,
    private val sealer: Sealer,
    private val connection: Connection,
    private val now: () -> Long
) {
    /** The server refuses to renew the tokens. */
    class Ended(val isRevoked: Boolean) : Exception()

    private class Stored(val access: String, val refresh: String, val expiresAt: Long)

    /** One at a time. Using a refresh token twice ends the session of this device. */
    private val mutex = Mutex()

    suspend fun replace(tokens: Tokens) = mutex.withLock {
        withContext(Dispatchers.IO) { store(tokens) }
        Unit
    }

    /** An access token. `refused` is one that the server did not accept, although it looked valid. */
    suspend fun access(server: String, refused: String? = null): String = mutex.withLock {
        // The old token is worthless as soon as the server has it, so this has to reach the end.
        withContext(NonCancellable + Dispatchers.IO) {
            val stored = load() ?: throw Ended(isRevoked = false)
            if (stored.access != refused && stored.expiresAt - MARGIN_MS > now()) {
                return@withContext stored.access
            }
            val answer = connection.send(server, refreshRequest(stored.refresh))
            val next = tokensFromAnswer(answer.status.toUShort(), answer.body)
            when {
                next != null -> store(next).access

                answer.status == UNAUTHORIZED -> {
                    file.delete()
                    throw Ended(isDeviceRevoked(answer.body))
                }

                answer.status == 0 -> throw VaultException(Problem.Offline)

                else -> throw VaultException(Problem.Server)
            }
        }
    }

    suspend fun clear() = mutex.withLock {
        withContext(Dispatchers.IO) { file.delete() }
        Unit
    }

    private fun store(tokens: Tokens): Stored {
        val expiresAt = now() + tokens.expiresInSecs.toLong() * 1000
        val json = JSONObject()
            .put("access", tokens.accessToken)
            .put("refresh", tokens.refreshToken)
            .put("expiresAt", expiresAt)
        file.replaceBytes(sealer.seal(json.toString().toByteArray()))
        return Stored(tokens.accessToken, tokens.refreshToken, expiresAt)
    }

    private fun load(): Stored? {
        val bytes = file.readBytesOrNull()?.let(sealer::open) ?: return null
        val json = JSONObject(bytes.decodeToString())
        return Stored(json.getString("access"), json.getString("refresh"), json.getLong("expiresAt"))
    }

    companion object {
        const val UNAUTHORIZED = 401

        /** A token that expires on its way to the server is of no use. */
        private const val MARGIN_MS = 30_000
    }
}
