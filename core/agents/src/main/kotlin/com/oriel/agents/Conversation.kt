package com.oriel.agents

import com.oriel.core.AgentAccessLevel
import com.oriel.core.AgentGrantInfo
import com.oriel.core.AgentHttpOutcome
import com.oriel.core.AgentIncomingMessage as Incoming
import com.oriel.core.AgentLoginName
import com.oriel.core.AgentOutgoingMessage as Outgoing
import com.oriel.core.AgentRefusal
import com.oriel.core.AgentRequestHead
import com.oriel.core.InternalException
import com.oriel.core.OrielException
import com.oriel.core.agentProtocolVersion
import com.oriel.vault.AgentLogin
import com.oriel.vault.AgentTransport
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * What one paired machine wants, after both sides know who the other is. Never waits for the desk while
 * it holds [lock], because the desk may be ending this at the same time.
 */
internal class Conversation(
    private val machineId: String,
    private val desk: HolderDesk,
    private val engine: CoreEngine,
    scope: CoroutineScope,
    /** `false` if nobody hears it any more. */
    private val say: (Outgoing) -> Boolean
) {
    /** What stands for a password on that machine, for one run and one approval. */
    private class Placeholder(
        val run: String,
        val text: String,
        val kept: CoreEngine.Kept,
        /** The core knows this one alone by it, so no other one can be meant. */
        val cell: ByteArray
    ) {
        fun isIn(head: AgentRequestHead) = head.headers.any { (_, value) ->
            text in value || text in basicOf(value)
        }
    }

    private class Upload(val run: ByteArray, val head: AgentRequestHead) {
        val body = ByteArrayOutputStream()
    }

    private sealed interface Outcome {
        class Answered(val it: AgentHttpOutcome.Ok) : Outcome

        class Refused(val why: AgentRefusal) : Outcome
    }

    private class Flight(val transport: AgentTransport, val bytes: Int)

    private val work = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.job) + Dispatchers.IO)
    private val slots = Semaphore(AT_ONCE)
    private val lock = Any()
    private var isGreeted = false
    private var isOver = false
    private var placeholders = emptyList<Placeholder>()
    private val uploads = mutableMapOf<UInt, Upload>()
    private val flights = mutableMapOf<UInt, Flight>()
    private var questions = 0

    /** Until nobody has said anything for a while. The relay does not tell when a machine leaves. */
    private var pause: Job? = null

    /** For what the machine may miss, because then it is gone. */
    private fun tell(message: Outgoing) {
        val _ = say(message)
    }

    /** One after the other. Returns `false` for what no agent says. */
    fun hear(message: Incoming): Boolean {
        if (!isGreeted && message !is Incoming.Hello) return false
        if (message !is Incoming.Data && message !is Incoming.Credit) stay()
        when (message) {
            is Incoming.Hello -> {
                if (message.version != agentProtocolVersion()) return false
                isGreeted = true
                tell(Outgoing.Hello(message.version))
            }

            is Incoming.Find -> find(message)

            is Incoming.Begin -> begin(message)

            is Incoming.Ask -> ask(message)

            is Incoming.End -> if (endRun(message.run.toHex())) desk.work(isGoingOn = false)

            is Incoming.Request -> request(message)

            is Incoming.Data -> data(message)

            is Incoming.Reset -> reset(message.stream)

            is Incoming.Sign -> refuse(message.id, AgentRefusal.Internal("SSH keys need a computer"))

            // The other side takes everything as it comes.
            is Incoming.Credit -> Unit

            // The core does not say who asked, so there is nobody to answer.
            Incoming.Unsupported -> Unit
        }
        return true
    }

    private fun stay() {
        pause?.cancel()
        pause = work.launch {
            delay(PAUSE_MS)
            desk.work(isGoingOn = false)
        }
        desk.work(isGoingOn = true)
    }

    /** Everything ends with it, also what is on its way. */
    fun end() {
        work.cancel()
        synchronized(lock) {
            isOver = true
            flights.values.forEach { it.transport.cancel() }
            uploads.clear()
            placeholders.forEach(::drop)
            placeholders = emptyList()
        }
    }

    // Logins

    private fun find(message: Incoming.Find) {
        val logins = desk.logins() ?: return refuse(message.id, AgentRefusal.HolderLocked)
        val text = message.query.trim()
        val found = logins.filter { login ->
            login.name.contains(text, ignoreCase = true) || login.hosts.any { text.lowercase() in it }
        }
        // The name of the user stays here.
        tell(
            Outgoing.Found(
                message.id,
                found.map {
                    AgentLoginName(handleOf(it.itemId), it.name, serviceOf(it.hosts)?.id, it.hosts, null)
                }
            )
        )
    }

    private fun begin(message: Incoming.Begin) {
        val grants = desk.granted() ?: return refuse(message.id, AgentRefusal.HolderLocked)
        tell(Outgoing.Answered(message.id, grants.mapNotNull { issue(message.run, it) }))
    }

    private fun ask(message: Incoming.Ask) {
        val logins = desk.logins() ?: return refuse(message.id, AgentRefusal.HolderLocked)
        if (message.wants.isEmpty() || message.wants.size > MOST_LOGINS) {
            return refuse(message.id, AgentRefusal.ProtocolViolation("one to $MOST_LOGINS logins"))
        }
        val asked = message.wants.groupBy { it.handle }.map { (handle, wants) ->
            // Does not say whether there is one that the user does not share.
            val login = logins.find { handleOf(it.itemId) == handle }
                ?: return refuse(message.id, AgentRefusal.Unapproved)
            val changes = wants.any { it.access == AgentAccessLevel.READ_WRITE }
            askedOf(login, if (changes) Access.Change else Access.Read)
        }
        val isTooMany = synchronized(lock) { (questions >= MOST_QUESTIONS).also { if (!it) questions += 1 } }
        if (isTooMany) return refuse(message.id, AgentRefusal.RateLimited)
        work.launch {
            try {
                when (val answer = desk.ask(message.run?.toHex(), asked, message.reason)) {
                    is Answer.Granted -> {
                        val run = message.run ?: ByteArray(CELL_BYTES)
                        tell(Outgoing.Answered(message.id, answer.grants.mapNotNull { issue(run, it) }))
                    }

                    is Answer.Refused -> refuse(message.id, answer.why.toCore())
                }
            } finally {
                synchronized(lock) { questions -= 1 }
            }
        }
    }

    private fun askedOf(login: AgentLogin, access: Access) = AskedLogin(
        itemId = login.itemId,
        name = login.name,
        hosts = login.hosts,
        wants = access,
        isProtected = login.isProtected,
        place = placeOf(login)
    )

    /** `null` if its value is not here. */
    private fun issue(run: ByteArray, signed: SignedGrant): AgentGrantInfo? {
        val grant = signed.grant
        val kept = engine.kept(grant.id) ?: return null
        val place = placeholderFor(run.toHex(), kept) ?: return null
        val service = serviceOf(grant.hosts)
        return AgentGrantInfo(
            handle = handleOf(grant.itemId),
            placeholder = place.text,
            hosts = grant.hosts,
            place = grant.place.toCore(),
            access = grant.access.toCore(),
            expiresAtUnix = grant.expiresAt.toULong(),
            envVars = service?.envVars.orEmpty(),
            baseUrlEnvVars = service?.baseUrlEnvVars.orEmpty()
        )
    }

    private fun placeholderFor(run: String, kept: CoreEngine.Kept): Placeholder? = synchronized(lock) {
        if (isOver) return null
        placeholders.find { it.run == run && it.kept === kept }?.let { return it }
        if (placeholders.size >= MOST_PLACEHOLDERS) return null
        val cell = ByteArray(CELL_BYTES).also(SecureRandom()::nextBytes)
        try {
            val text = kept.holder.issuePlaceholder(machineId, cell, handleOf(kept.grant.itemId))
            Placeholder(run, text, kept, cell).also { placeholders = placeholders + it }
        } catch (_: OrielException) {
            // Ended meanwhile.
            null
        }
    }

    /** Whether it was the last one. */
    private fun endRun(run: String): Boolean = synchronized(lock) {
        val (gone, left) = placeholders.partition { it.run == run }
        placeholders = left
        gone.forEach(::drop)
        left.isEmpty()
    }

    private fun drop(it: Placeholder) = it.kept.holder.endRun(machineId, it.cell)

    // Requests

    private fun request(message: Incoming.Request) {
        val stream = message.stream
        val isNew = synchronized(lock) {
            if (stream in uploads || stream in flights) return@synchronized false
            if (uploads.size + flights.size >= MOST_STREAMS) return@synchronized false
            if (message.head.hasBody) uploads[stream] = Upload(message.run, message.head)
            true
        }
        if (!isNew) return refuse(stream, AgentRefusal.RateLimited)
        if (!message.head.hasBody) start(stream, message.run, message.head, ByteArray(0))
    }

    private fun data(message: Incoming.Data) {
        val upload = synchronized(lock) {
            val upload = uploads[message.stream] ?: return
            val waiting = uploads.values.sumOf { it.body.size() } + flights.values.sumOf { it.bytes }
            if (waiting + message.bytes.size > MOST_BYTES) {
                uploads -= message.stream
                return@synchronized null
            }
            upload.body.write(message.bytes)
            if (!message.last) return
            uploads -= message.stream
            upload
        }
        if (upload == null) {
            return refuse(message.stream, AgentRefusal.ProtocolViolation("request body too large"))
        }
        start(message.stream, upload.run, upload.head, upload.body.toByteArray())
    }

    /** The agent does not want the answer any more. */
    private fun reset(stream: UInt) = synchronized(lock) {
        uploads -= stream
        flights[stream]?.transport?.cancel()
        Unit
    }

    private fun start(stream: UInt, run: ByteArray, head: AgentRequestHead, body: ByteArray) {
        val transport = engine.newTransport()
        synchronized(lock) {
            if (isOver) return
            flights[stream] = Flight(transport, body.size)
        }
        work.launch {
            try {
                slots.withPermit { serve(stream, run.toHex(), head, body, transport) }
            } finally {
                synchronized(lock) { flights -= stream }
            }
        }
    }

    private suspend fun serve(
        stream: UInt,
        run: String,
        head: AgentRequestHead,
        body: ByteArray,
        transport: AgentTransport
    ) {
        val place = synchronized(lock) { placeholders.find { it.run == run && it.isIn(head) } }
        val outcome = try {
            place?.let { execute(it, head, body, transport) }
                ?: Outcome.Refused(AgentRefusal.InvalidPlaceholder)
        } catch (_: OrielException) {
            Outcome.Refused(AgentRefusal.InvalidPlaceholder)
        } catch (_: InternalException) {
            Outcome.Refused(AgentRefusal.Internal("the core has failed"))
        }
        val answer = (outcome as? Outcome.Answered)?.it
        val status = answer?.head?.status?.toInt()
        val removed = answer?.audit?.redactions?.toInt() ?: 0
        val act = Act.Request.of(head.method, head.host, head.path, status, removed)
        desk.note(place?.kept?.grant?.itemId, act)
        when (outcome) {
            is Outcome.Answered -> answer(stream, outcome.it)
            is Outcome.Refused -> refuse(stream, outcome.why)
        }
    }

    private fun execute(
        place: Placeholder,
        head: AgentRequestHead,
        body: ByteArray,
        transport: AgentTransport
    ): Outcome {
        val grant = place.kept.grant
        // The core decides about a POST, which can be both. An approval that is good for one request is
        // not used up by one that cannot be meant.
        val least = if (head.method.uppercase() in MAY_READ) Access.Read else Access.Change
        if (!grant.access.allows(least)) {
            return Outcome.Refused(AgentRefusal.AccessLevelInsufficient(AgentAccessLevel.READ_WRITE))
        }
        return engine.running(CoreEngine.Running(grant, transport)) {
            // Another approval may have taken the place of the one that this was made for.
            if (desk.use(grant.itemId, least)?.grant?.id == grant.id) {
                val now = engine.clock.instant().epochSecond.toULong()
                when (
                    val it = place.kept.holder.executeHttp(
                        machineId,
                        place.cell,
                        head,
                        body,
                        now,
                        transport
                    )
                ) {
                    is AgentHttpOutcome.Ok -> Outcome.Answered(it)
                    is AgentHttpOutcome.Refused -> Outcome.Refused(it.refusal)
                }
            } else {
                Outcome.Refused(AgentRefusal.Unapproved)
            }
        }
    }

    private suspend fun answer(stream: UInt, outcome: AgentHttpOutcome.Ok) {
        if (!say(Outgoing.Response(stream, outcome.head))) {
            return refuse(stream, AgentRefusal.UpstreamFailed("the answer does not fit"))
        }
        val body = outcome.body
        for (from in body.indices step CHUNK) {
            // A slow connection. More than it can take would end it.
            while (desk.backlog > MOST_BACKLOG) delay(BACKLOG_MS)
            val end = minOf(from + CHUNK, body.size)
            if (!say(Outgoing.Data(stream, body.copyOfRange(from, end), end == body.size))) return
        }
    }

    private fun refuse(stream: UInt, why: AgentRefusal) {
        tell(Outgoing.Reset(stream, why))
    }

    /** Questions have numbers of the same kind as requests on the other side. */
    private fun refuse(id: ULong, why: AgentRefusal) =
        refuse(id.coerceAtMost(UInt.MAX_VALUE.toULong()).toUInt(), why)

    private companion object {
        const val CELL_BYTES = 16
        const val MOST_LOGINS = 8
        const val MOST_QUESTIONS = 8
        const val MOST_PLACEHOLDERS = 256
        const val MOST_STREAMS = 128

        /** Of all requests that are not answered yet. */
        const val MOST_BYTES = 32 * 1024 * 1024

        /** Every one can take some megabytes. */
        const val AT_ONCE = 4
        const val CHUNK = 64 * 1024
        const val PAUSE_MS = 2 * 60_000L
        const val MOST_BACKLOG = 1024 * 1024L
        const val BACKLOG_MS = 10L
        val MAY_READ = setOf("GET", "HEAD", "OPTIONS", "POST")
    }
}

private fun Refusal.toCore() = when (this) {
    Refusal.Denied -> AgentRefusal.DeniedByUser
    Refusal.Unanswered -> AgentRefusal.WaitingForUser
    Refusal.TooOften -> AgentRefusal.RateLimited
    Refusal.Stopped -> AgentRefusal.HolderStopped
}

/** The name and password of a header for basic authentication, or nothing. */
private fun basicOf(value: String): String {
    if (!value.startsWith("Basic ", ignoreCase = true)) return ""
    return try {
        Base64.getDecoder().decode(value.substring("Basic ".length).trim()).decodeToString()
    } catch (_: IllegalArgumentException) {
        ""
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun ByteArray.toHex() = toHexString()

private val CoroutineScope.job get() = coroutineContext[Job]
