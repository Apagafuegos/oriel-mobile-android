package com.oriel.vault

import com.oriel.core.ApiRequest
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** `status` is 0 if there was none. */
internal class Answer(val status: Int, val body: String)

/** The only place that uses the network. It talks to the server of the user and to nobody else. */
internal class Connection {
    val client: OkHttpClient = OkHttpClient.Builder()
        // A redirect would hand the token and the message to another address.
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(Duration.ofSeconds(60))
        .build()

    /** `server` is an origin from `parseServerUrl`. */
    suspend fun send(server: String, request: ApiRequest, token: String? = null): Answer {
        check(request.path.startsWith("/api/v1/"))
        val message = Request.Builder()
            .url(server + request.path)
            .method(request.method, request.body?.toByteArray()?.toRequestBody(JSON))
            .header("accept", "application/json")
        if (token != null) message.header("authorization", "Bearer $token")
        return runInterruptible(Dispatchers.IO) {
            try {
                client.newCall(message.build()).execute().use { Answer(it.code, it.body.string()) }
            } catch (_: IOException) {
                Answer(0, "")
            }
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
