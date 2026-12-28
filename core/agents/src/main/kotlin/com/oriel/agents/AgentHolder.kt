package com.oriel.agents

import com.oriel.vault.AgentGateway
import com.oriel.vault.AgentLogin
import com.oriel.vault.RelayLine
import com.oriel.vault.Sealer
import com.oriel.vault.VaultException
import java.io.File
import java.time.Clock
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Times of this phone. */
class Times(
    /** What the user sees. */
    val clock: Clock = Clock.systemDefaultZone(),
    /** Milliseconds that nobody can turn back, and that go on while the phone sleeps. */
    val elapsed: () -> Long
)

/**
 * Answers agents from this phone while no computer of the user is on: the connection, the questions,
 * the approvals and the record. What the user stops is over when the call returns.
 */
class AgentHolder(
    private val vault: AgentGateway,
    private val engine: HolderEngine,
    /** Is deleted when the account leaves this phone. */
    private val directory: File,
    private val sealer: Sealer,
    private val scope: CoroutineScope,
    private val times: Times,
    private val files: CoroutineDispatcher = Dispatchers.IO,
    spread: () -> Double = Math::random
) {
    data class State(
        val link: Link = Link.Off,
        val serving: Machine? = null,
        val machines: List<Machine> = emptyList(),
        /** What the user lets agents ask for. */
        val logins: List<AgentLogin> = emptyList(),
        val approvals: List<Active> = emptyList(),
        val asks: List<Ask> = emptyList(),
        /** The newest first. */
        val entries: List<Entry> = emptyList(),
        /** In how many milliseconds the phone has to be awake for [wake]. */
        val wakeIn: Long? = null
    )

    private class Books(
        val grants: GrantBook,
        val record: Record,
        val notebook: Notebook,
        private val shelf: Notebook
    ) {
        var machines = notebook.read()?.optJSONArray("machines").objects().readable {
            Machine(it.getString("id"), it.getString("name"), it.getLong("pairedAt"), it.getString("key"))
        }

        /** With their names, because agents may ask while the vault is locked. */
        var logins = shelf.read()?.optJSONArray("logins").objects().readable {
            AgentLogin(
                itemId = it.getString("item"),
                name = it.getString("name"),
                hosts = it.getJSONArray("hosts").texts(),
                hasUsername = it.getBoolean("hasUsername"),
                isProtected = it.getBoolean("isProtected")
            )
        }
            set(value) {
                field = value
                shelf.write(JSONObject().put("logins", JSONArray(value.map(::write))))
            }

        private fun write(it: AgentLogin) = JSONObject()
            .put("item", it.itemId)
            .put("name", it.name)
            .put("hosts", JSONArray(it.hosts))
            .put("hasUsername", it.hasUsername)
            .put("isProtected", it.isProtected)

        fun saveMachines() = notebook.write(
            JSONObject().put(
                "machines",
                JSONArray(
                    machines.map {
                        JSONObject().put("id", it.id).put("name", it.name).put("pairedAt", it.pairedAt)
                            .put("key", it.key)
                    }
                )
            )
        )
    }

    private class Question(val ask: Ask) {
        val answer = CompletableDeferred<Answer>()
    }

    private val lock = Any()
    private val link = HolderLink(vault, scope, lock, times.elapsed, spread, Owner())
    private val limits = Limits()
    private var books: Books? = null
    private var questions = emptyList<Question>()
    private var serving: Machine? = null

    /** When the vault was last opened. `null` if this app has not seen that yet. */
    private var openedAt: Long? = null
    private var wiping: Job? = null

    /** Goes up whenever everything ends, so that nothing from before can be finished afterwards. */
    private var ends = 0
    private val keeping = Mutex()
    private var saving: Job? = null
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    /** Whether this phone can answer agents at all. */
    val isReady get() = engine.isReady

    // The connection

    fun turnOn() = link.signal(Signal.TurnOn)

    /** The approvals stay for the next time. */
    fun turnOff() = synchronized(lock) {
        link.signal(Signal.TurnOff)
        cutOff()
        publish()
    }

    /** `id` is `null` for none. See [Signal.Network]. */
    fun onNetwork(id: String?, kind: String = id.orEmpty()) = link.signal(Signal.Network(id, kind))

    /** Something says that it is worth trying now. */
    fun nudge() = link.signal(Signal.Nudge)

    fun wake() {
        link.wake()
        publish()
    }

    // The vault

    /** The vault is open, so approvals from before work again, without a new question. */
    suspend fun onUnlocked() {
        synchronized(lock) {
            openedAt = times.elapsed()
            wiping?.cancel()
            wiping = scope.launch {
                delay(USABLE_MS)
                engine.forget()
            }
            books()
        }
        nudge()
        refresh()
    }

    /** The vault is open and may have changed. An approval ends with the login that it was for. */
    suspend fun refresh() {
        val isUsed = synchronized(lock) { books().logins.isNotEmpty() || books().grants.all.isNotEmpty() }
        val known = try {
            // It has to look into every login.
            if (isUsed) vault.agentLogins().associateBy { it.itemId } else emptyMap()
        } catch (_: VaultException) {
            return publish()
        }
        synchronized(lock) {
            val books = books()
            val next = books.logins.mapNotNull { known[it.itemId] }
            if (next != books.logins) books.logins = next
            val sites = next.associate { it.itemId to it.hosts }
            endWhere { !sites[it.itemId].orEmpty().containsAll(it.hosts) }
        }
        keep()
        publish()
    }

    /**
     * "Lock now". Unlike locking after a while, this ends what is going on. The approvals work again
     * after the vault was opened.
     */
    fun lockNow() = synchronized(lock) {
        openedAt = null
        wiping?.cancel()
        cutOff()
        publish()
    }

    /** The account is gone, and so are the files. */
    fun onSignedOut() = synchronized(lock) {
        link.signal(Signal.TurnOff)
        openedAt = null
        wiping?.cancel()
        cutOff()
        saving?.cancel()
        books = null
        publish()
    }

    /**
     * Ends the connection, everything that runs, and every approval, whoever has it. The files come
     * last, so that a slow phone does not delay anything else.
     */
    fun stopAgents() = synchronized(lock) {
        link.signal(Signal.TurnOff)
        cutOff()
        books().grants.stop(seconds())
        note(null, null, Act.Stopped)
        books().record.save()
        publish()
    }

    /** What the engine and the questions have. The next connection starts without any of it. */
    private fun cutOff() {
        ends += 1
        engine.forget()
        serving = null
        val open = questions
        questions = emptyList()
        open.forEach { it.answer.complete(STOPPED) }
        // Also those that are in the middle of a request.
        link.signal(Signal.Restart)
    }

    // What the user decides

    /** What exactly to prove and sign for this. `null` if nobody asks for it any more. */
    fun draw(approval: Approval): List<Grant>? = synchronized(lock) {
        if (questions.none { it.ask === approval.ask }) return null
        approval.grants(times.clock.instant(), times.clock.zone, books().grants.stoppedAt)
    }

    /**
     * After the user has proven who they are for these `grants` from [draw]. `false` if the question is
     * over by now, for example because the user has stopped agents, or if they cannot be signed.
     */
    suspend fun approve(approval: Approval, grants: List<Grant>): Boolean {
        val signed = grants.map { engine.sign(it) ?: return false }
        val question = synchronized(lock) {
            val question = questions.find { it.ask === approval.ask } ?: return false
            if (!store(approval, signed)) return false
            questions = questions - question
            question
        }
        // The values first, or the first request would come too early.
        keep()
        question.answer.complete(Answer.Granted(signed))
        publish()
        return true
    }

    /** All or none. */
    private fun store(approval: Approval, signed: List<SignedGrant>): Boolean {
        val book = books().grants
        val names = approval.ask.logins.associate { it.itemId to it.name }
        val added = signed.filter {
            book.add(it, names.getValue(it.grant.itemId), approval.lasts, seconds())
        }
        if (added.size < signed.size) {
            added.forEach { book.end(it.grant.id) }
            return false
        }
        for (it in added) {
            val login = Named(it.grant.itemId, names.getValue(it.grant.itemId))
            note(approval.ask.machine, login, Act.Approved(it.grant.access, approval.lasts))
        }
        return true
    }

    fun deny(ask: Ask) = synchronized(lock) {
        val question = questions.find { it.ask === ask } ?: return@synchronized
        questions = questions - question
        for (login in ask.logins) {
            limits.deny(ask.machine.id, ask.run, login.itemId, times.elapsed())
            note(ask.machine, Named(login.itemId, login.name), Act.Denied)
        }
        question.answer.complete(Answer.Refused(Refusal.Denied))
        publish()
    }

    /** Ends one approval. */
    suspend fun end(grantId: String) {
        synchronized(lock) {
            endWhere { it.id == grantId }
            publish()
        }
        keep()
    }

    private fun endWhere(which: (Grant) -> Boolean) {
        val book = books().grants
        for (it in book.all.filter { which(it.grant) }) {
            book.end(it.grant.id)
            note(machine(it.grant.machineId), Named(it.grant.itemId, it.loginName), Act.Ended)
        }
    }

    /** Agents may ask for it from now on. They get nothing without an approval. */
    fun share(login: AgentLogin) = synchronized(lock) {
        val books = books()
        books.logins = books.logins.filter { it.itemId != login.itemId } + login
        publish()
    }

    /** Agents do not hear of it any more, and what they could do with it ends. */
    suspend fun unshare(itemId: String) {
        synchronized(lock) {
            val books = books()
            books.logins = books.logins.filter { it.itemId != itemId }
            endWhere { it.itemId == itemId }
            close(Refusal.Denied) { ask -> ask.logins.any { it.itemId == itemId } }
            publish()
        }
        keep()
    }

    /** After the user has compared the words on both sides. */
    fun add(machine: Machine) = synchronized(lock) {
        val books = books()
        books.machines = books.machines.filter { it.id != machine.id } + machine
        books.saveMachines()
        publish()
    }

    /** Also ends what the machine is doing. */
    suspend fun remove(machineId: String) {
        synchronized(lock) {
            val books = books()
            books.machines = books.machines.filter { it.id != machineId }
            books.saveMachines()
            books.grants.endAllOf(machineId)
            close(Refusal.Stopped) { it.machine.id == machineId }
            if (serving?.id == machineId) link.signal(Signal.Restart)
            publish()
        }
        keep()
    }

    private fun close(why: Refusal, which: (Ask) -> Boolean) {
        val (open, others) = questions.partition { which(it.ask) }
        questions = others
        open.forEach { it.answer.complete(Answer.Refused(why)) }
    }

    /** Reads what is stored, for somebody who wants to show it. */
    suspend fun load() = withContext(files) {
        synchronized(lock) {
            books().grants.drop(seconds())
            publish()
        }
    }

    private inner class Owner : HolderLink.Owner {
        override fun connect(line: RelayLine) = Desk(line)

        override fun onLink() = publish()
    }

    /** What one connection may ask. Nothing counts any more after it has ended. */
    private inner class Desk(private val line: RelayLine) :
        HolderDesk,
        HolderSession {
        private val session = engine.open(this)
        private var machine: Machine? = null
        private var isOver = false

        override fun onFrame(frame: ByteArray) {
            // Nobody should wait for an answer that will not come.
            if (engine.isReady) session.onFrame(frame) else line.close()
        }

        override fun close() {
            isOver = true
            serving = null
            session.close()
        }

        override val keys get() = synchronized(lock) { books().machines.map { DECODER.decode(it.key) } }

        override val backlog get() = line.backlog

        override fun send(frame: ByteArray) = !isOver && line.send(frame)

        override fun hangUp() = line.close()

        override fun welcome(machineId: String): Boolean = synchronized(lock) {
            if (isOver) return false
            machine = machine(machineId)
            serving = machine
            if (machine == null) note(null, null, Act.CutOff)
            publish()
            machine != null
        }

        override fun goodbye(): Unit = synchronized(lock) {
            if (isOver) return
            machine = null
            serving = null
            publish()
        }

        override fun work(isGoingOn: Boolean): Unit = synchronized(lock) {
            val next = machine.takeIf { isGoingOn }
            if (isOver || serving == next) return
            serving = next
            publish()
        }

        override fun logins() = synchronized(lock) { books().logins.takeIf { isUsable() } }

        override fun granted() = synchronized(lock) {
            val from = machine
            if (from == null || isOver || !isUsable()) null else books().grants.of(from.id, seconds())
        }

        override suspend fun ask(run: String?, logins: List<AskedLogin>, reason: String) =
            ask(synchronized(lock) { machine.takeUnless { isOver } }, run, logins, reason)

        override fun use(itemId: String, access: Access): SignedGrant? = synchronized(lock) {
            val from = machine.takeUnless { isOver || !isUsable() } ?: return null
            books().grants.use(from.id, itemId, access, seconds()).also { publish() }
        }

        override fun note(itemId: String?, act: Act): Unit = synchronized(lock) {
            // The account may be gone since, and its files with it.
            val books = books ?: return
            val name = books.logins.find { it.itemId == itemId }?.name
                ?: books.grants.all.find { it.grant.itemId == itemId }?.loginName
            note(machine, name?.let { Named(itemId.orEmpty(), it) }, act)
            publish()
        }
    }

    private suspend fun ask(
        machine: Machine?,
        run: String?,
        logins: List<AskedLogin>,
        reason: String
    ): Answer {
        if (machine == null) return STOPPED
        val question = synchronized(lock) {
            val book = books().grants
            val now = times.elapsed()
            val open = logins.filterNot { book.has(machine.id, it.itemId, it.wants, seconds()) }
            if (open.isEmpty()) return granted(machine, logins)
            if (open.any { limits.isDenied(machine.id, run, it.itemId, now) }) {
                return Answer.Refused(Refusal.Denied)
            }
            // An agent that asks again gets the answer to its first question.
            val same = questions.find { it.ask.machine.id == machine.id && it.ask.logins == open }
            same ?: Question(Ask(UUID.randomUUID().toString(), machine, run, open, reason)).also {
                if (!limits.mayAsk(machine.id, now)) return Answer.Refused(Refusal.TooOften)
                questions = questions + it
                publish()
            }
        }
        val answer = withTimeoutOrNull(ASK_MS) { question.answer.await() }
            ?: Answer.Refused(Refusal.Unanswered).also { forget(question) }
        return if (answer is Answer.Granted) synchronized(lock) { granted(machine, logins) } else answer
    }

    private fun forget(question: Question) = synchronized(lock) {
        questions = questions - question
        question.answer.complete(Answer.Refused(Refusal.Unanswered))
        publish()
    }

    private fun granted(machine: Machine, logins: List<AskedLogin>) = Answer.Granted(
        books().grants.of(machine.id, seconds()).filter { signed ->
            logins.any { it.itemId == signed.grant.itemId }
        }
    )

    // Helpers

    /** Gives the engine the values for what is approved now, and for nothing else. */
    private suspend fun keep() = keeping.withLock {
        val (before, grants) = synchronized(lock) {
            if (openedAt == null) return@withLock
            ends to books().grants.all.map { it.signed }
        }
        engine.keep(grants)
        synchronized(lock) { if (ends != before) engine.forget() }
    }

    /** Whether approvals work, which needs that the user has opened the vault within a day. */
    private fun isUsable() = openedAt?.let { times.elapsed() - it < USABLE_MS } == true

    private fun seconds() = times.clock.instant().epochSecond

    private fun books() = books ?: Books(
        GrantBook(notebook("grants"), seconds()),
        Record(notebook("record")),
        notebook("machines"),
        notebook("logins")
    ).also { books = it }

    private fun notebook(name: String) = Notebook({ File(directory, "agents/$name") }, sealer)

    private fun machine(id: String) = books().machines.find { it.id == id }

    private fun note(machine: Machine?, login: Named?, act: Act) {
        val books = books()
        val from = machine?.let { Named(it.id, it.name) }
        books.record.add(Entry(times.clock.millis(), from, login, act))
        if (saving?.isActive == true) return
        // Agents can make many requests in a second.
        saving = scope.launch {
            delay(SAVE_MS)
            withContext(files) { synchronized(lock) { books.record.save() } }
        }
    }

    private fun publish(): Unit = synchronized(lock) {
        mutable.value = State(
            link = link.link,
            serving = serving,
            machines = books?.machines.orEmpty(),
            logins = books?.logins.orEmpty(),
            approvals = books?.grants?.all.orEmpty(),
            asks = questions.map { it.ask },
            entries = books?.record?.entries.orEmpty(),
            wakeIn = link.wakeIn
        )
    }

    private companion object {
        /** Approvals work for this long after the vault was opened, whatever they say themselves. */
        const val USABLE_MS = 24 * 3600_000L

        /** After this, the agent has to ask again. */
        const val ASK_MS = 10 * 60_000L
        const val SAVE_MS = 2000L
        val STOPPED = Answer.Refused(Refusal.Stopped)
        val DECODER: Base64.Decoder = Base64.getDecoder()
    }
}
