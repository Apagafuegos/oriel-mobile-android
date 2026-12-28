package com.oriel.agents

import com.oriel.vault.Problem
import com.oriel.vault.RelayEnd
import com.oriel.vault.RelayLine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The connection comes back by itself, does not hurry a server that is away, and ends when told to. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkTest {
    private var now = 0L

    private fun rules(spread: Double = 1.0) = LinkRules({ now }) { spread }.apply {
        on(Signal.Network("wifi"))
        on(Signal.TurnOn)
    }

    @Test
    fun isOffUntilTheUserWantsIt() {
        val rules = LinkRules({ now }) { 1.0 }
        for (signal in listOf(Signal.Network("wifi"), Signal.Nudge, Signal.Due, Signal.Restart)) {
            assertEquals(Link.Off, rules.on(signal))
        }
        assertEquals(Link.Connecting(0), rules.on(Signal.TurnOn))
        assertEquals(Link.Off, rules.on(Signal.TurnOff))
        // Whatever was still on its way.
        for (signal in listOf(Signal.Opened, Signal.Dropped, Signal.Failed(Problem.Offline), Signal.Due)) {
            assertEquals(Link.Off, rules.on(signal))
        }
    }

    @Test
    fun waitsLongerAfterEveryFailure() {
        val rules = rules()
        val waits = (1..12).map { times ->
            val waiting = rules.on(Signal.Failed(Problem.Offline)) as Link.Waiting
            assertEquals(times, waiting.failures)
            val length = waiting.until - now
            // Not before its time.
            assertSame(waiting, rules.on(Signal.Due))
            now = waiting.until
            assertEquals(Link.Connecting(times), rules.on(Signal.Due))
            length
        }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L), waits.take(4))
        assertEquals(LinkRules.LONGEST_WAIT_MS, waits.last())
        // Phones that lost the same server do not come back at the same time.
        val early = rules(spread = 0.0).on(Signal.Failed(Problem.Offline)) as Link.Waiting
        assertEquals(500L, early.until - now)
    }

    @Test
    fun aConnectionThatNeverLastsIsAFailure() {
        val rules = rules()
        rules.on(Signal.Opened)
        now += 100
        assertEquals(1, (rules.on(Signal.Dropped) as Link.Waiting).failures)
        now += LinkRules.LONGEST_WAIT_MS
        rules.on(Signal.Due)
        rules.on(Signal.Opened)
        now += 100
        assertEquals(2, (rules.on(Signal.Dropped) as Link.Waiting).failures)
        // One that did is followed by the next at once, because the relay ends it with every agent.
        now += LinkRules.LONGEST_WAIT_MS
        rules.on(Signal.Due)
        rules.on(Signal.Opened)
        now += LinkRules.STEADY_MS
        assertEquals(Link.Connecting(0), rules.on(Signal.Dropped))
    }

    @Test
    fun followsTheNetwork() {
        val rules = rules()
        rules.on(Signal.Opened)
        val online = rules.link
        assertSame(online, rules.on(Signal.Network("wifi")))
        assertEquals(Link.Connecting(0), rules.on(Signal.Network("mobile")))
        assertEquals(Link.NoNetwork, rules.on(Signal.Network(null)))
        assertEquals(Link.NoNetwork, rules.on(Signal.Nudge))
        // Without waiting, however often it has failed before.
        rules.on(Signal.Network("mobile"))
        repeat(5) {
            now = (rules.on(Signal.Failed(Problem.Offline)) as Link.Waiting).until
            rules.on(Signal.Due)
        }
        rules.on(Signal.Failed(Problem.Offline))
        assertEquals(Link.Connecting(0), rules.on(Signal.Network("wifi")))
    }

    @Test
    fun doesNotBotherAServerThatDoesNotKnowThisPhone() {
        val rules = rules()
        assertEquals(Link.SignInNeeded, rules.on(Signal.Failed(Problem.SignInNeeded)))
        assertEquals(Link.SignInNeeded, rules.on(Signal.Network("mobile")))
        assertEquals(Link.SignInNeeded, rules.on(Signal.Due))
        assertEquals(Link.Connecting(0), rules.on(Signal.Nudge))
    }

    @Test
    fun learnsHowLongEachNetworkKeepsASilentConnection() {
        val keepAlive = KeepAlive()
        assertEquals(KeepAlive.FIRST_MS, keepAlive.length("wifi"))
        repeat(10) { keepAlive.held("wifi") }
        assertEquals(KeepAlive.LONGEST_MS, keepAlive.length("wifi"))
        keepAlive.lost("mobile")
        assertEquals(KeepAlive.FIRST_MS / 2, keepAlive.length("mobile"))
        repeat(10) { keepAlive.lost("mobile") }
        assertEquals(KeepAlive.SHORTEST_MS, keepAlive.length("mobile"))
        // It does not try again what was too long.
        repeat(10) { keepAlive.held("mobile") }
        assertTrue(keepAlive.length("mobile") < KeepAlive.FIRST_MS)
    }

    // With connections

    private val relay = FakeRelay()
    private var ended = 0

    private fun TestScope.link() = HolderLink(
        relay = relay,
        scope = backgroundScope,
        lock = Any(),
        now = { currentTime },
        spread = { 1.0 },
        owner = object : HolderLink.Owner {
            override fun connect(line: RelayLine) = object : HolderSession {
                override fun onFrame(frame: ByteArray) {
                    line.send(frame)
                }

                override fun close() {
                    ended += 1
                }
            }

            override fun onLink() = Unit
        }
    ).apply {
        signal(Signal.Network("wifi"))
        signal(Signal.TurnOn)
        runCurrent()
    }

    @Test
    fun comesBackAfterTheServerWasAway() = runTest {
        val link = link()
        assertTrue(link.link is Link.Online)
        advanceTimeBy(HOUR)
        relay.problem = Problem.Offline
        relay.last.end(RelayEnd.Silent)
        runCurrent()
        assertTrue(link.link is Link.Waiting)
        advanceTimeBy(HOUR)
        // Not more than twelve times in an hour, once it has waited long enough.
        assertTrue("${relay.tries}", relay.tries in 15..30)
        relay.problem = null
        advanceTimeBy(LinkRules.LONGEST_WAIT_MS + 1)
        assertTrue(link.link is Link.Online)
        assertEquals(2, relay.all.size)
        assertEquals(1, ended)
    }

    @Test
    fun anotherNetworkMeansAnotherConnection() = runTest {
        val link = link()
        val first = relay.last
        link.signal(Signal.Network("mobile"))
        runCurrent()
        assertFalse(first.isOpen)
        assertTrue(relay.last.isOpen)
        assertEquals(2, relay.all.size)
        // What still comes from the old one is nobody's.
        first.receive("late")
        assertTrue(first.sent.isEmpty())
        relay.last.receive("now")
        assertEquals(listOf("now"), relay.last.sent)
    }

    @Test
    fun turningItOffClosesTheConnectionBeforeItReturns() = runTest {
        val link = link()
        val open = relay.last
        link.signal(Signal.TurnOff)
        assertEquals(1, ended)
        runCurrent()
        assertFalse(open.isOpen)
        assertEquals(Link.Off, link.link)
        advanceTimeBy(HOUR)
        assertEquals(1, relay.tries)
    }

    @Test
    fun turningItOffWhileItWaitsIsFinal() = runTest {
        relay.problem = Problem.Server
        val link = link()
        assertTrue(link.link is Link.Waiting)
        link.signal(Signal.TurnOff)
        relay.problem = null
        advanceTimeBy(HOUR)
        assertEquals(1, relay.tries)
        assertEquals(Link.Off, link.link)
    }

    @Test
    fun wakesThePhoneOnlyAsOftenAsItHasTo() = runTest {
        val link = link()
        assertEquals(KeepAlive.FIRST_MS, link.wakeIn)
        repeat(3) { link.wake() }
        assertEquals(KeepAlive.FIRST_MS * 3 / 2, link.wakeIn)
        // It was gone without a word, so that was too long.
        advanceTimeBy(HOUR)
        relay.last.end(RelayEnd.Silent)
        runCurrent()
        assertEquals(KeepAlive.FIRST_MS * 3 / 4, link.wakeIn)
        // An end that somebody wanted says nothing about the network.
        link.wake()
        advanceTimeBy(HOUR)
        relay.last.end(RelayEnd.Closed)
        runCurrent()
        assertEquals(KeepAlive.FIRST_MS * 3 / 4, link.wakeIn)
        link.signal(Signal.TurnOff)
        assertNull(link.wakeIn)
    }

    @Test
    fun wakingUpTriesAgainWhenItIsTime() = runTest {
        relay.problem = Problem.Offline
        val link = link()
        assertEquals(LinkRules.FIRST_WAIT_MS, link.wakeIn)
        link.wake()
        assertEquals(1, relay.tries)
        relay.problem = null
        advanceTimeBy(LinkRules.FIRST_WAIT_MS + 1)
        assertTrue(link.link is Link.Online)
    }
}
