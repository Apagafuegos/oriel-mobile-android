package com.oriel.app.autofill

import android.app.PendingIntent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.ui.Logos
import com.oriel.app.ui.Oriel
import com.oriel.app.ui.OrielTheme
import com.oriel.app.ui.UnlockScreen
import com.oriel.vault.VaultGateway
import com.oriel.vault.VaultState
import javax.inject.Inject

/** Nobody else sees what the window shows, or gets touches through it. */
fun FragmentActivity.protect() {
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true)
    // The top of every screen is slate.
    enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
}

/** A window over another app, that answers it and is gone again. Unlocks the vault first. */
abstract class QuickActivity : FragmentActivity() {
    @Inject lateinit var vault: VaultGateway

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Until there is an answer.
        setResult(RESULT_CANCELED)
        protect()
        setContent {
            OrielTheme(hasGround = false) {
                Logos.Load()
                val state by vault.state.collectAsStateWithLifecycle(
                    minActiveState = Lifecycle.State.CREATED
                )
                when (val it = state) {
                    is VaultState.SignedOut -> LaunchedEffect(Unit) { finish() }

                    // Its text is for the slate, and the window itself has no ground.
                    is VaultState.Locked -> Box(
                        Modifier
                            .fillMaxSize()
                            .background(Oriel.colors.railBase)
                    ) { UnlockScreen(it, canSignOut = false) }

                    is VaultState.Unlocked -> Content()
                }
            }
        }
        // Touches that went through a window of another app do not count.
        findViewById<View>(android.R.id.content).filterTouchesWhenObscured = true
    }

    /** Once the vault is open. */
    @Composable
    protected abstract fun Content()
}

/** Every intent is for one answer. */
const val ONE_USE = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
