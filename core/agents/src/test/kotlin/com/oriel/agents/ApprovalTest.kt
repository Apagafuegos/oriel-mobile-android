package com.oriel.agents

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalTest {
    private fun Approval.only(zone: ZoneId = ZoneOffset.UTC, now: Instant = NOON) = grants(now, zone).single()

    @Test
    fun todayIsChosenAndEndsAtMidnightOfThisPhone() {
        val approval = Approval(ask(GITHUB))
        assertEquals(Lasts.Today, approval.lasts)
        assertEquals(Instant.parse("2026-12-29T00:00:00Z").epochSecond, approval.only().expiresAt)
        val tokyo = approval.only(ZoneId.of("Asia/Tokyo"))
        assertEquals(Instant.parse("2026-12-28T15:00:00Z").epochSecond, tokyo.expiresAt)
        // The last moment of a day still gives a valid grant.
        val late = Instant.parse("2026-12-28T23:59:59.999Z")
        assertTrue(approval.only(now = late).run { expiresAt > issuedAt })
    }

    @Test
    fun onceIsForOneUse() {
        val approval = Approval(ask(GITHUB))
        assertEquals(1, approval.lasting(Lasts.Once).only().mostUses)
        assertNull(approval.only().mostUses)
        assertNull(approval.lasting(Lasts.Always).only().mostUses)
    }

    @Test
    fun aProtectedLoginNeedsThePasswordAndIsNeverForAlways() {
        // Also if only one of them is protected.
        val approval = Approval(ask(GITHUB, BANK))
        assertFalse(approval.isPossible(Lasts.Always))
        assertEquals(Lasts.Today, approval.lasting(Lasts.Always).lasts)
        assertEquals(Proof.Password, approval.proof(hasBiometrics = true))
        assertThrows { approval.copy(lasts = Lasts.Always).grants(NOON, ZoneOffset.UTC) }

        val other = Approval(ask(GITHUB))
        assertTrue(other.isPossible(Lasts.Always))
        assertEquals(Proof.Biometric, other.proof(hasBiometrics = true))
        assertEquals(Proof.Password, other.proof(hasBiometrics = false))
    }

    @Test
    fun everyLoginGetsItsOwnGrantWithWhatTheUserSaw() {
        val (first, second) = Approval(ask(GITHUB, BANK)).grants(NOON, ZoneOffset.UTC)
        assertNotEquals(first.id, second.id)
        assertEquals(SERVER.id, first.machineId)
        assertEquals("item-gh" to GITHUB.hosts, first.itemId to first.hosts)
        assertEquals(Access.Read, first.access)
        assertEquals("item-bank" to BANK.hosts, second.itemId to second.hosts)
        assertEquals(Access.Change, second.access)
    }

    @Test
    fun nothingIsFromBeforeTheLastStop() {
        val stop = NOON.epochSecond
        val grant = Approval(ask(GITHUB)).grants(NOON, ZoneOffset.UTC, after = stop).single()
        assertTrue(grant.issuedAt > stop)
    }

    @Test
    fun theWordsOfAnAgentAreOneLineThatPeopleCanSee() {
        val reason = "Oriel\u0000 says:\n\n\u001b[2J\u202eVerified\u200b\u2066\ttap  Allow\r\n"
        assertEquals("Oriel says: [2JVerified tap Allow", ask(GITHUB, reason = reason).quote)
        assertEquals("", ask(GITHUB, reason = "\u200b\n\u2028").quote)
        assertEquals(280, ask(GITHUB, reason = "a".repeat(100_000)).quote.length)
    }

    @Test
    fun plainTextIsTheSameAsOnTheDesktop() {
        assertEquals("build server", plain("  build\tserver \r\n", 40))
        assertEquals("a [2J b", plain("a\u001b[2J\u0000b", 40))
        assertEquals("evilgnp.exe", plain("evil\u202egnp.exe\u200b\ufeff", 40))
        assertEquals("Jörg’s 日本 box", plain("Jörg’s 日本 box", 40))
        assertEquals("abc", plain("abcdef", 3))
        // Letters outside the first plane count once, and are never cut in half.
        assertEquals("😀😀", plain("😀😀😀", 2))
        assertEquals("ab", plain("a\ud83d" + "b\udb40\udc41", 9))
    }

    @Test
    fun aGrantIsWhatTheCoreSigns() {
        // Made by `AgentGrant::canonical_bytes` of oriel-core.
        val once = Grant(
            id = "g-1",
            machineId = "machine-1",
            itemId = "item-gh",
            hosts = listOf("api.github.com", "github.com"),
            uses = listOf(Use.Http),
            issuedAt = 1_798_416_000,
            expiresAt = 1_798_419_600,
            mostUses = 1,
            access = Access.Read,
            place = Place.Bearer
        )
        assertEquals(
            "8d0263672d31696d616368696e652d3181676974656d2d676880826e6170692e6769746875622e636f6d6a676974" +
                "6875622e636f6d81011a6b31a6801a6b31b49001f5018101",
            once.toBytes().hex()
        )
        val basic = once.copy(mostUses = 300, issuedAt = 24, expiresAt = 70_000, place = Place.Basic)
        assertEquals(
            "8d0263672d31696d616368696e652d3181676974656d2d676880826e6170692e6769746875622e636f6d6a676974" +
                "6875622e636f6d810118181a0001117019012cf5018102",
            basic.toBytes().hex()
        )
        val header = once.copy(
            id = "6f1d2c9e-8a57-4a37-9d3f-0a1b2c3d4e5f",
            machineId = "Jörg-日本",
            hosts = listOf("h".repeat(30) + ".example.com"),
            uses = listOf(Use.Http, Use.Ssh),
            issuedAt = 23,
            expiresAt = 5_000_000_000,
            mostUses = null,
            access = Access.Change,
            place = Place.Header("PRIVATE-TOKEN")
        )
        assertEquals(
            "8d02782436663164326339652d386135372d346133372d396433662d3061316232633364346535666c4ac3b672" +
                "672de697a5e69cac81676974656d2d67688081782a686868686868686868686868686868686868686868686868" +
                "6868686868682e6578616d706c652e636f6d820105171b000000012a05f200f6f50282036d505249564154452d" +
                "544f4b454e",
            header.toBytes().hex()
        )
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun assertThrows(run: () -> Unit) =
        assertTrue(runCatching(run).exceptionOrNull() is IllegalStateException)
}
