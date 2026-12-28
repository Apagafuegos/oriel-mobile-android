package com.oriel.vault

import com.oriel.core.AgentHttpHeader
import com.oriel.core.AgentHttpWireRequest
import com.oriel.core.OrielException
import java.net.InetAddress
import java.security.KeyStore
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against a website on this computer, which only the pinned address leads to. */
class AgentTransportTest {
    private val password = "test12".toCharArray()
    private val keys = KeyStore.getInstance("PKCS12").apply {
        load(AgentTransportTest::class.java.getResourceAsStream("/agent.example.p12"), password)
    }
    private val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(keys) }.trustManagers
    private val tls = SSLContext.getInstance("TLS").apply {
        val own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        init(own.apply { init(keys, password) }.keyManagers, trust, null)
    }
    private val client = OkHttpClient.Builder()
        .sslSocketFactory(tls.socketFactory, trust.single() as X509TrustManager)
        .callTimeout(Duration.ofSeconds(20))
        .build()
    private val socket = tls.serverSocketFactory
        .createServerSocket(0, 5, InetAddress.getByName(HERE)) as SSLServerSocket

    /** What every request looked like. */
    private val heard = CopyOnWriteArrayList<String>()
    private val hasRequest = CountDownLatch(1)

    /** `null` for no answer at all. */
    @Volatile
    private var answer: ByteArray? = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nX-A: 1\r\n\r\nok".toByteArray()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) runCatching { serve(socket.accept() as SSLSocket) }
        }
    }

    private fun serve(it: SSLSocket) = it.use {
        val input = it.inputStream
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
        val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        heard += head.toString() + input.readNBytes(length).decodeToString()
        hasRequest.countDown()
        val bytes = answer
        if (bytes == null) input.read() else it.outputStream.write(bytes)
    }

    @After
    fun stop() = socket.close()

    private fun request(
        url: String = "https://$HOST:${socket.localPort}/repos?a=1",
        method: String = "GET",
        body: String = "",
        host: String = HOST,
        ips: List<String> = listOf(HERE)
    ) = AgentHttpWireRequest(
        method = method,
        url = url,
        host = host,
        port = socket.localPort.toUShort(),
        pinnedIps = ips,
        headers = listOf(
            AgentHttpHeader("Authorization", "Bearer secret"),
            AgentHttpHeader("Host", "evil.example"),
            AgentHttpHeader("Content-Length", "999")
        ),
        body = body.toByteArray()
    )

    private fun send(request: AgentHttpWireRequest) = AgentTransport(client).send(request)

    @Test
    fun goesOnlyToThePinnedAddress() {
        val got = send(request(method = "POST", body = "hello"))
        assertEquals(200, got.status.toInt())
        assertEquals("ok", got.body.decodeToString())
        assertTrue(got.headers.any { it.name.equals("x-a", ignoreCase = true) && it.value == "1" })
        val seen = heard.single()
        assertTrue(seen, seen.startsWith("POST /repos?a=1 HTTP/1.1\r\n") && seen.endsWith("\r\n\r\nhello"))
        assertTrue(seen, "Authorization: Bearer secret" in seen && "Content-Length: 5" in seen)
        assertTrue(seen, "Host: $HOST:${socket.localPort}" in seen && "evil" !in seen)
        // The name alone leads nowhere, and there is no other way to it.
        assertThrows(OrielException.Server::class.java) { send(request(ips = emptyList())) }
        assertThrows(OrielException.Server::class.java) { send(request(ips = listOf("127.0.0.77"))) }
        assertEquals(1, heard.size)
    }

    @Test
    fun followsNobody() {
        for (status in listOf(301, 302, 303, 307, 308)) {
            answer = (
                "HTTP/1.1 $status Moved\r\nContent-Length: 0\r\n" +
                    "Location: https://$HOST:${socket.localPort}/other\r\n\r\n"
                ).toByteArray()
            assertEquals(status, send(request()).status.toInt())
        }
        assertEquals(5, heard.size)
        assertTrue(heard.none { "/other" in it })
    }

    @Test
    fun refusesAddressesThatMeanSomethingElse() {
        val port = socket.localPort
        val odd = listOf(
            "http://$HOST:$port/",
            "https://other.example:$port/",
            "https://$HOST:1/",
            "https://jane@$HOST:$port/",
            "https://$HOST:$port/a/../b",
            "https://$HOST:$port/a/%2e%2E/b",
            "https://$HOST:$port/a\\b",
            "https://$HOST:$port/a#b",
            "https://$HOST:$port/a b",
            "nonsense"
        )
        for (url in odd) assertThrows(url, OrielException.Malformed::class.java) { send(request(url)) }
        assertThrows(OrielException.Malformed::class.java) { send(request(method = "GET", body = "x")) }
        assertTrue(heard.isEmpty())
    }

    @Test
    fun endsAtOnce() {
        answer = null
        val transport = AgentTransport(client)
        val stopper = thread {
            hasRequest.await(10, TimeUnit.SECONDS)
            transport.cancel()
        }
        val start = System.nanoTime()
        assertThrows(OrielException.Server::class.java) { transport.send(request()) }
        assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(10))
        stopper.join()
        // Also before it has started, and never a second time.
        assertThrows(OrielException.Server::class.java) { transport.send(request()) }
        assertEquals(1, heard.size)
    }

    @Test
    fun takesOnlyWhatFitsIntoMemory() {
        val large = ByteArray(17 * 1024 * 1024)
        answer = "HTTP/1.1 200 OK\r\nContent-Length: ${large.size}\r\n\r\n".toByteArray() + large
        assertThrows(OrielException.Server::class.java) { send(request()) }
    }

    @Test
    fun findsTheWebsitesOfALogin() {
        fun of(vararg addresses: String) = websitesOf(addresses.toList())
        assertEquals(listOf("github.com"), of("https://github.com/login", "GitHub.com", "http://github.com"))
        assertEquals(listOf("git.example.com:8443"), of("https://git.example.com:8443/a"))
        assertEquals(
            emptyList<String>(),
            of("androidapp://com.example", "*.example.com", "", "https://[::1]/", "https://10.0.0.1")
        )
        assertFalse(of("https://ex%61mple.com").any { '%' in it })
    }

    private companion object {
        /** Nobody can own a name under it, see RFC 6761. */
        const val HOST = "agent.example"
        const val HERE = "127.0.0.1"
    }
}
