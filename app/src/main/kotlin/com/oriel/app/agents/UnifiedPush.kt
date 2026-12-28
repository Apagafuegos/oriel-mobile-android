package com.oriel.app.agents

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lets an app that the user has for this, such as ntfy, wake this one up. Only for those who want it:
 * the connection of this app needs nobody else. See https://unifiedpush.org/spec/android.
 */
@Singleton
class UnifiedPush @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val stored = context.getSharedPreferences("unifiedpush", Context.MODE_PRIVATE)

    /** An app on this phone that can do it. `null` if there is none. */
    fun distributor(): String? = context.packageManager
        .queryBroadcastReceivers(Intent(REGISTER), 0)
        .firstOrNull()?.activityInfo?.packageName

    /** Where to send what wakes this phone. `null` until the other app has said it. */
    val address get() = stored.getString(ADDRESS, null)

    fun turnOn(): Boolean {
        val distributor = distributor() ?: return false
        val token = ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes)
            .let(Base64.getUrlEncoder().withoutPadding()::encodeToString)
        stored.edit {
            clear()
            putString(DISTRIBUTOR, distributor)
            putString(TOKEN, token)
        }
        // Tells the other app who asks. It opens nothing.
        val sender = PendingIntent.getBroadcast(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        send(REGISTER) {
            putExtra("application", context.packageName)
            putExtra("pi", sender)
        }
        return true
    }

    fun turnOff() {
        send(UNREGISTER) {}
        stored.edit { clear() }
    }

    private fun send(action: String, more: Intent.() -> Unit) {
        val distributor = stored.getString(DISTRIBUTOR, null) ?: return
        val intent = Intent(action).setPackage(distributor).putExtra(TOKEN, stored.getString(TOKEN, null))
        context.sendBroadcast(intent.apply(more))
    }

    /** Every app can send this, but only the right one knows the token. */
    fun isMine(intent: Intent): Boolean {
        val token = stored.getString(TOKEN, null) ?: return false
        return intent.getStringExtra(TOKEN) == token
    }

    fun moved(address: String?) = stored.edit { putString(ADDRESS, address) }

    companion object {
        const val REGISTER = "org.unifiedpush.android.distributor.REGISTER"
        private const val UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
        const val MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
        const val NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
        const val UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
        private const val TOKEN = "token"
        private const val DISTRIBUTOR = "distributor"
        private const val ADDRESS = "endpoint"
        private const val TOKEN_BYTES = 32
    }
}

@AndroidEntryPoint
class PushReceiver : BroadcastReceiver() {
    @Inject lateinit var push: UnifiedPush

    @Inject lateinit var agents: Agents

    override fun onReceive(context: Context, intent: Intent) {
        if (!push.isMine(intent)) return
        when (intent.action) {
            // What it says does not matter. The phone looks for itself.
            UnifiedPush.MESSAGE -> agents.resume()

            UnifiedPush.NEW_ENDPOINT -> push.moved(intent.getStringExtra("endpoint"))

            UnifiedPush.UNREGISTERED -> push.moved(null)
        }
    }
}
