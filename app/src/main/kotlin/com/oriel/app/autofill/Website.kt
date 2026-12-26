package com.oriel.app.autofill

import java.io.IOException
import java.security.KeyStore
import java.time.Duration
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request

/** Reads what a website says about its apps. Sends it nothing about the user. */
class Website {
    private val client by lazy {
        val trust = ofTheSystem()
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trust)
            // The answer has to come from the website itself.
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(Duration.ofSeconds(2))
            .build()
    }

    /** Without the certificates that somebody has added to this phone. */
    private fun ofTheSystem(): X509TrustManager {
        val all = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val system = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        for (name in all.aliases()) {
            if (name.startsWith("system:")) system.setCertificateEntry(name, all.getCertificate(name))
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(system)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
    }

    suspend fun read(address: String): String? = runInterruptible(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(address).header("accept", "application/json").build()
            client.newCall(request).execute().use { answer ->
                if (!answer.isSuccessful) return@use null
                val source = answer.body.source()
                // `true` if there is more than anybody needs.
                if (source.request(MAX_BYTES)) null else source.readUtf8()
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        const val MAX_BYTES = 512L * 1024
    }
}
