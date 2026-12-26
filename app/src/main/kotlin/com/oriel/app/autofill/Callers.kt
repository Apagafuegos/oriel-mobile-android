package com.oriel.app.autofill

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import androidx.annotation.VisibleForTesting
import com.oriel.autofill.App
import com.oriel.autofill.AssetLinks
import com.oriel.autofill.Browsers
import com.oriel.autofill.Target
import com.oriel.vault.ListedItem
import com.oriel.vault.VaultGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** The apps and websites that ask for something, and which logins belong to them. */
@Singleton
class Callers @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val linked: LinkedApps
) {
    /** Those that are believed about the website they show. `scripts/browsers.sh` updates the list. */
    val browserList: String by lazy { context.assets.open("browsers.json").bufferedReader().readText() }
    private val browsers by lazy { Browsers(browserList) }

    @VisibleForTesting
    var readWebsite: suspend (address: String) -> String? = Website()::read
    private val assetLinks = AssetLinks({ readWebsite(it) }, System::currentTimeMillis)

    /** `null` if the system does not show it to us. */
    fun appOf(packageName: String): App? = try {
        val signing = context.packageManager
            .getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        signing?.apkContentsSigners?.map(::fingerprint)?.toSet()?.takeIf { it.isNotEmpty() }
            ?.let { App(packageName, it) }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun fingerprint(signature: Signature) =
        MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            .joinToString(":") { "%02X".format(it) }

    fun targetOf(packageName: String, webDomain: String?, webScheme: String?): Target? =
        appOf(packageName)?.let { browsers.targetOf(it, webDomain, webScheme) }

    /** How the user knows it. */
    fun nameOf(target: Target): String = when (target) {
        is Target.Site -> target.host.removePrefix("www.")
        is Target.Native -> nameOf(target.app)
    }

    private fun nameOf(app: App) = nameOfPackage(app.packageName)

    /** Of a target, as [LinkedApps.keyOf] writes it. */
    fun nameOfKey(key: String) =
        if (key.startsWith(APP)) nameOfPackage(key.removePrefix(APP)) else key.removePrefix("www.")

    private fun nameOfPackage(name: String): String = try {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(name, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        name
    }

    /** Whether the website says that this app may use its logins. */
    suspend fun connects(host: String, app: App) =
        withContext(Dispatchers.IO) { assetLinks.connects(host, app) }

    /** The logins that can be offered to the target without a warning. */
    suspend fun loginsOf(target: Target): List<ListedItem> = when (target) {
        is Target.Site -> vault.matches(target.origin).filter { !it.isDowngrade }.map { it.item }

        is Target.Native -> {
            val chosen = linked.itemsOf(target.app)
            vault.items.value.filter { it.id in chosen } + loginsOfHosts(target.app)
        }
    }.distinctBy { it.id }

    /** Asks only websites that have a login in the vault. */
    private suspend fun loginsOfHosts(app: App) = coroutineScope {
        hostsNamedBy(app).map { host ->
            async {
                val logins = vault.matches("https://$host")
                if (logins.isNotEmpty() && connects(host, app)) logins.map { it.item } else emptyList()
            }
        }.awaitAll().flatten()
    }

    /** Also those that nobody has confirmed. Before one of them is filled, the user is asked. */
    suspend fun guessesFor(target: Target): List<ListedItem> = when (target) {
        is Target.Site -> vault.matches(target.origin)

        is Target.Native ->
            (
                hostsNamedBy(target.app).map {
                    "https://$it"
                } + addressOf(target.app)
                ).flatMap { vault.matches(it) }
    }.map { it.item }.distinctBy { it.id }

    private fun hostsNamedBy(app: App): List<String> {
        val named = statementsOf(app)?.let(AssetLinks::hostsInStatements).orEmpty()
        return (named + AssetLinks.hostsIn(app.packageName)).distinct().take(MAX_HOSTS)
    }

    /** What the app itself says about its websites. */
    private fun statementsOf(app: App): String? = try {
        val manager = context.packageManager
        val info = manager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        val id = info.metaData?.getInt("asset_statements") ?: 0
        if (id == 0) null else manager.getResourcesForApplication(info).getString(id)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: android.content.res.Resources.NotFoundException) {
        null
    }

    companion object {
        private const val MAX_HOSTS = 6

        private const val APP = "androidapp://"

        fun addressOf(app: App) = APP + app.packageName
    }
}
