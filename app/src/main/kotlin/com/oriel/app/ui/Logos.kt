package com.oriel.app.ui

import android.content.res.AssetManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The logos of websites. They come with the app, because asking for them would tell somebody which
 * sites are in the vault. `scripts/logos.py` makes the file.
 */
object Logos {
    /** On a square of [SIZE]. Without an outline, only the color is known. */
    class Logo(val color: Color, private val outline: String) {
        val path: Path? by lazy {
            if (outline.isEmpty()) null else PathParser().parsePathString(outline).toPath()
        }
    }

    const val SIZE = 24f

    private var byDomain by mutableStateOf<Map<String, Logo>?>(null)

    val isReady get() = byDomain != null

    @Composable
    fun Load() {
        val assets = LocalContext.current.assets
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { loadNow(assets) }
        }
    }

    /** Not on the main thread. */
    @Synchronized
    fun loadNow(assets: AssetManager) {
        if (byDomain == null) byDomain = read(assets)
    }

    fun read(assets: AssetManager): Map<String, Logo> = buildMap {
        assets.open("logos.tsv").bufferedReader().forEachLine { line ->
            val (domains, color, outline) = line.split('\t')
            val logo = Logo(Color(OPAQUE or color.toLong(HEX)), outline)
            for (domain in domains.split(',')) put(domain, logo)
        }
    }

    /** Only for a domain that belongs to the brand, so that a false site never gets its logo. */
    fun of(addresses: List<String>): Logo? {
        val known = byDomain ?: return null
        return addresses.firstNotNullOfOrNull { address ->
            domainsOf(hostOf(address)).firstNotNullOfOrNull(known::get)
        }
    }

    /** `a.b.example`, `b.example` */
    internal fun domainsOf(host: String?): Sequence<String> =
        generateSequence(host?.lowercase()) { it.substringAfter('.', "") }.takeWhile { '.' in it }

    /** Of a web address, also without its scheme. */
    fun hostOf(address: String): String? = try {
        val whole = if ("://" in address) address else "https://$address"
        URI(whole).takeIf { it.scheme == "https" || it.scheme == "http" }?.host
    } catch (_: URISyntaxException) {
        null
    }

    private const val HEX = 16
    private const val OPAQUE = 0xFF000000L
}
