package com.oriel.vault

import com.oriel.core.ApiRequest
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** With the relay of a real server, whose address is in `ORIEL_SERVER`. */
class RelayTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = System.getenv("ORIEL_SERVER").orEmpty()
    private val connection = Connection()
    private val sealer = object : Sealer {
        override fun seal(bytes: ByteArray) = bytes

        override fun open(sealed: ByteArray) = sealed
    }
    private val phone by lazy { OrielVault(folder.root, sealer, "Test phone") }

    @Before
    fun needsRelay() = runBlocking {
        assumeTrue("ORIEL_SERVER is not set", server.isNotEmpty())
        val answer = connection.send(server, ApiRequest("POST", "/api/v1/relay/ticket", ""))
        assumeTrue("This server has no relay yet", answer.status == TokenStore.UNAUTHORIZED)
        phone.register(
            server,
            "test-${UUID.randomUUID()}@example.com",
            "crumpled-otter-violin-77".toByteArray()
        )
    }

    /** What the listener has heard. */
    private class Heard : RelayListener {
        val line = CompletableDeferred<RelayLine>()
        val frames = Channel<ByteArray>(Channel.UNLIMITED)

        override fun onOpen(line: RelayLine) {
            this.line.complete(line)
        }

        override fun onFrame(frame: ByteArray) {
            frames.trySend(frame)
        }
    }

    /** The other side, which this app does not have. */
    private inner class Agent : WebSocketListener() {
        val frames = Channel<ByteArray>(Channel.UNLIMITED)
        lateinit var socket: WebSocket

        suspend fun join(path: String = "ws?") = apply {
            val tokens =
                TokenStore(File(folder.root, "tokens"), sealer, connection, System::currentTimeMillis)
            val answer = connection.send(
                server,
                ApiRequest("POST", "/api/v1/relay/ticket", ""),
                tokens.access(server)
            )
            val ticket = JSONObject(answer.body).getString("ticket")
            val address = "$server/api/v1/relay/${path}role=agent&ticket=$ticket"
            socket = connection.client.newWebSocket(Request.Builder().url(address).build(), this)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            frames.trySend(bytes.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            frames.close()
            webSocket.close(1000, null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            frames.close()
        }
    }

    @Test
    fun anAgentReachesThePhoneUntilTheUserStopsIt() = runBlocking {
        // The phone does not have to be unlocked for this.
        phone.lock()
        val heard = Heard()
        val serving = async { phone.serveRelay(heard) }
        withTimeout(10_000) {
            val line = heard.line.await()
            val agent = Agent().join()
            val large = ByteArray(100_000) { it.toByte() }
            agent.socket.send(large.toByteString())
            assertArrayEquals(large, heard.frames.receive())
            assertTrue(line.send("answer".toByteArray()))
            assertEquals("answer", agent.frames.receive().decodeToString())

            serving.cancelAndJoin()
            assertFalse(line.send("late".toByteArray()))
            // Nobody is there for the next one. The server takes a moment to notice.
            var isGone = false
            while (!isGone) {
                val next = Agent().join()
                isGone = next.frames.receiveCatching().isClosed
            }
        }
    }

    @Test
    fun onlyTheSameCodeLeadsToThePhone() = runBlocking {
        val heard = Heard()
        val meeting = async { phone.meetAtRelay("KQ7M-2XWP-9RTD", heard) }
        withTimeout(10_000) {
            val line = heard.line.await()
            // The connection for requests is another one, and so is every other code.
            assertTrue(Agent().join().frames.receiveCatching().isClosed)
            val stranger = Agent().join("pair/ws?code=KQ7M-2XWP-9RTE&")
            stranger.socket.send("stranger".toByteArray().toByteString())
            val agent = Agent().join("pair/ws?code=KQ7M-2XWP-9RTD&")
            agent.socket.send("agent".toByteArray().toByteString())
            assertEquals("agent", heard.frames.receive().decodeToString())
            assertTrue(line.send("phone".toByteArray()))
            assertEquals("phone", agent.frames.receive().decodeToString())
            assertTrue(heard.frames.tryReceive().isFailure && stranger.frames.tryReceive().isFailure)
            line.close()
            assertEquals(RelayEnd.Closed, meeting.await())
            stranger.socket.cancel()
        }
    }

    @Test
    fun saysHowAConnectionHasEnded() = runBlocking {
        val heard = Heard()
        val serving = async { phone.serveRelay(heard) }
        withTimeout(10_000) {
            heard.line.await().close()
            assertEquals(RelayEnd.Closed, serving.await())
        }
        phone.signOut()
        try {
            phone.serveRelay(Heard())
            fail("Nobody is signed in")
        } catch (error: VaultException) {
            assertEquals(Problem.SignInNeeded, error.problem)
        }
    }
}
