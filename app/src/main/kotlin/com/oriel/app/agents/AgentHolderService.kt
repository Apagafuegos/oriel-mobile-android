package com.oriel.app.agents

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.ServiceCompat
import com.oriel.agents.AgentHolder
import com.oriel.agents.Link
import com.oriel.agents.Notice
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the app running while it answers agents, with one quiet notification. Only there if the user
 * has turned it on. The work itself is in [AgentHolder].
 */
@AndroidEntryPoint
class AgentHolderService : Service() {
    @Inject lateinit var agents: Agents

    @Inject lateinit var holder: AgentHolder

    @Inject lateinit var notices: AgentNotices

    @Inject lateinit var networks: Networks

    @Inject lateinit var waker: Waker

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isServing = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The system wants to see the notification, whatever comes next.
        showNotice(currentNotice())
        if (intent?.action == STOP) agents.stop()
        if (!agents.isOn) {
            end()
            return START_NOT_STICKY
        }
        if (!isServing) serve()
        return START_STICKY
    }

    private fun serve() {
        isServing = true
        networks.watch(holder::onNetwork)
        holder.turnOn()
        scope.launch { agents.wishes.collect { if (!it) end() } }
        scope.launch {
            holder.state.map { Notice.of(it.link, it.serving) }.distinctUntilChanged().collect {
                if (agents.isOn) showNotice(it)
            }
        }
        scope.launch { holder.state.map { it.asks }.distinctUntilChanged().collect(notices::show) }
        scope.launch {
            holder.state.map { it.link to it.wakeIn }.distinctUntilChanged().collect { (link, wakeIn) ->
                if (link is Link.Connecting) waker.stayAwake()
                waker.wakeIn(wakeIn)
            }
        }
        scope.launch {
            // Again with everything that a machine does.
            holder.state.collect { if (it.serving != null) waker.stayAwake() }
        }
    }

    private fun currentNotice() = holder.state.value.let { Notice.of(it.link, it.serving) }

    // Versions of Android that do not know the type get none.
    @SuppressLint("InlinedApi")
    private fun showNotice(notice: Notice) = ServiceCompat.startForeground(
        this,
        AgentNotices.SERVICE_ID,
        notices.ofService(notice),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
    )

    private fun end() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        networks.ignore()
        waker.wakeIn(null)
        if (isServing) holder.turnOff()
        notices.show(emptyList())
        super.onDestroy()
    }

    companion object {
        private const val STOP = "stop"

        fun intent(context: Context) = Intent(context, AgentHolderService::class.java)

        fun stopIntent(context: Context) = intent(context).setAction(STOP)
    }
}
