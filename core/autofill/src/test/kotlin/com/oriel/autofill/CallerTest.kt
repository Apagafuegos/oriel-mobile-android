package com.oriel.autofill

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallerTest {
    private val browser = App("org.browser", setOf("AA:01"))
    private val browsers = Browsers(
        """{"apps": [{"type": "android", "info": {"package_name": "org.browser", "signatures": [
            {"build": "release", "cert_fingerprint_sha256": "aa:01"},
            {"build": "userdebug", "cert_fingerprint_sha256": "BB:02"}]}}]}"""
    )
    private val bank = App("com.bank.app", setOf("CC:03"))
    private val links = """[{"relation": ["delegate_permission/common.get_login_creds"], "target":
        {"namespace": "android_app", "package_name": "com.bank.app", "sha256_cert_fingerprints": ["cc:03"]}}]"""

    @Test
    fun believesOnlyKnownBrowsers() {
        assertEquals(
            Target.Site("https", "bank.com"),
            browsers.targetOf(browser, "Bank.com", "https")
        )
        // Without a word about encryption, there may be none.
        assertEquals(Target.Site("http", "bank.com"), browsers.targetOf(browser, "bank.com", null))
        assertEquals(Target.Native(browser), browsers.targetOf(browser, null, null))
        assertEquals(Target.Native(bank), browsers.targetOf(bank, "bank.com", "https"))
        for (certificate in listOf("DD:04", "BB:02")) {
            val copy = browser.copy(certificates = setOf(certificate))
            assertEquals(Target.Native(copy), browsers.targetOf(copy, "bank.com", "https"))
        }
        val both = browser.copy(certificates = setOf("AA:01", "DD:04"))
        assertFalse(browsers.trusts(both))
    }

    @Test
    fun asksTheWebsiteAboutAnApp() = runBlocking {
        val asked = mutableListOf<String>()
        var now = 0L
        var answer: String? = links
        val assets = AssetLinks({
            asked += it
            answer
        }, { now })
        assertTrue(assets.connects("bank.com", bank))
        assertFalse(assets.connects("bank.com", bank.copy(certificates = setOf("DD:04"))))
        assertFalse(assets.connects("bank.com", bank.copy(packageName = "com.bank.copy")))
        assertFalse(assets.connects("bank.com", bank.copy(certificates = emptySet())))
        assertEquals(listOf("https://bank.com/.well-known/assetlinks.json"), asked)

        answer = null
        now += 25 * 60 * 60 * 1000L
        assertFalse(assets.connects("bank.com", bank))
        answer = links
        assertFalse("too early to ask again", assets.connects("bank.com", bank))
        now += 61 * 60 * 1000L
        assertTrue(assets.connects("bank.com", bank))
        assertEquals(3, asked.size)
    }

    @Test
    fun anotherPermissionOrNonsenseIsNotEnough() = runBlocking {
        for (answer in listOf(links.replace("get_login_creds", "handle_all_urls"), "[]", "{", "[1]")) {
            assertFalse(AssetLinks({ answer }, { 0 }).connects("bank.com", bank))
        }
        val elsewhere = AssetLinks(
            { if ("well-known" in it) """[{"include": "https://links.bank.com/a.json"}]""" else links },
            { 0 }
        )
        assertTrue(elsewhere.connects("bank.com", bank))
    }

    @Test
    fun guessesWhereAnAppBelongs() {
        assertEquals(listOf("twitter.com", "android.twitter.com"), AssetLinks.hostsIn("com.twitter.android"))
        assertEquals(listOf("co.uk", "bbc.co.uk"), AssetLinks.hostsIn("uk.co.bbc"))
        val statements = """[{"target": {"namespace": "web", "site": "https://Login.bank.com/x"}}]"""
        assertEquals(listOf("login.bank.com"), AssetLinks.hostsInStatements(statements))
        assertTrue(AssetLinks.hostsInStatements("nonsense").isEmpty())
    }
}
