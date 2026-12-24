package com.oriel.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftTest {
    private fun stored(json: String) = Draft.of("id", 1UL, json.toByteArray())

    @Test
    fun everyInputKeepsWhatIsEntered() {
        for (kind in ItemKind.entries - ItemKind.OTHER) {
            val draft = Draft.new(kind)
            val empty = draft.copy()
            assertEquals(kind, draft.kind)
            for (input in draft.inputs) draft[input] = ""
            assertTrue(draft.hasSameContentAs(empty))
            for (input in draft.inputs) draft[input] = "$input"
            assertEquals(draft.inputs.isEmpty(), draft.hasSameContentAs(empty))
            for (input in draft.inputs) assertEquals("$input", draft[input])
            for (input in draft.inputs) draft[input] = ""
            assertTrue(draft.hasSameContentAs(empty))
        }
    }

    @Test
    fun keepsWhatItDoesNotKnow() {
        val draft = stored(
            """{"schema_version": 1, "item_version": 3, "updated_at": 5, "name": "A", "later": {"a": [1, 2.5]},
                "folder_id": null,
                "fields": [{"name": "Linked", "kind": "linked", "linked_to": "username"},
                           {"name": "Old", "kind": "text", "value": "1", "later": true}],
                "data": {"login": {"later": "x", "uris": [{"uri": "https://a.example", "match_rule": "host"}]}}}"""
        )
        val before = draft.copy()
        assertNull(draft.folderId)
        draft.sites = draft.sites
        draft.fields = draft.fields
        assertTrue(draft.hasSameContentAs(before))

        draft.sites = draft.sites.map { it.with("https://b.example") } + Site("https://c.example")
        draft.fields =
            draft.fields.map { if (it.kind == null) it else it.with("New", CustomKind.Hidden, "2") }
        assertFalse(draft.hasSameContentAs(before))
        val text = draft.toBytes().decodeToString()
        for (kept in listOf(
            "match_rule",
            "linked_to",
            "\"a\":[1,2.5]",
            "\"later\":\"x\"",
            "\"later\":true"
        )) {
            assertTrue("$kept in $text", kept in text)
        }
        assertEquals(listOf("https://b.example", "https://c.example"), draft.sites.map { it.address })
        assertEquals(CustomKind.Hidden, draft.fields[1].kind)
    }

    @Test
    fun aPublicKeySaysWhatItIs() {
        // From `ssh-keygen -t ed25519`, with what `ssh-keygen -l` says about it.
        val line = "ssh-ed25519 " +
            "AAAAC3NzaC1lZDI1NTE5AAAAIFlo6zm0dRti6W79HMzjGDJem92abDATMKRfbcxqkyp+ jane@laptop"
        val key = checkNotNull(SshPublicKey.read(line))
        assertEquals("ed25519", key.algorithm)
        assertEquals("SHA256:LGzpMC399eTRRJvkxckJwRK3XrV/VRYeb4TlyZmfy28", key.fingerprint)
        val otherKind = line.replace("ssh-ed25519", "ssh-rsa")
        for (wrong in listOf("", "ssh-ed25519", "ssh-ed25519 AAAA", "hello world", "ssh-rsa !", otherKind)) {
            assertNull(wrong, SshPublicKey.read(wrong))
        }
    }

    @Test
    fun generatesWhatIsAskedFor() {
        for (length in listOf(12, 64)) {
            assertEquals(length, Generator.password(length, true, true, true).length)
            assertTrue(Generator.password(length, false, false, false).all { it in 'a'..'z' })
            val all = Generator.password(length, true, true, true)
            assertTrue(all.any(Char::isUpperCase) && all.any(Char::isDigit))
            assertTrue(all.any { !it.isLetterOrDigit() })
        }
        assertTrue(Generator.passphrase(5).length > 15)
    }
}
