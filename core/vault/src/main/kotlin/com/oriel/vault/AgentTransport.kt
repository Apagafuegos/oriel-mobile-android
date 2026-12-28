package com.oriel.vault

import com.oriel.core.AgentHttpHeader
import com.oriel.core.AgentHttpTransport
import com.oriel.core.AgentHttpWireRequest
import com.oriel.core.AgentHttpWireResponse
import com.oriel.core.OrielException
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink

/**
 * Makes one request that the core has prepared, with the secret already in it. It goes only to the
 * addresses that the core has checked, over a connection that nothing else uses, and it follows nobody.
 */
class AgentTransport(private val client: OkHttpClient = CLIENT) : AgentHttpTransport {
    private val lock = Any()
    private var call: Call? = null
    private var isOver = false

    /** Gives it up at once, also if it has not started yet. */
    fun cancel() {
        val current = synchronized(lock) {
            isOver = true
            call
        }
        current?.cancel()
    }

    override fun send(request: AgentHttpWireRequest): AgentHttpWireResponse = try {
        val next = pinned(request).newCall(messageOf(request))
        synchronized(lock) {
            // One request is one approval.
            if (isOver || call != null) throw IOException("Given up")
            call = next
        }
        next.execute().use(::answerOf)
    } catch (_: IOException) {
        throw OrielException.Server(0u)
    } catch (_: IllegalArgumentException) {
        // Its message could have the secret in it, so it stays here.
        throw OrielException.Malformed()
    }

    private fun pinned(request: AgentHttpWireRequest): OkHttpClient {
        val addresses = request.pinnedIps.map(InetAddress::getByName)
        return client.newBuilder()
            .dns(
                object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        if (hostname != request.host) throw UnknownHostException(hostname)
                        return addresses
                    }
                }
            )
            // Whoever runs a proxy would look up the address again.
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .build()
    }

    private fun messageOf(request: AgentHttpWireRequest): Request {
        val message = Request.Builder().url(addressOf(request))
        for ((name, value) in request.headers) if (name.lowercase() !in OURS) message.addHeader(name, value)
        val isWithoutBody = request.method == "GET" || request.method == "HEAD"
        require(!isWithoutBody || request.body.isEmpty())
        return message.method(request.method, if (isWithoutBody) null else Once(request.body)).build()
    }

    /** Refuses what means something else to us than to the core, which has judged this address. */
    private fun addressOf(request: AgentHttpWireRequest): HttpUrl {
        val url = requireNotNull(request.url.toHttpUrlOrNull())
        require(url.isHttps && url.host == request.host && url.port == request.port.toInt())
        require(url.username.isEmpty() && url.password.isEmpty())
        require(request.url.none { it == '#' || it == '\\' || it <= ' ' })
        val path = request.url.substringAfter("://").substringAfter('/', "").substringBefore('?')
        require(path.split('/').none { it.lowercase().replace("%2e", ".") in DOTS })
        return url
    }

    private fun answerOf(answer: Response): AgentHttpWireResponse {
        val body = Buffer()
        val source = answer.body.source()
        while (source.read(body, CHUNK) != -1L) if (body.size > MOST_BYTES) throw IOException("Too much")
        return AgentHttpWireResponse(
            status = answer.code.toUShort(),
            headers = answer.headers.map { (name, value) -> AgentHttpHeader(name, value) },
            body = body.readByteArray()
        )
    }

    /** Never goes out a second time, because it may change something. */
    private class Once(private val bytes: ByteArray) : RequestBody() {
        override fun contentType() = null

        override fun contentLength() = bytes.size.toLong()

        override fun isOneShot() = true

        override fun writeTo(sink: BufferedSink) {
            sink.write(bytes)
        }
    }

    private companion object {
        val CLIENT = OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(15))
            // Some services think for a while before they say anything.
            .readTimeout(Duration.ofMinutes(2))
            .callTimeout(Duration.ofMinutes(2))
            .build()

        /** These describe the connection, and the client knows better. */
        val OURS = setOf("host", "content-length", "transfer-encoding", "connection")
        val DOTS = setOf(".", "..")
        const val CHUNK = 64 * 1024L

        /** The core takes twice as much, but this has to fit into the memory of a phone. */
        const val MOST_BYTES = 16 * 1024 * 1024L
    }
}
