package com.oriel.vault

import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** The way to whoever is on the other side of the relay. */
interface RelayLine {
    /** `false` if it is not possible any more. */
    fun send(frame: ByteArray): Boolean

    /** How many bytes still wait to be sent. Whoever sends a lot has to look at this. */
    val backlog: Long

    /** Ends the connection at once. */
    fun close()
}

/** Hears from a connection to the relay, one call at a time and not on the main thread. */
interface RelayListener {
    fun onOpen(line: RelayLine)

    /** Encrypted between the machine and this phone. The server cannot read it. */
    fun onFrame(frame: ByteArray)
}

/** How a connection has ended. */
enum class RelayEnd {
    /** One of the two sides wanted it. */
    Closed,

    /** Without a word, such as when a router has forgotten it. */
    Silent
}

/** What this phone needs to answer agents while no computer of the user is on. */
interface RelayGateway {
    /**
     * Connects to the relay of the own server, also while the vault is locked, and returns when the
     * connection has ended. Cancelling this ends it at once. Fails with a [VaultException] if there was
     * none.
     */
    suspend fun serveRelay(listener: RelayListener): RelayEnd

    /**
     * Waits at the relay for a machine with the same `code`, for two minutes at most. Otherwise like
     * [serveRelay].
     */
    suspend fun meetAtRelay(code: String, listener: RelayListener): RelayEnd

    /** Lets a machine reach the relay once, within half a minute. */
    suspend fun relayTicket(): String
}

/** The WebSockets below `/api/v1/relay`. */
class Relay internal constructor(client: OkHttpClient) {
    private val client = client.newBuilder().pingInterval(PING).build()

    internal suspend fun serve(server: String, ticket: String, listener: RelayListener) =
        connect("$server/api/v1/relay/ws?ticket=$ticket&role=holder&kind=phone", listener)

    internal suspend fun meet(server: String, ticket: String, code: String, listener: RelayListener) =
        connect("$server/api/v1/relay/pair/ws?ticket=$ticket&code=$code&role=holder", listener)

    private suspend fun connect(address: String, listener: RelayListener): RelayEnd {
        val request = Request.Builder().url(address).build()
        return suspendCancellableCoroutine { waiting ->
            val socket = client.newWebSocket(request, Socket(waiting, listener))
            waiting.invokeOnCancellation { socket.cancel() }
        }
    }

    private class Socket(
        private val waiting: CancellableContinuation<RelayEnd>,
        private val listener: RelayListener
    ) : WebSocketListener() {
        private var isOpen = false
        private val ended = AtomicBoolean(false)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            isOpen = true
            if (waiting.isActive) listener.onOpen(Line(webSocket))
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // What was on its way when the user stopped it does not count any more.
            if (!waiting.isActive) return
            if (bytes.size > MOST_BYTES) return refuse(webSocket)
            listener.onFrame(bytes.toByteArray())
        }

        /** The relay only has frames. */
        override fun onMessage(webSocket: WebSocket, text: String) = refuse(webSocket)

        private fun refuse(webSocket: WebSocket) {
            webSocket.cancel()
            end(RelayEnd.Closed)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL, null)
            end(RelayEnd.Closed)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (isOpen) return end(RelayEnd.Silent)
            val problem = when (response?.code) {
                null -> Problem.Offline
                TOO_MANY -> Problem.TooManyAttempts
                else -> Problem.Server
            }
            if (ended.compareAndSet(false, true) && waiting.isActive) {
                waiting.resumeWithException(VaultException(problem))
            }
        }

        private fun end(how: RelayEnd) {
            if (ended.compareAndSet(false, true) && waiting.isActive) waiting.resume(how)
        }

        private inner class Line(private val socket: WebSocket) : RelayLine {
            override fun send(frame: ByteArray) =
                waiting.isActive && frame.size <= MOST_BYTES && socket.send(frame.toByteString())

            override val backlog get() = socket.queueSize()

            override fun close() {
                end(RelayEnd.Closed)
                socket.cancel()
            }
        }
    }

    companion object {
        /**
         * How soon a dead connection is noticed. Only counts while the phone is awake, so whoever wakes
         * it for the connection has to keep it awake for this long.
         */
        val PING: Duration = Duration.ofSeconds(20)

        /** The relay does not take more than this either. */
        private const val MOST_BYTES = 128 * 1024
        private const val TOO_MANY = 429
        private const val NORMAL = 1000
    }
}
