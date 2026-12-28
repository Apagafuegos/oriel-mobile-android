package com.oriel.vault

import com.oriel.core.FolderChoice
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

/** With the real core and a server, whose address is in `ORIEL_SERVER`. */
class OrielVaultTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = System.getenv("ORIEL_SERVER").orEmpty()
    private val email = "test-${UUID.randomUUID()}@example.com"
    private var now = System.currentTimeMillis()

    /** Not encryption, but enough to see that the store uses it. */
    private val sealer = object : Sealer {
        override fun seal(bytes: ByteArray) = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5a).toByte() }

        override fun open(sealed: ByteArray) = seal(sealed)
    }

    @Before
    fun needsServer() = assumeTrue("ORIEL_SERVER is not set", server.isNotEmpty())

    private fun phone(name: String = "phone") =
        OrielVault(File(folder.root, name), sealer, "Test phone") { now }

    private fun password() = PASSWORD.toByteArray()

    private fun login(name: String) = """
        {"schema_version": 1, "item_version": 1, "created_at": 1, "updated_at": 1, "name": "$name",
         "data": {"login": {"username": "$MARKER-user", "password": "$MARKER-secret"}}}
    """.toByteArray()

    private suspend fun assertProblem(problem: Problem, run: suspend () -> Unit) {
        try {
            run()
        } catch (error: VaultException) {
            assertEquals(problem, error.problem)
            return
        }
        fail("Expected $problem")
    }

    @Test
    fun registersLocksAndUnlocksWithoutTheServer() = runBlocking {
        val vault = phone()
        assertEquals(VaultState.SignedOut(null, null), vault.state.value)
        val typed = password()
        vault.register(server, " $email ", typed)
        assertArrayEquals(ByteArray(typed.size), typed)
        assertEquals(VaultState.Unlocked(server, email), vault.state.value)

        val id = vault.create(login("$MARKER-name"))
        assertEquals("$MARKER-name", vault.items.value.single().name)
        assertEquals("$MARKER-secret", vault.withSecret(id, "password", false) { it.decodeToString() })

        vault.lock()
        assertEquals(VaultState.Locked(server, email), vault.state.value)
        assertTrue(vault.items.value.isEmpty())
        assertProblem(Problem.Locked) { vault.detail(id) }

        // The process starts again.
        val again = phone()
        assertEquals(VaultState.Locked(server, email), again.state.value)
        assertProblem(Problem.WrongPassword) { again.unlock("wrong".toByteArray()) }
        again.unlock(password())
        assertEquals(1, again.items.value.size)

        val stored = folder.root.walk().filter(File::isFile).toList()
        assertTrue(stored.any { it.name.endsWith(".db") })
        for (file in stored) {
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(file.name, MARKER in text || PASSWORD in text)
        }
    }

    @Test
    fun importsWhatItHasRead() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        val file = "name,url,username,password,note\nBakery,https://bakery.example,jane,$MARKER,\n"
        assertProblem(Problem.UnknownFile) { vault.readImport("hello".toByteArray(), null) }
        val locked = """{"encrypted":true,"passwordProtected":true,"salt":"x","kdfType":0}"""
        assertProblem(Problem.FilePasswordNeeded) { vault.readImport(locked.toByteArray(), null) }

        val bytes = file.toByteArray()
        assertEquals(Found(listOf(ItemKind.LOGIN to 1), 0, emptyList()), vault.readImport(bytes, null))
        assertArrayEquals(ByteArray(bytes.size), bytes)
        assertTrue(vault.items.value.isEmpty())
        vault.forgetImport()
        assertProblem(Problem.Locked) { vault.importRead() }
        vault.readImport(file.toByteArray(), null)
        vault.lock()
        vault.unlock(password())
        assertProblem(Problem.Locked) { vault.importRead() }

        vault.readImport(file.toByteArray(), null)
        assertEquals(1, vault.importRead())
        assertEquals("Bakery", vault.items.value.single().name)
        assertEquals(Found(emptyList(), 1, emptyList()), vault.readImport(file.toByteArray(), null))
        vault.sync()
        assertEquals(0, vault.pendingCount())
    }

    @Test
    fun syncsWithAnotherPhone() = runBlocking {
        val first = phone("first")
        first.register(server, email, password())
        first.create(login("Shared"))
        assertEquals(1, first.pendingCount())
        first.sync()
        assertEquals(SyncState.Idle, first.sync.value)
        assertEquals(0, first.pendingCount())

        val second = phone("second")
        assertEquals(SignInResult.Done, second.signIn(server, email, password()))
        second.sync()
        assertEquals("Shared", second.items.value.single().name)

        // The access token has expired by then, so it needs a new one.
        now += 3_600_000
        second.create(login("Later"))
        second.sync()
        assertEquals(SyncState.Idle, second.sync.value)
        assertEquals(0, second.pendingCount())
        first.sync()
        assertEquals(2, first.items.value.size)
    }

    @Test
    fun editsTrashesAndRestores() = runBlocking {
        val first = phone("first")
        first.register(server, email, password())
        val new = Draft.new(ItemKind.LOGIN)
        new.name = "Mail"
        new[Input.Password] = "first password"
        new.sites = listOf(Site("https://mail.example"))
        val id = first.save(new, isConfirmed = false)

        // The server takes it while the user edits it, which is no conflict.
        val draft = first.draft(id, isConfirmed = false)
        first.sync()
        draft[Input.Password] = "second password"
        draft.isProtected = true
        first.save(draft, isConfirmed = false)
        first.sync()
        assertEquals(listOf("Mail"), first.items.value.map { it.name })
        assertProblem(Problem.ConfirmationNeeded) { first.draft(id, isConfirmed = false) }
        val edited = first.draft(id, isConfirmed = true)
        assertEquals("second password", edited[Input.Password])
        assertEquals("https://mail.example", edited.sites.single().address)

        val second = phone("second")
        second.signIn(server, email, password())
        second.sync()
        // Both change it. Nothing is lost.
        now += 1000
        val other = second.draft(id, isConfirmed = true)
        other.name = "Mail at work"
        second.save(other, isConfirmed = true)
        second.sync()
        edited.name = "Mail at home"
        first.save(edited, isConfirmed = true)
        first.sync()
        val names = first.items.value.map { it.name }
        assertEquals(names.toString(), 2, names.size)
        assertTrue("Mail at work" in names && names.any { it.startsWith("Mail at home") })

        first.moveToTrash(id)
        assertEquals(1, first.items.value.size)
        assertEquals(id, first.trash.value.single().id)
        first.sync()
        second.sync()
        assertEquals(id, second.trash.value.single().id)
        second.restore(id)
        second.sync()
        assertTrue(second.trash.value.isEmpty())
        first.sync()
        assertTrue(first.trash.value.isEmpty())
        assertEquals("second password", first.draft(id, isConfirmed = true)[Input.Password])
        first.lock()
        assertTrue(first.items.value.isEmpty() && first.trash.value.isEmpty())
    }

    @Test
    fun arrangesManyItems() = runBlocking {
        val first = phone("first")
        first.register(server, email, password())
        val ids = listOf("Bank", "Mail", "Shop").map { first.create(login(it)) }
        val home = first.createFolder("Home")
        assertEquals(home, first.createFolder("home"))
        val change = Arrange(
            addTags = listOf("daily"),
            removeTags = emptyList(),
            folder = FolderChoice.Folder(home),
            isFavorite = true
        )
        assertEquals(2, first.arrange(ids.take(2), change))
        first.renameTag("daily", "often")
        first.renameFolder(home, "House")
        first.sync()

        val second = phone("second")
        second.signIn(server, email, password())
        second.sync()
        assertEquals(listOf("House"), second.folders.value.map { it.name })
        val sorted = second.items.value.filter { it.folderId == home }
        assertEquals(setOf("Bank", "Mail"), sorted.map { it.name }.toSet())
        assertTrue(sorted.all { it.isFavorite && it.tags == listOf("often") })

        second.deleteFolder(home)
        second.deleteTag("often")
        second.sync()
        assertEquals(2, second.moveToTrash(ids.take(2)))
        second.sync()
        first.sync()
        assertTrue(first.folders.value.isEmpty())
        assertEquals(listOf("Shop"), first.items.value.map { it.name })
        first.restore(ids.take(2))
        assertEquals(3, first.items.value.size)
        assertTrue(first.items.value.all { it.folderId == null && it.tags.isEmpty() })
        first.sync()
        assertEquals(0, first.pendingCount())
    }

    @Test
    fun findsLoginsAndPasskeysForASite() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        val draft = Draft.new(ItemKind.LOGIN)
        draft.name = "Mail"
        draft[Input.Username] = "jane"
        draft[Input.Password] = "tidal-otter"
        draft.sites = listOf(Site("https://mail.example"), Site("androidapp://com.example.mail"))
        draft.isFavorite = true
        draft.tags = listOf("work")
        val id = vault.save(draft, isConfirmed = false)
        val item = vault.items.value.single()
        assertTrue(item.isFavorite && item.tags == listOf("work"))
        assertEquals(listOf("work"), vault.draft(id, false).tags)

        assertEquals(id, vault.matches("https://login.mail.example").single().item.id)
        assertEquals(id, vault.matches("androidapp://com.example.mail").single().item.id)
        assertTrue(vault.matches("http://mail.example").single().isDowngrade)
        assertTrue(vault.matches("https://mail.example.evil.test").isEmpty())

        // As from a browser that keeps the rest of the request to itself.
        val hash = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })
        val made = JSONObject(
            vault.createPasskey(
                id,
                "https://mail.example",
                """{"origin": "https://mail.example", "rp_id": "mail.example", "rp_name": "Mail",
                    "user_handle": "AQID", "user_name": "jane", "user_display_name": "Jane",
                    "algorithms": [-7], "challenge": "", "client_data_hash": "$hash",
                    "cross_origin": false, "user_verified": true, "discoverable": true}"""
            )
        )
        val passkey = vault.passkeys("mail.example", emptyList()).single()
        assertEquals(made.getString("credential_id"), passkey.credentialId)
        assertEquals(id, passkey.itemId)
        assertTrue(vault.passkeys("other.example", emptyList()).isEmpty())
        val used = JSONObject(
            vault.usePasskey(
                id,
                passkey.credentialId,
                """{"origin": "https://mail.example", "rp_id": "mail.example", "challenge": "",
                    "client_data_hash": "$hash", "cross_origin": false, "allow_credentials": [],
                    "user_verified": true}"""
            )
        )
        val signed = Base64.getUrlDecoder().decode(used.getString("authenticator_data")) +
            ByteArray(32) { 7 }
        val key = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.getUrlDecoder().decode(made.getString("public_key")))
        )
        val check = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(key)
            update(signed)
        }
        assertTrue(check.verify(Base64.getUrlDecoder().decode(used.getString("signature"))))
    }

    @Test
    fun unlocksWithItsKey() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        val key = vault.exportKey()
        vault.lock()
        val used = key.copyOf()
        vault.unlockWithKey(used)
        assertArrayEquals(ByteArray(used.size), used)
        assertTrue(vault.state.value is VaultState.Unlocked)
        vault.confirm(password())
        assertProblem(Problem.WrongPassword) { vault.confirm("wrong".toByteArray()) }
        assertTrue(vault.state.value is VaultState.Unlocked)
    }

    @Test
    fun staysLockedIfLockedWhileOpening() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        vault.lock()
        val unlocking = async(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { vault.unlock(password()) }
        }
        delay(50)
        vault.lock()
        assertEquals(Problem.Locked, (unlocking.await().exceptionOrNull() as VaultException).problem)
        assertTrue(vault.state.value is VaultState.Locked)
    }

    @Test
    fun slowsDownGuessing() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        vault.lock()
        repeat(3) { assertProblem(Problem.WrongPassword) { vault.unlock("wrong".toByteArray()) } }
        assertEquals(now + 1000, vault.retryAt)
        // Also after a new start, and for the right password.
        assertProblem(Problem.TooManyAttempts) { phone().unlock(password()) }
        now += 1000
        vault.unlock(password())
        assertEquals(0, vault.retryAt)
    }

    @Test
    fun signingOutRemovesWhatOpensTheVault() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        val key = File(vault.unlockDirectory, "pin").also { it.replaceBytes(byteArrayOf(1)) }
        vault.create(login("Shared"))
        vault.sync()
        vault.signOut()
        assertEquals(VaultState.SignedOut(server, email), vault.state.value)
        assertFalse(key.exists())
        assertProblem(Problem.SignInNeeded) { vault.unlock(password()) }
        assertFalse(folder.root.walk().any { it.name.endsWith(".db") })

        vault.signIn(server, email, password())
        vault.sync()
        assertEquals(1, vault.items.value.size)
    }

    @Test
    fun keepsUnsentChangesWhenSignedOut() = runBlocking {
        val vault = phone()
        vault.register(server, email, password())
        vault.create(login("Unsent"))
        vault.signOut()
        vault.signIn(server, email, password())
        assertEquals("Unsent", vault.items.value.single().name)
        vault.sync()
        assertEquals(0, vault.pendingCount())
    }

    @Test
    fun saysWhatWentWrong() = runBlocking {
        val vault = phone()
        assertProblem(Problem.InvalidServer) { vault.signIn("not a server", email, password()) }
        assertProblem(Problem.InsecureServer) { vault.signIn("http://example.com", email, password()) }
        assertProblem(Problem.Offline) { vault.signIn("http://localhost:1", email, password()) }
        assertProblem(Problem.WeakPassword) { vault.register(server, email, "12345678".toByteArray()) }
        vault.register(server, email, password())
        assertProblem(Problem.AccountExists) { phone("other").register(server, email, password()) }
        assertProblem(Problem.WrongPassword) {
            phone("third").signIn(server, email, "wrong password".toByteArray())
        }
    }

    private companion object {
        const val PASSWORD = "crumpled-otter-violin-77"
        const val MARKER = "zqxmarker"
    }
}
