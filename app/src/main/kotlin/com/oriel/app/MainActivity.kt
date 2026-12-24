package com.oriel.app

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oriel.app.ui.OrielApp
import com.oriel.app.ui.OrielTheme
import com.oriel.vault.VaultGateway
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var vault: VaultGateway

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true)
        // The top of every screen is slate.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            OrielTheme {
                // Not only while the screen is on: what is locked has to be gone at once.
                val state by vault.state.collectAsStateWithLifecycle(
                    minActiveState = Lifecycle.State.CREATED
                )
                OrielApp(state)
            }
        }
        // Touches that went through a window of another app do not count.
        findViewById<View>(android.R.id.content).filterTouchesWhenObscured = true
    }
}
