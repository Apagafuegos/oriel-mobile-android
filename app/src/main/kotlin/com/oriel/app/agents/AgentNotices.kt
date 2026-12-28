package com.oriel.app.agents

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.oriel.agents.Ask
import com.oriel.agents.Notice
import com.oriel.app.MainActivity
import com.oriel.app.R
import com.oriel.design.R as D
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Notifications about agents. They say what [Notice] has, which is never a login. */
@Singleton
class AgentNotices @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)
    private var shown = emptySet<String>()

    val areAllowed get() = manager.areNotificationsEnabled()

    private fun makeChannels() = manager.createNotificationChannelsCompat(
        listOf(
            NotificationChannelCompat.Builder(SERVICE, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.agents))
                .setShowBadge(false)
                .build(),
            NotificationChannelCompat.Builder(ASKS, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.agents_waiting))
                .build()
        )
    )

    /** The quiet one that stays. */
    fun ofService(notice: Notice): Notification {
        makeChannels()
        val open = Intent(context, MainActivity::class.java)
        val stop = PendingIntent.getService(
            context,
            0,
            AgentHolderService.stopIntent(context),
            PendingIntent.FLAG_IMMUTABLE
        )
        return builder(SERVICE, notice)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .addAction(D.drawable.oriel_ic_action_stop_agent, context.getString(R.string.agents_stop), stop)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .build()
    }

    /** One for each question, until it is answered. */
    @SuppressLint("MissingPermission")
    fun show(asks: List<Ask>) {
        val open = asks.map { it.id }.toSet()
        for (id in shown - open) manager.cancel(id, ASK_ID)
        val new = asks.filter { it.id !in shown }
        shown = open
        if (new.isEmpty() || !areAllowed) return
        makeChannels()
        for (ask in new) manager.notify(ask.id, ASK_ID, of(Notice.of(ask)))
    }

    private fun of(notice: Notice.Asking) = builder(ASKS, notice)
        .setContentIntent(ApprovalActivity.pending(context, notice.askId))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .build()

    private fun builder(channel: String, notice: Notice) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(D.drawable.oriel_ic_state_agent_active)
        .setContentTitle(context.textOf(notice))
        // The lock screen only shows that there is something.
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    companion object {
        const val SERVICE_ID = 1
        private const val ASK_ID = 2
        private const val SERVICE = "agents"
        private const val ASKS = "agents-ask"
    }
}

fun Context.textOf(notice: Notice): String = when (notice) {
    Notice.Ready -> getString(R.string.agents_ready)
    Notice.Connecting -> getString(R.string.agents_connecting)
    is Notice.Serving -> getString(R.string.agents_serving, notice.machine)
    is Notice.Asking -> getString(D.string.oriel_agent_request_title, notice.machine)
}
