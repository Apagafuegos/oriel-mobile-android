package com.oriel.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.oriel.autofill.Target
import com.oriel.vault.Draft
import com.oriel.vault.Input
import com.oriel.vault.ItemKind
import com.oriel.vault.Site
import com.oriel.vault.VaultState
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.util.UUID
import java.util.regex.Pattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Another app and Android itself, with this app as their password manager. */
@RunWith(AndroidJUnit4::class)
class AutofillTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val parts = EntryPointAccessors.fromApplication(context, TestParts::class.java)
    private val vault = parts.vault()
    private val email = "jane-${UUID.randomUUID().toString().take(6)}@example.com"
    private val shop = "com.oriel.app.test"

    @Before
    fun start() = runBlocking {
        parts.settings().update(Preferences())
        if (vault.state.value !is VaultState.SignedOut) vault.signOut()
        vault.register("http://localhost:8080", email, PASSWORD.toByteArray())
        shell(
            "settings put secure autofill_service ${context.packageName}/com.oriel.app.autofill.OrielAutofillService"
        )
        Unit
    }

    @After
    fun stop() {
        shell("settings delete secure autofill_service")
        shell("settings delete secure credential_service")
        shell("settings delete secure credential_service_primary")
        device.pressHome()
    }

    private fun directory() = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")

    private fun shell(command: String) {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { while (it.read() >= 0) Unit }
    }

    /** Android refuses pictures of the windows of this app. */
    private fun picture(name: String) {
        instrumentation.runOnMainSync {
            for (activity in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(
                Stage.RESUMED
            )) {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        Thread.sleep(PICTURE_DELAY_MS)
        val picture = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(directory() ?: return, "$name.png").outputStream().use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun find(what: BySelector): UiObject2 =
        device.wait(Until.findObject(what), TIMEOUT_MS) ?: missing("$what")

    /** Shows what was there instead. */
    private fun missing(what: String): Nothing {
        picture("failed-autofill")
        directory()?.let { device.dumpWindowHierarchy(File(it, "failed-autofill.xml")) }
        error("no $what")
    }

    private fun named(text: String): UiObject2 = find(By.text(text))

    /** In the list of Android, or in the keyboard, where it is only a description. */
    private fun suggestion(text: String): UiObject2 =
        suggestionWithin(TIMEOUT_MS, text) ?: missing("suggestion $text")

    private fun suggestionWithin(time: Long, text: String): UiObject2? {
        val end = System.currentTimeMillis() + time
        while (System.currentTimeMillis() < end) {
            device.findObject(By.text(text))?.let { return it }
            device.findObject(By.descStartsWith(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    /** The suggestion for the first field of the shop, which is open afterwards. */
    private fun suggestionInShop(text: String): UiObject2 {
        openShop()
        find(By.hint("Email")).click()
        // The keyboard of Google sometimes gets a suggestion and does not draw it.
        suggestionWithin(KEYBOARD_MS, text)?.let { return it }
        openShop()
        find(By.hint("Email")).click()
        return suggestion(text)
    }

    private fun openShop(isNew: Boolean = false) {
        // The keyboard loses suggestions when it goes from one window of the shop to the next.
        device.pressHome()
        device.wait(Until.gone(By.pkg(shop)), TIMEOUT_MS)
        context.startActivity(
            Intent().setClassName(shop, "com.oriel.shop.ShopActivity").putExtra("new", isNew)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        find(By.hint("Email"))
    }

    private fun addLogin(vararg addresses: String) = runBlocking {
        val login = Draft.new(ItemKind.LOGIN)
        login.name = "Tidepool"
        login[Input.Username] = "jane@tidepool.example"
        login[Input.Password] = "old-tidal-pass"
        login.sites = addresses.map(::Site)
        vault.save(login, isConfirmed = false)
    }

    private fun passwordOf(id: String) = runBlocking { vault.draft(id, isConfirmed = false)[Input.Password] }

    private fun unlock() {
        named("Unlock Oriel")
        // Not one of the app behind it, which is still there while this opens.
        val field = find(By.clazz("android.widget.EditText").pkg(context.packageName))
        picture("autofill-unlock")
        field.text = PASSWORD
        named("Unlock").click()
    }

    @Test
    fun fillsAndSavesInAnotherApp() {
        val id = addLogin("androidapp://$shop")
        vault.lock()

        // Locked, and nobody has used this login in the app yet.
        val unlock = suggestionInShop("Unlock Oriel")
        picture("autofill-locked")
        unlock.click()
        unlock()
        named("Tidepool")
        picture("autofill-choose")
        named("Tidepool").click()
        find(By.text("Use your Tidepool login in Tidepool Shop?"))
        picture("autofill-new-app")
        named("Fill").click()
        find(By.text("jane@tidepool.example"))
        named("Sign in").click()
        named("Hello jane@tidepool.example old-tidal-pass")

        // Now it is known, and goes in at once. The changed password is saved after a question.
        val known = suggestionInShop("Tidepool")
        picture("autofill-open")
        known.click()
        find(By.text("jane@tidepool.example"))
        find(By.clazz("android.widget.EditText").pkg(shop).focused(false)).text = "new-tidal-pass"
        named("Sign in").click()
        val save = find(By.res("android:id/autofill_save_yes"))
        picture("autofill-save")
        save.click()
        waitUntil { passwordOf(id) == "new-tidal-pass" }
        assertEquals(1, vault.items.value.size)

        // Locked again, it is unlocked for saving.
        vault.lock()
        // Before this, Android has not asked what to save.
        suggestionInShop("Unlock Oriel")
        find(By.hint("Email")).text = "max@tidepool.example"
        find(By.hint("Password")).text = "max-tidal-pass"
        named("Sign in").click()
        find(By.res("android:id/autofill_save_yes")).click()
        unlock()
        waitUntil { vault.items.value.size == 2 }
        val new = vault.items.value.single { it.id != id }
        assertEquals("Tidepool Shop" to "max@tidepool.example", new.name to new.subtitle)
        assertEquals("max-tidal-pass", passwordOf(new.id))
    }

    @Test
    fun makesAPasswordForANewAccount() {
        openShop(isNew = true)
        // As people do it. Android asks once, so the answer for this field must have the password, too.
        find(By.hint("Email")).click()
        Thread.sleep(PICTURE_DELAY_MS)
        find(By.hint("Email")).text = "jane@tidepool.example"
        find(By.hint("New password")).click()
        suggestion("Generate a password").click()
        named("Use this password")
        picture("autofill-generate")
        named("Use this password").click()
        device.wait(Until.gone(By.text("Use this password")), TIMEOUT_MS)
        // It is already kept, also if Android never asks.
        waitUntil { vault.items.value.size == 1 }
        val made = vault.items.value.single()
        assertEquals(20, passwordOf(made.id).length)
        named("Sign up").click()
        find(By.res("android:id/autofill_save_yes")).click()
        waitUntil { vault.items.value.single().subtitle == "jane@tidepool.example" }
        assertEquals(made.id, vault.items.value.single().id)
    }

    @Test
    fun makesAndUsesAPasskey() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        val service = "${context.packageName}/com.oriel.app.passkeys.OrielCredentialService"
        shell("settings put secure credential_service $service")
        shell("settings put secure credential_service_primary $service")
        val app = checkNotNull(parts.callers().appOf(context.packageName))
        assertTrue(
            parts.callers().targetOf(context.packageName, "tidepool.example", "https") is Target.Native
        )
        // The website that says that this app is its own.
        parts.callers().readWebsite = { address ->
            """[{"relation": ["delegate_permission/common.get_login_creds"], "target":
                {"namespace": "android_app", "package_name": "${app.packageName}",
                 "sha256_cert_fingerprints": ["${app.certificates.single()}"]}}]"""
                .takeIf { address.startsWith("https://tidepool.example/") }
        }
        val id = addLogin("https://tidepool.example")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: Activity
            scenario.onActivity { activity = it }
            val credentials = CredentialManager.create(activity)
            val made = runBlocking {
                val making = async(Dispatchers.Main) {
                    credentials.createCredential(activity, CreatePublicKeyCredentialRequest(CREATE))
                }
                Thread.sleep(PICTURE_DELAY_MS)
                picture("passkey-create")
                find(By.text(GO_ON)).click()
                making.await() as CreatePublicKeyCredentialResponse
            }
            val credentialId = JSONObject(made.registrationResponseJson).getString("id")
            val passkey = runBlocking { vault.passkeys("tidepool.example", emptyList()) }.single()
            // It went into the login that was there.
            assertEquals(credentialId to id, passkey.credentialId to passkey.itemId)

            vault.lock()
            // The list of Android does not come back while it is still closing.
            device.waitForIdle()
            Thread.sleep(PICTURE_DELAY_MS)
            val used = runBlocking {
                val using = async(Dispatchers.Main) {
                    credentials.getCredential(
                        activity,
                        GetCredentialRequest(listOf(GetPublicKeyCredentialOption(GET)))
                    )
                }
                Thread.sleep(PICTURE_DELAY_MS)
                picture("passkey-locked")
                named("Unlock Oriel").click()
                unlock()
                find(By.textContains("jane@tidepool.example"))
                picture("passkey-use")
                device.findObject(By.text(GO_ON))?.click()
                    ?: find(By.textContains("jane@tidepool.example")).click()
                using.await().credential as PublicKeyCredential
            }
            val answer = JSONObject(used.authenticationResponseJson)
            assertEquals(credentialId, answer.getString("id"))
            assertEquals("AQID", answer.getJSONObject("response").getString("userHandle"))
        }
    }

    private fun waitUntil(isTrue: () -> Boolean) {
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (!isTrue()) {
            check(System.currentTimeMillis() < end) { "took too long" }
            Thread.sleep(POLL_MS)
        }
    }

    private companion object {
        const val PASSWORD = "crumpled-otter-violin-77"
        const val TIMEOUT_MS = 30_000L
        const val KEYBOARD_MS = 10_000L
        const val POLL_MS = 250L
        const val PICTURE_DELAY_MS = 2_000L

        /** The button in the lists of Android, whose name changes from version to version. */
        val GO_ON: Pattern = Pattern.compile("Continue|Create|Save|Sign in|Sign-in|Next")

        const val CREATE = """{"rp": {"id": "tidepool.example", "name": "Tidepool"},
            "user": {"id": "AQID", "name": "jane@tidepool.example", "displayName": "Jane"},
            "challenge": "Y2hhbGxlbmdl", "pubKeyCredParams": [{"type": "public-key", "alg": -7}],
            "timeout": 60000, "attestation": "none", "excludeCredentials": [],
            "authenticatorSelection": {"residentKey": "required", "userVerification": "discouraged"}}"""
        const val GET = """{"rpId": "tidepool.example", "challenge": "Y2hhbGxlbmdl",
            "allowCredentials": [], "userVerification": "discouraged"}"""
    }
}
