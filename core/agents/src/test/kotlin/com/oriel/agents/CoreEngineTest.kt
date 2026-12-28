package com.oriel.agents

import com.oriel.core.AgentAccessLevel
import com.oriel.core.AgentGrantInfo
import com.oriel.core.AgentHttpHeader
import com.oriel.core.AgentIncomingMessage as Incoming
import com.oriel.core.AgentOutgoingMessage as Outgoing
import com.oriel.core.AgentRefusal
import com.oriel.core.AgentRequestHead
import com.oriel.core.AgentWant
import com.oriel.core.agentProtocolVersion
import com.oriel.vault.AgentLogin
import com.oriel.vault.AgentTransport
import com.oriel.vault.Draft
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import com.oriel.vault.OrielVault
import com.oriel.vault.Site
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The real core with the account of a real server, whose address is in `ORIEL_SERVER`. */
class CoreEngineTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = System.getenv("ORIEL_SERVER").orEmpty()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vault by lazy { OrielVault(folder.newFolder(), Xor, "Test phone") }

    /** What has left the phone. */
    private val sent = CopyOnWriteArrayList<Request>()

    /** How the website answers. */
    @Volatile
    private var website: (Request) -> String = { "ok" }
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request().also(sent::add)
        val body = website(request)
        if (chain.call().isCanceled()) throw IOException("Canceled")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("text/plain".toMediaType())).build()
    }.build()
    private val engine by lazy {
        val keys = PhoneKeys(File(folder.root, "identity"), Xor)
        CoreEngine(vault, keys, scope, newTransport = { AgentTransport(client) })
    }
    private lateinit var logins: List<AgentLogin>
    private val token get() = logins.first { it.name == "Token" }
    private val shop get() = logins.first { it.name == "Shop" }

    @Before
    fun fillTheVault() = runBlocking {
        assumeTrue("ORIEL_SERVER is not set", server.isNotEmpty())
        vault.register(
            server,
            "test-${UUID.randomUUID()}@example.com",
            "crumpled-otter-violin-77".toByteArray()
        )
        // The core looks up where they are, but nothing is ever sent there.
        save("Token", null, "https://example.com/login")
        save("Shop", "jane", "https://example.org")
        save("App", "jane", "androidapp://com.example.app")
        logins = vault.agentLogins()
    }

    @After
    fun stop() = scope.cancel()

    private suspend fun save(name: String, user: String?, address: String) {
        val draft = Draft.new(ItemKind.LOGIN)
        draft.name = name
        user?.let { draft[Input.Username] = it }
        draft[Input.Password] = secretOf(name)
        draft.sites = listOf(Site(address))
        vault.save(draft, isConfirmed = false)
    }

    private fun secretOf(name: String) = "$name-tidal-otter-4711"

    private fun grant(
        login: AgentLogin,
        machine: String = "machine-1",
        access: Access = Access.Change,
        once: Boolean = false
    ) = Grant(
        id = UUID.randomUUID().toString(),
        machineId = machine,
        itemId = login.itemId,
        hosts = login.hosts,
        uses = listOf(Use.Http),
        issuedAt = System.currentTimeMillis() / 1000,
        expiresAt = System.currentTimeMillis() / 1000 + 600,
        mostUses = if (once) 1 else null,
        access = access,
        place = placeOf(login)
    )

    private suspend fun approve(vararg grants: Grant) =
        grants.map { checkNotNull(engine.sign(it)) }.also { engine.keep(it) }

    /** One machine, whose user has already decided. */
    private inner class Agent(val machine: String = "machine-1", vararg signed: SignedGrant) : HolderDesk {
        val heard = Channel<Outgoing>(Channel.UNLIMITED)
        val notes = CopyOnWriteArrayList<Pair<String?, Act>>()

        @Volatile
        var signed = signed.toList()

        @Volatile
        var isLocked = false
        var isBusy = false
        var answer: suspend (List<AskedLogin>) -> Answer = { Answer.Refused(Refusal.Denied) }
        val talk = Conversation(machine, this, engine, scope) { heard.trySend(it).isSuccess }
        override val keys = emptyList<ByteArray>()
        override val backlog = 0L

        init {
            assertTrue(talk.hear(Incoming.Hello(agentProtocolVersion())))
            assertEquals(Outgoing.Hello(agentProtocolVersion()), heard.tryReceive().getOrNull())
        }

        override fun send(frame: ByteArray) = true

        override fun hangUp() = Unit

        override fun welcome(machineId: String) = true

        override fun goodbye() = Unit

        override fun work(isGoingOn: Boolean) {
            isBusy = isGoingOn
        }

        override fun logins() = logins.takeUnless { isLocked }

        override fun granted() = signed.takeUnless { isLocked }

        override suspend fun ask(run: String?, logins: List<AskedLogin>, reason: String) = answer(logins)

        override fun use(itemId: String, access: Access) = signed.find { it.grant.itemId == itemId }

        override fun note(itemId: String?, act: Act) {
            notes += itemId to act
        }

        suspend fun next() = withTimeout(10_000) { heard.receive() }

        suspend fun begin(): List<AgentGrantInfo> {
            say(Incoming.Begin(1u, RUN, "oriel run"))
            return (next() as Outgoing.Answered).granted
        }

        fun say(message: Incoming) = assertTrue(talk.hear(message))

        suspend fun get(
            placeholder: String,
            host: String = "example.com",
            method: String = "GET",
            run: ByteArray = RUN,
            stream: UInt = 7u,
            value: String = "Bearer $placeholder"
        ): Pair<Outgoing, String> {
            val headers = listOf(AgentHttpHeader("Authorization", value))
            say(
                Incoming.Request(
                    stream,
                    run,
                    AgentRequestHead(method, host, 443u, "/repos?a=1", headers, false)
                )
            )
            val head = next()
            if (head !is Outgoing.Response) return head to ""
            var body = ByteArray(0)
            while (true) {
                val part = next() as Outgoing.Data
                body += part.bytes
                if (part.last) return head to body.decodeToString()
            }
        }
    }

    private fun assertRefused(why: AgentRefusal, answer: Outgoing) =
        assertEquals(why, (answer as Outgoing.Reset).why)

    @Test
    fun theSecretOnlyGoesToItsWebsite() = runBlocking {
        val agent = Agent(signed = approve(grant(token), grant(shop)).toTypedArray())
        val (first, second) = agent.begin()
        assertFalse(first.placeholder, secretOf("Token") in first.placeholder)
        // The website repeats it, as some do in an error.
        website = { "you are ${it.header("Authorization")}" }
        val (_, body) = agent.get(first.placeholder)
        assertEquals("Bearer ${secretOf("Token")}", sent.single().header("Authorization"))
        assertEquals("https://example.com/repos?a=1", sent.single().url.toString())
        assertFalse(body, secretOf("Token") in body)
        val (item, act) = agent.notes.single()
        assertEquals(token.itemId, item)
        assertEquals(1, (act as Act.Request).removed)
        assertEquals("/repos", act.path)

        // A login with a name goes out as both.
        val basic = Base64.getEncoder().encodeToString("jane:${second.placeholder}".toByteArray())
        agent.get(second.placeholder, "example.org", value = "Basic $basic")
        val pair = Base64.getEncoder().encodeToString("jane:${secretOf("Shop")}".toByteArray())
        assertEquals("Basic $pair", sent.last().header("Authorization"))

        // Neither to another website, nor in another run, nor without its placeholder.
        assertTrue(agent.get(first.placeholder, "example.org").first is Outgoing.Reset)
        assertRefused(AgentRefusal.InvalidPlaceholder, agent.get(first.placeholder, run = OTHER_RUN).first)
        assertRefused(AgentRefusal.InvalidPlaceholder, agent.get("pk_live_nonsense").first)
        assertEquals(2, sent.size)
        assertTrue(agent.isBusy)
        agent.say(Incoming.End(8u, RUN))
        assertFalse(agent.isBusy)
        assertRefused(AgentRefusal.InvalidPlaceholder, agent.get(first.placeholder).first)
        assertEquals(2, sent.size)
    }

    @Test
    fun machinesDoNotShareWhatTheyMayDo() = runBlocking {
        val (reads, changes) = approve(
            grant(token, "machine-1", Access.Read),
            grant(token, "machine-2", Access.Change)
        )
        val first = Agent("machine-1", reads)
        val second = Agent("machine-2", changes)
        val mine = first.begin().single()
        val theirs = second.begin().single()
        assertEquals(AgentAccessLevel.READ, mine.access)
        assertEquals(AgentAccessLevel.READ_WRITE, theirs.access)
        assertRefused(
            AgentRefusal.AccessLevelInsufficient(AgentAccessLevel.READ_WRITE),
            first.get(mine.placeholder, method = "DELETE").first
        )
        assertTrue(sent.isEmpty())
        assertTrue(second.get(theirs.placeholder, method = "DELETE").first is Outgoing.Response)
        assertRefused(AgentRefusal.InvalidPlaceholder, first.get(theirs.placeholder).first)
        // The end of one leaves the other.
        engine.keep(listOf(changes))
        assertTrue(first.get(mine.placeholder).first is Outgoing.Reset)
        assertTrue(second.get(theirs.placeholder).first is Outgoing.Response)
        assertEquals(2, sent.size)
    }

    @Test
    fun stoppingEndsARequestThatIsOnItsWay() = runBlocking {
        val agent = Agent(signed = approve(grant(token)).toTypedArray())
        val placeholder = agent.begin().single().placeholder
        val isThere = CountDownLatch(1)
        val mayGoOn = CountDownLatch(1)
        website = {
            isThere.countDown()
            mayGoOn.await(10, TimeUnit.SECONDS)
            "late"
        }
        val waiting = CompletableDeferred<Outgoing>()
        val asking = Thread { runBlocking { waiting.complete(agent.get(placeholder).first) } }
        asking.start()
        assertTrue(isThere.await(10, TimeUnit.SECONDS))
        // Does not wait for the website.
        val start = System.nanoTime()
        engine.forget()
        assertTrue(System.nanoTime() - start < 2_000_000_000)
        mayGoOn.countDown()
        assertTrue(withTimeout(10_000) { waiting.await() } is Outgoing.Reset)
        assertRefused(AgentRefusal.InvalidPlaceholder, agent.get(placeholder).first)
        assertNull(engine.kept(agent.signed.single().grant.id))
        assertEquals(1, sent.size)
    }

    @Test
    fun anApprovalForOneRequestIsUsedUpWhileThatRuns() = runBlocking {
        val agent = Agent(signed = approve(grant(token, once = true)).toTypedArray())
        val placeholder = agent.begin().single().placeholder
        website = {
            // As the holder does it as soon as it has counted the use.
            runBlocking { engine.keep(emptyList()) }
            "done"
        }
        assertEquals("done", agent.get(placeholder).second)
        assertTrue(agent.get(placeholder).first is Outgoing.Reset)
        assertEquals(1, sent.size)
    }

    @Test
    fun asksTheUserForWhatIsShared() = runBlocking {
        val agent = Agent()
        agent.say(Incoming.Find(1u, "tok"))
        val found = (agent.next() as Outgoing.Found).logins.single()
        assertEquals("Token", found.name)
        assertNull(found.username)
        assertFalse(token.itemId in found.handle)
        val wants = listOf(AgentWant(found.handle, AgentAccessLevel.READ, null))
        agent.say(Incoming.Ask(2u, RUN, wants, "to look"))
        assertRefused(AgentRefusal.DeniedByUser, agent.next())
        agent.answer = { asked ->
            assertEquals(listOf(token.itemId), asked.map { it.itemId })
            Answer.Granted(approve(grant(token, access = asked.single().wants)).also { agent.signed = it })
        }
        agent.say(Incoming.Ask(3u, RUN, wants, "to look"))
        val granted = (agent.next() as Outgoing.Answered).granted.single()
        assertEquals(found.handle, granted.handle)
        assertTrue(agent.get(granted.placeholder).first is Outgoing.Response)
        // What is not shared is as unknown as what does not exist.
        val unknown = listOf(AgentWant("pk_ref:00000000000000000000000000", AgentAccessLevel.READ, null))
        agent.say(Incoming.Ask(4u, RUN, unknown, ""))
        assertRefused(AgentRefusal.Unapproved, agent.next())
        agent.isLocked = true
        agent.say(Incoming.Find(5u, ""))
        assertRefused(AgentRefusal.HolderLocked, agent.next())
        agent.say(Incoming.Begin(6u, RUN, ""))
        assertRefused(AgentRefusal.HolderLocked, agent.next())
    }

    @Test
    fun approvalsGoOnWhileTheVaultIsLocked() = runBlocking {
        val signed = approve(grant(token))
        val agent = Agent(signed = signed.toTypedArray())
        val placeholder = agent.begin().single().placeholder
        vault.lock()
        engine.keep(signed)
        assertTrue(agent.get(placeholder).first is Outgoing.Response)
        // Nothing new without the vault.
        assertNull(engine.sign(grant(shop)))
        assertEquals(listOf("Shop", "Token"), logins.map { it.name }.sorted())
    }

    private companion object {
        val RUN = ByteArray(16) { 1 }
        val OTHER_RUN = ByteArray(16) { 2 }
    }
}
