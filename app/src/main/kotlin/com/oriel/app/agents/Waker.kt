package com.oriel.app.agents

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import com.oriel.agents.AgentHolder
import com.oriel.vault.Relay
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wakes the phone for the connection, as seldom as possible. What arrives wakes it by itself, but while
 * it sleeps, nothing notices that the connection is gone or that it is time to try again.
 */
@Singleton
class Waker @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oriel:agents")
        .apply { setReferenceCounted(false) }

    /** `null` for never. */
    fun wakeIn(millis: Long?) {
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, WakeReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        if (millis == null) return alarms.cancel(intent)
        alarms.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + millis,
            intent
        )
    }

    /** Long enough to connect, or to see that the connection is still there. */
    fun stayAwake() = lock.acquire(AWAKE_MS)

    private companion object {
        val AWAKE_MS = Relay.PING.toMillis() + 5000
    }
}

@AndroidEntryPoint
class WakeReceiver : BroadcastReceiver() {
    @Inject lateinit var waker: Waker

    @Inject lateinit var holder: AgentHolder

    override fun onReceive(context: Context, intent: Intent) {
        waker.stayAwake()
        holder.wake()
        waker.wakeIn(holder.state.value.wakeIn)
    }
}

/** Goes on after the phone was turned off or the app was updated. The vault is locked then. */
@AndroidEntryPoint
class ReturnReceiver : BroadcastReceiver() {
    @Inject lateinit var agents: Agents

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            agents.resume()
        }
    }
}
