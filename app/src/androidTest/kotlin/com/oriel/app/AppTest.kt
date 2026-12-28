package com.oriel.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.oriel.vault.Input
import com.oriel.vault.VaultState
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/** The whole app with a server at `http://localhost:8080`, see `scripts/test-server.sh`. */
@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule(order = 0)
    val screen = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val pictureOfFailure = object : TestWatcher() {
        override fun failed(error: Throwable, test: Description) = picture("failed-${test.methodName}")
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val parts = EntryPointAccessors.fromApplication(context, TestParts::class.java)
    private val vault = parts.vault()
    private val email = "jane-${UUID.randomUUID().toString().take(6)}@example.com"

    @Before
    fun signOut() = runBlocking {
        parts.settings().update(Preferences(hidesSetup = true))
        if (vault.state.value !is VaultState.SignedOut) vault.signOut()
    }

    private fun isButton(text: String) = hasText(text) and hasClickAction() and !hasSetTextAction()

    private fun press(text: String) {
        waitFor(isButton(text))
        // A favorite is in the list twice.
        val button = screen.onAllNodes(isButton(text)).onFirst()
        // The keyboard may be over it.
        val inPage = isButton(text) and hasAnyAncestor(hasScrollAction())
        if (screen.onAllNodes(inPage).fetchSemanticsNodes().isNotEmpty()) button.performScrollTo()
        waitUntilStill(button)
        button.performClick()
    }

    /** While the keyboard comes or goes, a click lands where the button was. */
    private fun waitUntilStill(node: SemanticsNodeInteraction) {
        var before = node.fetchSemanticsNode().positionInRoot
        screen.waitUntil(TIMEOUT_MS) {
            Thread.sleep(STILL_MS)
            val now = node.fetchSemanticsNode().positionInRoot
            (now == before).also { before = now }
        }
    }

    private fun pressIcon(label: String) {
        waitFor(hasContentDescription(label))
        screen.onNodeWithContentDescription(label).performClick()
    }

    private fun type(label: String, text: String) {
        val field = hasText(label) and hasSetTextAction()
        waitFor(field)
        screen.onNode(field).performTextReplacement(text)
    }

    private fun waitFor(text: String) = waitFor(hasText(text, substring = true))

    private fun waitFor(matcher: SemanticsMatcher) = screen.waitUntil(TIMEOUT_MS) {
        screen.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertGone(text: String) = assertTrue(
        screen.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isEmpty()
    )

    /** An account with a few items, open. */
    private fun openVault() {
        runBlocking {
            vault.register(SERVER, email, PASSWORD.toByteArray())
            for (item in ITEMS) vault.create(item.toByteArray())
            vault.sync()
        }
        waitFor("Search")
    }

    /** Android refuses pictures of the app. Dialogs take this over from the window when they open. */
    private fun allowPictures() = screen.activityRule.scenario.onActivity {
        it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun picture(name: String) {
        val directory = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        allowPictures()
        screen.waitForIdle()
        Thread.sleep(PICTURE_DELAY_MS)
        val picture = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "no picture of $name" }
        File(directory, "$name.png").outputStream().use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /** Returns when the command has ended. */
    private fun shell(command: String) {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { while (it.read() >= 0) Unit }
    }

    @Test
    fun createsAnAccountAndSignsInAgain() {
        allowPictures()
        waitFor("Server address")
        picture("sign-in")
        press("Create account")
        type("Server address", SERVER)
        type("Email", email)
        type("Master password", "12345678")
        type("Repeat master password", "1234567")
        press("Create account")
        waitFor("The two passwords are different.")
        type("Repeat master password", "12345678")
        press("Create account")
        waitFor("This password is easy to guess.")
        type("Master password", PASSWORD)
        type("Repeat master password", PASSWORD)
        // Android makes the screen anew when the phone turns or gets dark.
        screen.activityRule.scenario.recreate()
        allowPictures()
        waitFor("Repeat master password")
        waitFor(hasText(email) and hasSetTextAction())
        picture("create-account")
        press("Create account")
        waitFor("What you save in Oriel appears here.")
        picture("empty-vault")

        pressIcon("Settings")
        screen.onNode(isButton("Sign out")).performScrollTo()
        press("Sign out")
        waitFor("Sign out?")
        picture("sign-out")
        screen.onAllNodes(isButton("Sign out"))[1].performClick()

        // It still knows where, but nothing else.
        waitFor(hasText(SERVER) and hasSetTextAction())
        type("Master password", "wrong password")
        press("Sign in")
        waitFor("Wrong email or master password.")
        picture("wrong-password")
        type("Master password", PASSWORD)
        press("Sign in")
        waitFor("What you save in Oriel appears here.")
    }

    @Test
    fun importsAFileOfAnotherManager() {
        val name = "passwords-${UUID.randomUUID().toString().take(6)}.json"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
        }
        val files = context.contentResolver
        val file = checkNotNull(files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        checkNotNull(files.openOutputStream(file)).use { it.write(EXPORT.toByteArray()) }
        runBlocking { vault.register(SERVER, email, PASSWORD.toByteArray()) }
        // The vault closes while the user looks for the file, which must not get lost.
        parts.settings().update(Preferences(lockAfterMinutes = 0, hidesSetup = true))
        press("Import passwords")
        waitFor("Choose file")
        picture("import")
        press("Choose file")
        val phone = UiDevice.getInstance(instrumentation)
        val row = checkNotNull(phone.wait(Until.findObject(By.text(name)), TIMEOUT_MS)) { "no $name" }
        // Out of the way of the picker, which moves in.
        Thread.sleep(PICTURE_DELAY_MS)
        row.click()
        waitFor("Unlock Oriel")
        type("Master password", PASSWORD)
        press("Unlock")
        waitFor("Logins")
        waitFor(name)
        waitFor("Strange thing")
        allowPictures()
        picture("import-found")
        press("Import")
        waitFor("2 items imported")
        waitFor("Save these items elsewhere")
        picture("import-done")
        press("Delete file")
        waitFor("File deleted.")
        picture("import-deleted")
        press("Done")
        waitFor("Bakery")
        waitFor("Library")
        checkNotNull(files.query(file, null, null, null, null)).use { assertEquals(0, it.count) }
    }

    @Test
    fun findsShowsAndCopies() {
        allowPictures()
        openVault()
        waitFor("Northwind Bank")
        picture("vault")
        // The filter, not the row with this tag.
        val filters = screen.onAllNodes(
            hasScrollToNodeAction() and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        ).onFirst()
        filters.performScrollToNode(isButton("dev"))
        filters.onChildren().filterToOne(isButton("dev")).performClick()
        screen.waitUntil(TIMEOUT_MS) {
            screen.onAllNodes(hasText("Northwind Bank")).fetchSemanticsNodes().isEmpty()
        }
        pressIcon("Copy password")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) waitFor("Password copied")
        picture("filtered")
        filters.performScrollToNode(isButton("All items"))
        filters.onChildren().filterToOne(isButton("All items")).performClick()
        waitFor("Northwind Bank")
        type("Search", "jane mail")
        waitFor("Example Mail")
        assertGone("Northwind Bank")
        picture("search")
        press("Example Mail")
        waitFor("Username")
        assertGone(MARKER)
        waitFor(
            SemanticsMatcher("a code") { node ->
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.matches(CODE) }
            }
        )
        picture("login")
        screen.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Show"))
        )[0]
            .performClick()
        waitFor(MARKER)
        picture("login-shown")
        press("Password")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) waitFor("Password copied")
        pressIcon("Back")
        pressIcon("Clear")

        press("Northwind Bank")
        waitFor("Card number")
        screen.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Show"))
        )[0]
            .performClick()
        waitFor("Confirm it’s you")
        picture("protected")
        type("Master password", PASSWORD)
        press("Continue")
        waitFor("4111 1111 1111 1111")
        waitFor("04/2030")
        picture("card")
        pressIcon("Back")
        val list = hasScrollToNodeAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        waitFor(list)
        screen.onNode(list).performScrollToNode(isButton("Router at home"))
        press("Router at home")
        waitFor("The label is on the back.")
        picture("note")
    }

    @Test
    fun addsEditsTrashesAndRestores() {
        allowPictures()
        openVault()
        waitFor("Northwind Bank")
        pressIcon("New item")
        waitFor("Payment card")
        picture("new-item")
        press("Login")
        waitFor(hasText("Authenticator key") and hasSetTextAction())
        picture("new-login")
        press("Save")
        waitFor("Enter a name.")
        type("Name", "Book Club")
        type("Username", "jane.reads")
        pressIcon("Generator")
        waitFor("Done")
        picture("generator")
        press("Passphrase")
        waitFor("Number of words")
        picture("generator-phrase")
        // Saving without a word about it keeps what is shown.
        type("Website", "https://books.example")
        press("Add field")
        type("Field name", "Member number")
        type("Value", "1207")
        picture("login-filled")
        press("Save")
        waitFor("books.example")
        waitFor("1207")
        picture("login-added")
        val added = vault.items.value.single { it.name == "Book Club" }.id
        val password = { runBlocking { vault.draft(added, isConfirmed = false)[Input.Password] } }
        val phrase = password()
        assertTrue(phrase, phrase.split("-").size >= 6)

        pressIcon("Edit")
        type("Name", "Book Club at work")
        pressIcon("Cancel")
        waitFor("Discard your changes?")
        picture("discard")
        press("Keep editing")
        // Opened and closed again, the generator changes nothing.
        pressIcon("Generator")
        waitFor("Use this password")
        pressIcon("Generator")
        press("Save")
        waitFor("Book Club at work")
        waitFor("jane.reads")
        assertEquals(phrase, password())

        pressIcon("Move to trash")
        waitFor("Move Book Club at work to the trash?")
        picture("delete")
        press("Move to trash")
        waitFor("Search")
        val filters = screen.onAllNodes(
            hasScrollToNodeAction() and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        ).onFirst()
        filters.performScrollToNode(isButton("Trash"))
        filters.onChildren().filterToOne(isButton("Trash")).performClick()
        waitFor("Book Club at work")
        picture("trash")
        press("Restore")
        waitFor("Northwind Bank")
        runBlocking { vault.sync() }
        assertEquals(0, runBlocking { vault.pendingCount() })
        assertEquals(ITEMS.size + 1, vault.items.value.size)

        // Everything of a card, and the question before a protected item is edited.
        press("Northwind Bank")
        waitFor("Changed on")
        pressIcon("Edit")
        type("Master password", PASSWORD)
        press("Continue")
        waitFor(hasText("Visa") and hasSetTextAction())
        picture("edit-card")
        pressIcon("Cancel")
        pressIcon("Back")
        for (kind in listOf("Identity", "SSH key", "API key", "Secure note")) {
            waitFor("Search")
            pressIcon("New item")
            press(kind)
            waitFor(hasText("Notes") and hasSetTextAction())
            picture("new-${kind.lowercase().replace(' ', '-')}")
            pressIcon("Cancel")
        }
    }

    private fun pick(name: String) {
        val row = hasText(name) and isToggleable()
        val list = hasScrollToNodeAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        screen.onNode(list).performScrollToNode(row)
        screen.onNode(row).performClick()
    }

    private fun mark(chip: String) = screen.onNode(
        (hasTextExactly(chip) or hasText("$chip 2/8")) and hasClickAction()
    ).fetchSemanticsNode()
        .config[SemanticsProperties.ToggleableState]

    @Test
    fun changesManyItems() {
        allowPictures()
        openVault()
        waitFor("Northwind Bank")
        screen.onNode(isButton("Cloud Storage")).performTouchInput { longClick() }
        waitFor("Selected: 1")
        pick("Northwind Bank")
        waitFor("Selected: 2")
        picture("select")
        press("Change")
        waitFor(hasText("New folder") and hasSetTextAction())
        screen.onNode(isButton("Save")).assertIsNotEnabled()
        picture("change-items")
        type("New folder", "Paperwork")
        pressIcon("Add folder")
        type("New tag", "shared")
        pressIcon("Add tag")
        press("Favorite")
        picture("change-items-chosen")
        assertEquals(ToggleableState.On, mark("shared"))
        press("Save")
        waitFor("Items changed: 2")
        val changed = vault.items.value.filter { "shared" in it.tags }
        assertEquals(setOf("Cloud Storage", "Northwind Bank"), changed.map { it.name }.toSet())
        val paperwork = vault.folders.value.single { it.name == "Paperwork" }.id
        assertTrue(changed.all { it.folderId == paperwork && it.isFavorite })

        // Some have the tag, others do not.
        pressIcon("Select items")
        press("Select all")
        waitFor("Selected: ${ITEMS.size}")
        press("Change")
        waitFor(hasTextExactly("shared 2/8") and hasClickAction())
        assertEquals(ToggleableState.Indeterminate, mark("shared"))
        press("shared 2/8")
        press("shared")
        assertEquals(ToggleableState.Off, mark("shared"))
        picture("change-items-removed")
        pressIcon("Cancel")
        waitFor("Discard your changes?")
        press("Discard")
        waitFor("Selected: ${ITEMS.size}")
        press("Move to trash")
        waitFor("Move the selected items to the trash?")
        picture("trash-items")
        press("Cancel")
        pressIcon("Cancel")

        pressIcon("Settings")
        screen.onNode(isButton("Folders and tags")).performScrollTo()
        press("Folders and tags")
        waitFor("Paperwork")
        picture("folders-and-tags")
        press("shared")
        waitFor("Cloud Storage")
        screen.waitUntil(TIMEOUT_MS) {
            screen.onAllNodes(hasText("Garden Forum")).fetchSemanticsNodes().isEmpty()
        }
        picture("tag-opened")
        pressIcon("Settings")
        waitFor("Unlocking")
        screen.onNode(isButton("Folders and tags")).performScrollTo()
        press("Folders and tags")
        pressIcon("Rename: shared")
        waitFor(hasText("Name") and hasSetTextAction())
        type("Name", "dev")
        waitFor("Merge “shared” into “dev”?")
        picture("merge-tags")
        press("Merge")
        screen.waitUntil(TIMEOUT_MS) { vault.items.value.none { "shared" in it.tags } }
        assertTrue(vault.items.value.filter { it.folderId == paperwork }.all { "dev" in it.tags })
        pressIcon("Delete: Paperwork")
        waitFor("Its items stay in your vault.")
        picture("delete-folder")
        press("Delete")
        screen.waitUntil(TIMEOUT_MS) { vault.folders.value.none { it.name == "Paperwork" } }
        assertEquals(ITEMS.size, vault.items.value.size)
        pressIcon("Back")
        waitFor("Unlocking")
        runBlocking { vault.sync() }
        assertEquals(0, runBlocking { vault.pendingCount() })
    }

    @Test
    fun locksAndOpensWithPasswordAndPin() {
        allowPictures()
        openVault()
        pressIcon("Settings")
        waitFor("Unlocking")
        picture("settings")
        press("PIN")
        waitFor("Set a PIN")
        type("Master password", PASSWORD)
        type("PIN, at least 6 digits", "271828")
        type("Repeat PIN", "271828")
        picture("set-pin")
        press("Save")
        screen.waitUntil(TIMEOUT_MS) {
            screen.onAllNodes(hasText("Set a PIN")).fetchSemanticsNodes().isEmpty()
        }
        screen.onNode(isButton("Lock now")).performScrollTo()
        press("Lock now")
        waitFor("Unlock Oriel")
        assertGone("Settings")
        type("PIN", "000000")
        press("Unlock")
        waitFor("Wrong PIN. 4 attempts left.")
        picture("unlock-pin")
        type("PIN", "271828")
        press("Unlock")
        waitFor("Search")
        vault.lock()
        press("Use master password")
        assertGone("Wrong PIN")
        type("Master password", "wrong password")
        press("Unlock")
        waitFor("Wrong master password. Try again.")
        picture("unlock-password")
        type("Master password", PASSWORD)
        press("Unlock")
        waitFor("Northwind Bank")
    }

    @Test
    fun keepsOthersOut() {
        screen.activityRule.scenario.onActivity {
            val flags = it.window.attributes.flags
            assertNotEquals(0, flags and WindowManager.LayoutParams.FLAG_SECURE)
            assertTrue(it.findViewById<View>(android.R.id.content).filterTouchesWhenObscured)
        }
        openVault()

        // Away, but not for long.
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(AWAY_MS)
        assertTrue(vault.state.value is VaultState.Unlocked)
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("Northwind Bank")

        parts.settings().update(Preferences(lockAfterMinutes = 0, hidesSetup = true))
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(AWAY_MS)
        assertEquals(VaultState.Locked(SERVER, email), vault.state.value)
        assertTrue(vault.items.value.isEmpty())
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("Unlock Oriel")
        assertGone("Northwind Bank")

        // Nothing readable is left on the phone.
        val files = context.dataDir.walk().filter { it.isFile && it.canRead() }.toList()
        assertTrue(files.any { it.name.endsWith(".db") && "vaults" in it.path })
        for (file in files.filter { "/code_cache/" !in it.path && "/lib/" !in it.path }) {
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            for (secret in listOf(MARKER, PASSWORD, "Northwind")) assertFalse(file.path, secret in text)
        }
    }

    @Test
    fun looksRightInTheDarkAndWithLargeText() {
        openVault()
        try {
            shell("cmd uimode night yes")
            Thread.sleep(AWAY_MS)
            waitFor("Northwind Bank")
            picture("vault-dark")
            press("Example Mail")
            waitFor("Username")
            picture("login-dark")
            pressIcon("Edit")
            pressIcon("Generator")
            waitFor("Use this password")
            picture("generator-dark")
            // Nobody took the new password, so there is nothing to discard.
            pressIcon("Cancel")
            waitFor("Changed on")
            shell("settings put system font_scale 2.0")
            Thread.sleep(AWAY_MS)
            waitFor("Username")
            picture("login-large")
            pressIcon("Back")
            waitFor("Cloud Storage")
            picture("vault-large")
            pressIcon("New item")
            press("Login")
            pressIcon("Generator")
            waitFor("Done")
            picture("generator-large")
            pressIcon("Cancel")
            picture("discard-large")
            press("Discard")
            pressIcon("Settings")
            waitFor("Unlocking")
            picture("settings-large")
            press("PIN")
            waitFor("Set a PIN")
            picture("set-pin-large")
            press("Cancel")
            vault.lock()
            waitFor("Unlock Oriel")
            picture("unlock-large")
        } finally {
            shell("settings put system font_scale 1.0")
            shell("cmd uimode night no")
        }
    }

    private companion object {
        const val SERVER = "http://localhost:8080"
        const val PASSWORD = "crumpled-otter-violin-77"
        const val MARKER = "zqxmarker"
        const val TIMEOUT_MS = 30_000L
        const val STILL_MS = 200L
        const val AWAY_MS = 2_000L
        const val PICTURE_DELAY_MS = 1_500L
        val CODE = Regex("\\d{3} \\d{3}")

        /** Of Bitwarden, with something that this app does not know. */
        const val EXPORT = """{"encrypted": false, "items": [
            {"type": 1, "name": "Bakery", "login": {"username": "jane", "password": "x1",
                "uris": [{"uri": "https://bakery.example"}]}},
            {"type": 1, "name": "Library", "login": {"username": "jane", "password": "x2",
                "uris": [{"uri": "https://library.example"}]}},
            {"type": 9, "name": "Strange thing"}]}"""

        fun item(name: String, data: String, more: String = "") = """
            {"schema_version": 1, "item_version": 1, "created_at": 1, "updated_at": 1,
             "name": "$name", $more "data": {$data}}
        """

        fun login(
            name: String,
            user: String,
            more: String = "",
            site: String = "${name.lowercase().replace(" ", ".")}.example"
        ) = item(
            name,
            """"login": {"username": "$user", "password": "tidal-$MARKER-42",
                "uris": [{"uri": "https://$site"}],
                "totp": "JBSWY3DPEHPK3PXP"}""",
            more
        )

        val ITEMS = listOf(
            login(
                "Example Mail",
                "jane@example.com",
                """"favorite": true, "notes": "Backup codes are at home.","""
            ),
            login("Cloud Storage", "jane"),
            login("GitHub", "jane84", """"tags": ["dev", "work"],""", "github.com"),
            login("Garden Forum", "jane.doe"),
            login("Photo Prints", "jane@example.com"),
            item(
                "Northwind Bank",
                """"payment_card": {"cardholder_name": "Jane Doe", "brand": "Visa",
                    "number": "4111 1111 1111 1111", "exp_month": "04", "exp_year": "2030",
                    "security_code": "123"}""",
                """"reprompt": true,"""
            ),
            item(
                "Jane Doe",
                """"identity": {"first_name": "Jane", "last_name": "Doe", "city": "Utrecht",
                    "passport_number": "$MARKER"}"""
            ),
            item("Router at home", """"secure_note": {}""", """"notes": "The label is on the back.",""")
        )
    }
}
