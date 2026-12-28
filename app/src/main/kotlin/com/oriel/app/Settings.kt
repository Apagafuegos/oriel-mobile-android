package com.oriel.app

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Preferences(
    val lockAfterMinutes: Int = 5,
    val lockWithScreen: Boolean = false,
    /** 0 is never. */
    val clearClipboardSeconds: Int = 30,
    /** The user does not want to be asked about autofill any more. */
    val hidesSetup: Boolean = false,
    /** Answers agents while no computer of the user is on. */
    val servesAgents: Boolean = false,
    /** Another app of the user wakes this one for them. */
    val usesUnifiedPush: Boolean = false
) {
    val lockAfter: Duration get() = Duration.ofMinutes(lockAfterMinutes.toLong())
    val clearClipboard: Duration?
        get() = clearClipboardSeconds.takeIf { it > 0 }?.let { Duration.ofSeconds(it.toLong()) }

    companion object {
        val LOCK_CHOICES = listOf(0, 1, 5, 15, 60)
        val CLIPBOARD_CHOICES = listOf(15, 30, 60, 0)
    }
}

/** How this phone behaves. Has nothing of the vault. */
@Singleton
class Settings @Inject constructor(@ApplicationContext context: Context) {
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(
        Preferences().let {
            Preferences(
                lockAfterMinutes = stored.getInt("lockAfterMinutes", it.lockAfterMinutes),
                lockWithScreen = stored.getBoolean("lockWithScreen", it.lockWithScreen),
                clearClipboardSeconds = stored.getInt("clearClipboardSeconds", it.clearClipboardSeconds),
                hidesSetup = stored.getBoolean("hidesSetup", it.hidesSetup),
                servesAgents = stored.getBoolean("servesAgents", it.servesAgents),
                usesUnifiedPush = stored.getBoolean("usesUnifiedPush", it.usesUnifiedPush)
            )
        }
    )
    val current = mutable.asStateFlow()

    fun update(next: Preferences) {
        mutable.value = next
        stored.edit {
            putInt("lockAfterMinutes", next.lockAfterMinutes)
            putBoolean("lockWithScreen", next.lockWithScreen)
            putInt("clearClipboardSeconds", next.clearClipboardSeconds)
            putBoolean("hidesSetup", next.hidesSetup)
            putBoolean("servesAgents", next.servesAgents)
            putBoolean("usesUnifiedPush", next.usesUnifiedPush)
        }
    }
}
