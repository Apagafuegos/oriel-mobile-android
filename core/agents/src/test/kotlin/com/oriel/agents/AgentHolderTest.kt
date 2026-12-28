package com.oriel.agents

import com.oriel.vault.RelayEnd
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What agents get, and that they get nothing any more when the user has stopped them. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentHolderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val relay = FakeRelay()
    private val engine = FakeEngine()
    private val state get() = holder.state.value
    private lateinit var holder: AgentHolder

    private fun TestScope.start() {
        val files = StandardTestDispatcher(testScheduler)
        holder = AgentHolder(relay, engine, folder.root, Xor, backgroundScope, times(), files) { 1.0 }
    }

    /** On, with the vault open and one paired machine that is there. */
    private suspend fun TestScope.serve() {
        start()
        holder.add(SERVER)
        relay.logins.forEach(holder::share)
        // Nothing counts that is from the second in which this phone has started.
        advanceTimeBy(2000)
        holder.onNetwork("wifi")
        holder.turnOn()
        runCurrent()
        holder.onUnlocked()
        assertTrue(engine.desk.welcome(SERVER.id))
    }

    private fun TestScope.asks(vararg logins: AskedLogin, run: String? = "run-1"): Deferred<Answer> {
        val answer = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            engine.desk.ask(run, logins.toList(), "because")
        }
        runCurrent()
        return answer
    }

    private suspend fun Deferred<Answer>.grants() = (await() as Answer.Granted).grants

    private suspend fun assertRefused(why: Refusal, answer: Deferred<Answer>) =
        assertEquals(Answer.Refused(why), answer.await())

    private suspend fun allow(lasts: Lasts = Lasts.Today): Boolean {
        val approval = Approval(state.asks.single(), lasts)
        return holder.approve(approval, checkNotNull(holder.draw(approval)))
    }

    @Test
    fun oneQuestionIsEnoughForAllRequestsOfADay() = runTest {
        serve()
        val answer = asks(GITHUB)
        assertFalse(answer.isCompleted)
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        assertTrue(allow())
        runCurrent()
        assertEquals(listOf(GITHUB.itemId), answer.grants().map { it.grant.itemId })
        assertEquals(setOf(GITHUB.itemId), engine.values)
        repeat(200) { assertNotNull(engine.desk.use(GITHUB.itemId, Access.Read)) }
        assertTrue(asks(GITHUB).isCompleted)
        assertTrue(state.asks.isEmpty())
        // Reading was allowed, and nothing else.
        assertNull(engine.desk.use(GITHUB.itemId, Access.Change))
        assertNull(engine.desk.use(BANK.itemId, Access.Read))
        assertFalse(asks(GITHUB.copy(wants = Access.Change)).isCompleted)
        // At midnight it is over.
        advanceTimeBy(12 * HOUR)
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
    }

    @Test
    fun onceIsOnceAlsoAfterTheAppWasEnded() = runTest {
        serve()
        asks(GITHUB)
        assertTrue(allow(Lasts.Once))
        val signed = checkNotNull(engine.desk.use(GITHUB.itemId, Access.Read))
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        serve()
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        val book = GrantBook(Notebook({ File(folder.root, "agents/grants") }, Xor), NOON.epochSecond)
        assertFalse(book.add(signed, "GitHub", Lasts.Once, NOON.epochSecond))
    }

    @Test
    fun stoppingEndsEverythingAtOnce() = runTest {
        serve()
        asks(GITHUB)
        allow()
        runCurrent()
        val pending = asks(BANK)
        val desk = engine.desk
        val connection = relay.last
        holder.stopAgents()
        // Nothing here has waited for anything.
        assertEquals(emptySet<String>(), engine.values)
        assertEquals(Link.Off, state.link)
        assertNull(state.serving)
        assertTrue(state.approvals.isEmpty() && state.asks.isEmpty())
        assertNull(desk.use(GITHUB.itemId, Access.Read))
        assertFalse(desk.send("late".toByteArray()))
        assertFalse(desk.welcome(SERVER.id))
        runCurrent()
        assertFalse(connection.isOpen)
        assertRefused(Refusal.Stopped, pending)
        assertEquals(Act.Stopped, state.entries.first().act)
        advanceTimeBy(24 * HOUR)
        assertEquals(1, relay.tries)
    }

    @Test
    fun anApprovalFromBeforeAStopNeverCountsAgain() = runTest {
        serve()
        asks(GITHUB)
        allow(Lasts.Always)
        val old = state.approvals.single().signed
        holder.stopAgents()
        val now = NOON.epochSecond + 10
        fun book() = GrantBook(Notebook({ File(folder.root, "agents/grants") }, Xor), now)
        assertFalse(book().add(old, "GitHub", Lasts.Always, now + 5))
        // Also if the file with the last stop is gone.
        folder.root.deleteRecursively()
        assertFalse(book().add(old, "GitHub", Lasts.Always, now + 5))
        val fresh = SignedGrant(old.grant.copy(id = "new", issuedAt = now + 5), old.signature)
        assertTrue(book().add(fresh, "GitHub", Lasts.Always, now + 5))
        assertFalse(book().add(fresh, "GitHub", Lasts.Always, now + 5))
    }

    @Test
    fun stoppingInTheMiddleOfAnApprovalWins() = runTest {
        serve()
        // While the phone asks for a fingerprint.
        val answer = asks(GITHUB)
        val approval = Approval(state.asks.single())
        val grants = checkNotNull(holder.draw(approval))
        holder.stopAgents()
        assertNull(holder.draw(approval))
        assertFalse(holder.approve(approval, grants))
        assertTrue(state.approvals.isEmpty())
        runCurrent()
        assertRefused(Refusal.Stopped, answer)

        // While the core signs it.
        serve()
        asks(GITHUB)
        engine.whileSigning = { holder.stopAgents() }
        assertFalse(allow())
        assertTrue(state.approvals.isEmpty())
        assertEquals(emptySet<String>(), engine.values)
        engine.whileSigning = {}

        // While the values come out of the vault.
        advanceTimeBy(1000)
        serve()
        asks(GITHUB)
        engine.whileKeeping = { holder.stopAgents() }
        allow()
        assertEquals(emptySet<String>(), engine.values)
        assertTrue(state.approvals.isEmpty())
    }

    @Test
    fun agentsCanAskAgainAfterAStop() = runTest {
        serve()
        asks(GITHUB)
        allow()
        holder.stopAgents()
        holder.turnOn()
        runCurrent()
        assertTrue(engine.desk.welcome(SERVER.id))
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        asks(GITHUB)
        assertTrue(allow())
        advanceTimeBy(1000)
        assertNotNull(engine.desk.use(GITHUB.itemId, Access.Read))
    }

    @Test
    fun lockingWithTheButtonNeedsAnOpenVaultAgain() = runTest {
        serve()
        asks(GITHUB)
        allow()
        val before = relay.last
        holder.lockNow()
        assertEquals(emptySet<String>(), engine.values)
        runCurrent()
        assertFalse(before.isOpen)
        // The phone still answers, but only that it is locked.
        assertTrue(relay.last.isOpen)
        assertTrue(engine.desk.welcome(SERVER.id))
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        holder.onUnlocked()
        assertEquals(setOf(GITHUB.itemId), engine.values)
        assertNotNull(engine.desk.use(GITHUB.itemId, Access.Read))
    }

    @Test
    fun approvalsRestAfterADayWithoutTheUser() = runTest {
        serve()
        asks(GITHUB)
        allow(Lasts.Always)
        advanceTimeBy(24 * HOUR - 1)
        assertNotNull(engine.desk.use(GITHUB.itemId, Access.Read))
        advanceTimeBy(2)
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        assertEquals(emptySet<String>(), engine.values)
        holder.onUnlocked()
        assertNotNull(engine.desk.use(GITHUB.itemId, Access.Read))
    }

    @Test
    fun aMachineAsksThreeTimesInTenMinutes() = runTest {
        serve()
        val shown = (1..20).count { at ->
            val answer = asks(GITHUB.copy(itemId = "item-$at"), run = "run-$at")
            val isShown = state.asks.isNotEmpty()
            state.asks.forEach(holder::deny)
            runCurrent()
            assertRefused(if (isShown) Refusal.Denied else Refusal.TooOften, answer)
            isShown
        }
        assertEquals(3, shown)
        advanceTimeBy(10 * MINUTE)
        asks(GITHUB)
        assertEquals(1, state.asks.size)
    }

    @Test
    fun noMeansNoForTheRun() = runTest {
        serve()
        asks(GITHUB)
        holder.deny(state.asks.single())
        assertEquals(Act.Denied, state.entries.first().act)
        advanceTimeBy(HOUR)
        assertRefused(Refusal.Denied, asks(GITHUB))
        assertTrue(state.asks.isEmpty())
        asks(GITHUB, run = "run-2")
        assertEquals(1, state.asks.size)
    }

    @Test
    fun theSameQuestionIsThereOnce() = runTest {
        serve()
        val answers = List(5) { asks(GITHUB) }
        assertEquals(1, state.asks.size)
        allow()
        runCurrent()
        answers.forEach { assertEquals(1, it.grants().size) }
        // A question that nobody answers goes away.
        val left = asks(BANK)
        advanceTimeBy(10 * MINUTE + 1)
        assertRefused(Refusal.Unanswered, left)
        assertTrue(state.asks.isEmpty())
    }

    @Test
    fun aMachineIsWhoTheUserHasPaired() = runTest {
        serve()
        engine.desk.goodbye()
        assertFalse(engine.desk.welcome("machine-2"))
        assertNull(state.serving)
        assertEquals(Act.CutOff, state.entries.first().act)
        assertRefused(Refusal.Stopped, asks(GITHUB))
        // Another paired machine has nothing of the first one.
        engine.desk.welcome(SERVER.id)
        asks(GITHUB)
        allow()
        holder.add(Machine("machine-2", "other", 0, "b3RoZXI="))
        assertTrue(engine.desk.welcome("machine-2"))
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
    }

    @Test
    fun removingAMachineEndsWhatItDoes() = runTest {
        serve()
        asks(GITHUB)
        allow()
        val desk = engine.desk
        holder.remove(SERVER.id)
        assertNull(desk.use(GITHUB.itemId, Access.Read))
        assertTrue(state.approvals.isEmpty() && state.machines.isEmpty())
        assertEquals(emptySet<String>(), engine.values)
        runCurrent()
        assertFalse(engine.desk.welcome(SERVER.id))
    }

    @Test
    fun oneApprovalCanEndAlone() = runTest {
        serve()
        asks(GITHUB, BANK)
        allow()
        val github = state.approvals.first { it.grant.itemId == GITHUB.itemId }
        holder.end(github.grant.id)
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        assertNotNull(engine.desk.use(BANK.itemId, Access.Change))
        assertEquals(setOf(BANK.itemId), engine.values)
    }

    @Test
    fun agentsOnlyHearOfWhatTheUserShares() = runTest {
        serve()
        assertEquals(listOf(GITHUB.itemId, BANK.itemId), engine.desk.logins()?.map { it.itemId })
        assertEquals(1, engine.desk.keys.size)
        asks(GITHUB)
        allow(Lasts.Always)
        assertEquals(listOf(GITHUB.itemId), engine.desk.granted()?.map { it.grant.itemId })
        val pending = asks(BANK)
        holder.unshare(BANK.itemId)
        assertRefused(Refusal.Denied, pending)
        holder.unshare(GITHUB.itemId)
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        assertEquals(emptyList<Any>(), engine.desk.logins())
        assertTrue(engine.values.isEmpty() && state.approvals.isEmpty())
        // Another start knows it too.
        serve()
        holder.unshare(BANK.itemId)
        start()
        holder.load()
        assertEquals(listOf(GITHUB.itemId), state.logins.map { it.itemId })
        // Nothing is known before the vault was open.
        holder.onNetwork("wifi")
        holder.turnOn()
        runCurrent()
        assertNull(engine.desk.logins())
        assertTrue(engine.desk.welcome(SERVER.id))
        assertNull(engine.desk.granted())
    }

    @Test
    fun anApprovalEndsWhenItsLoginChangesItsWebsite() = runTest {
        serve()
        asks(GITHUB, BANK)
        allow()
        val (github, bank) = relay.logins
        relay.logins = listOf(github.copy(name = "Work", hosts = github.hosts + "gist.github.com"), bank)
        holder.refresh()
        assertEquals("Work", state.logins.first().name)
        assertNotNull(engine.desk.use(GITHUB.itemId, Access.Read))
        relay.logins = listOf(github.copy(hosts = listOf("github.example")), bank)
        holder.refresh()
        assertNull(engine.desk.use(GITHUB.itemId, Access.Read))
        assertEquals(setOf(BANK.itemId), engine.values)
        relay.logins = emptyList()
        holder.refresh()
        assertNull(engine.desk.use(BANK.itemId, Access.Change))
        assertTrue(state.logins.isEmpty() && engine.values.isEmpty())
    }

    @Test
    fun withoutASignatureNothingIsAllowed() = runTest {
        serve()
        asks(GITHUB)
        engine.signs = false
        assertFalse(allow())
        assertTrue(state.approvals.isEmpty())
        // The question is still there for another try.
        engine.signs = true
        assertTrue(allow())
    }

    @Test
    fun aPhoneThatCannotAnswerDoesNotLetAnyoneWait() = runTest {
        engine.isReady = false
        serve()
        val connection = relay.last
        connection.receive("hello")
        assertFalse(connection.isOpen)
        assertTrue(connection.sent.isEmpty())
    }

    @Test
    fun answersWhileNoComputerIsThereAndRestsAfterwards() = runTest {
        serve()
        engine.desk.goodbye()
        assertEquals(Notice.Ready, Notice.of(state.link, state.serving))
        relay.last.receive("hello")
        assertEquals(listOf("answer to hello"), relay.last.sent)
        engine.desk.welcome(SERVER.id)
        assertEquals(Notice.Serving("build-server"), Notice.of(state.link, state.serving))
        // The relay ends the connection after the agent, and the phone is back at once for the next.
        advanceTimeBy(MINUTE)
        relay.last.end(RelayEnd.Closed)
        runCurrent()
        assertNull(state.serving)
        assertTrue(state.link is Link.Online)
        assertEquals(2, relay.all.size)
    }

    @Test
    fun whatIsStoredNamesNothingReadable() = runTest {
        serve()
        asks(GITHUB)
        allow()
        engine.desk.note(
            GITHUB.itemId,
            Act.Request.of("get", "API.github.com", "/repos?token=abc#x", 200, 1)
        )
        advanceTimeBy(MINUTE)
        // Another start finds everything.
        start()
        holder.load()
        assertEquals(listOf(SERVER), state.machines)
        assertEquals(GITHUB.name, state.approvals.single().loginName)
        assertEquals(Act.Request("GET", "api.github.com", "/repos", 200, 1), state.entries.first().act)
        for (file in folder.root.walk().filter { it.isFile }) {
            val text = file.readBytes().decodeToString()
            assertFalse(file.name, "GitHub" in text || "build-server" in text || "/repos" in text)
        }
        // And nothing of it after signing out.
        holder.onSignedOut()
        assertEquals(AgentHolder.State(), state.copy(wakeIn = null))
        assertEquals(emptySet<String>(), engine.values)
    }

    @Test
    fun aNotificationNeverNamesALoginOrRepeatsAnAgent() {
        val ask = ask(GITHUB, BANK, reason = "Token ghp_abc for GitHub")
        val notices = listOf(
            Notice.of(ask),
            Notice.of(Link.Online(0, 0), ask.machine),
            Notice.of(Link.Online(0, 0), null),
            Notice.of(Link.NoNetwork, ask.machine)
        )
        val logins = ask.logins.flatMap { listOf(it.name, it.itemId) + it.hosts }
        for (notice in notices) {
            for (secret in logins + ask.quote + "ghp_abc") {
                assertFalse("$notice has $secret", secret in notice.toString())
            }
        }
        assertEquals(Notice.Asking("ask-1", "build-server"), notices.first())
        // Not even what holds the texts has a place for one.
        val fields = listOf(Notice.Asking::class.java, Notice.Serving::class.java)
            .flatMap { type -> type.declaredFields.filterNot { it.isSynthetic }.map { it.name } }
        assertEquals(setOf("askId", "machine"), fields.toSet())
    }

    @Test
    fun harmlessRequestsDoNotPushOutWhatMatters() {
        val record = Record(Notebook({ File(folder.root, "record") }, Xor))
        val login = Named(GITHUB.itemId, GITHUB.name)
        record.add(Entry(0, Named(SERVER.id, SERVER.name), login, Act.Approved(Access.Read, Lasts.Today)))
        record.add(Entry(1, null, login, Act.Request.of("DELETE", "api.github.com", "/x", 204, 0)))
        repeat(2000) { record.add(Entry(2, null, login, Act.Request.of("GET", "a.example", "/", 200, 0))) }
        assertEquals(500, record.entries.size)
        assertTrue(record.entries.any { it.act is Act.Approved })
        assertTrue(record.entries.any { (it.act as? Act.Request)?.method == "DELETE" })
    }

    @Test
    fun theLastMomentOfAnApprovalIsBeforeItsEnd() {
        val grant = Approval(ask(GITHUB)).grants(NOON, ZoneOffset.UTC).single()
        val active = Active(SignedGrant(grant, ByteArray(0)), "GitHub", Lasts.Today)
        assertFalse(active.isOver(grant.expiresAt - 1))
        assertTrue(active.isOver(grant.expiresAt))
    }
}
