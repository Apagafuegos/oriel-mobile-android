package com.oriel.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Locks the vault when the user is away, and brings it up to date when they are back. */
@Singleton
class AutoLock @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val vault: VaultGateway,
    private val settings: Settings,
    private val scope: CoroutineScope
) : DefaultLifecycleObserver {
    /** `SystemClock.elapsedRealtime`, which nobody can turn back. */
    private var leftAt: Long? = null
    private var timer: Job? = null

    fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (settings.current.value.lockWithScreen) vault.lock()
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        scope.launch {
            vault.state.map { it is VaultState.Unlocked }.distinctUntilChanged().collect { isOpen ->
                if (isOpen) scope.launch { vault.sync() }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        leftAt = SystemClock.elapsedRealtime()
        val lockAfter = settings.current.value.lockAfter.toMillis()
        timer = scope.launch {
            delay(lockAfter)
            vault.lock()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        timer?.cancel()
        if (leftAt == null) return
        if (!lockIfLate()) scope.launch { vault.sync() }
        leftAt = null
    }

    /** The system may have stopped the timer together with the app. */
    fun lockIfLate(): Boolean {
        val left = leftAt ?: return false
        val isLate = SystemClock.elapsedRealtime() - left >= settings.current.value.lockAfter.toMillis()
        if (isLate) vault.lock()
        return isLate
    }
}
