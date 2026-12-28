package com.oriel.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.oriel.agents.AgentHolder
import com.oriel.app.Settings
import com.oriel.app.agents.AgentNotices
import com.oriel.app.agents.Agents
import com.oriel.app.agents.UnifiedPush
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class AgentsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val holder: AgentHolder,
    private val agents: Agents,
    private val settings: Settings,
    private val notices: AgentNotices,
    private val push: UnifiedPush
) : ViewModel() {
    /** What the phone lets this app do. Only the user can change it. */
    data class Phone(
        val isUnrestricted: Boolean = false,
        val showsNotices: Boolean = false,
        /** Whether there is an app that can wake this one up. */
        val hasDistributor: Boolean = false
    )

    val state = holder.state
    val preferences = settings.current
    private val mutablePhone = MutableStateFlow(Phone())
    val phone = mutablePhone.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            mutablePhone.value = withContext(Dispatchers.IO) {
                Phone(
                    isUnrestricted = context.getSystemService(PowerManager::class.java)
                        .isIgnoringBatteryOptimizations(context.packageName),
                    showsNotices = notices.areAllowed,
                    hasDistributor = push.distributor() != null
                )
            }
            holder.load()
        }
    }

    fun turn(isOn: Boolean) = if (isOn) agents.turnOn() else agents.turnOff()

    fun stop() = agents.stop()

    fun togglePush() {
        val isOn = !settings.current.value.usesUnifiedPush
        if (!isOn) push.turnOff()
        val next = settings.current.value.copy(usesUnifiedPush = isOn && push.turnOn())
        settings.update(next)
    }

    fun end(grantId: String) = work { holder.end(grantId) }

    fun remove(machineId: String) = work { holder.remove(machineId) }

    private fun work(block: suspend () -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.IO) { block() } }
    }

    companion object {
        /** One question of the phone, or its list if the answer was yes before. */
        @SuppressLint("BatteryLife")
        fun batterySettings(context: Context, isUnrestricted: Boolean) = if (isUnrestricted) {
            Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
        }

        fun noticeSettings(context: Context): Intent =
            Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName)
    }
}
