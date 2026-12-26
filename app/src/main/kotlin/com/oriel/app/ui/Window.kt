package com.oriel.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.oriel.vault.VaultState

/** Where the middle pane of the logo is, which opens onto the vault. */
class OrielWindow {
    var pane by mutableStateOf<Rect?>(null)
}

private val LocalWindow = staticCompositionLocalOf { OrielWindow() }

// The logo, in units of `logo.xml` from its own corner.
private const val WIDTH = 23f
private const val HEIGHT = 18.4f
private val PANE = Rect(8f, 0f, 15f, HEIGHT)
private const val SIDE_TOP = 0.6f
private const val SIDE_CUT = 4.5f
private const val SIDE_WIDTH = 6.5f
private const val GAP = 1.5f

/** The logo without its ground. It opens when the vault does. */
@Composable
fun WindowMark(
    width: Dp,
    modifier: Modifier = Modifier,
    /** This is the one that opens. */
    isDoor: Boolean = false
) {
    val window = LocalWindow.current
    val colors = Oriel.colors
    Canvas(
        modifier
            .width(width)
            .aspectRatio(WIDTH / HEIGHT)
            .onGloballyPositioned {
                if (!isDoor) return@onGloballyPositioned
                val all = it.boundsInRoot()
                val unit = all.width / WIDTH
                window.pane = Rect(PANE.topLeft * unit, PANE.size * unit).translate(all.topLeft)
            }
    ) {
        val unit = size.width / WIDTH
        val pane = Rect(PANE.topLeft * unit, PANE.size * unit)
        sides(pane, unit, colors.brandPane)
        drawRect(colors.brandLight, pane.topLeft, pane.size)
    }
}

/** The two side panes next to the middle one. They get as high as it is. */
private fun DrawScope.sides(pane: Rect, unit: Float, color: Color) {
    val stretch = pane.height / PANE.height
    for (direction in listOf(-1f, 1f)) {
        val near = (if (direction < 0) pane.left else pane.right) + direction * GAP * unit
        val far = near + direction * SIDE_WIDTH * unit
        val side = Path().apply {
            moveTo(near, pane.top + SIDE_TOP * stretch)
            lineTo(far, pane.top + SIDE_CUT * stretch)
            lineTo(far, pane.bottom - SIDE_CUT * stretch)
            lineTo(near, pane.bottom - SIDE_TOP * stretch)
            close()
        }
        drawPath(side, color)
    }
}

@Composable
fun OrielApp(state: VaultState) {
    Logos.Load()
    val import: ImportViewModel = hiltViewModel()
    // Out here, because the vault may lock while the user is looking for the file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) import.pick(it)
    }

    // Every file, because phones do not agree on what a CSV file is.
    fun chooseFile() = picker.launch(arrayOf("*/*"))
    Opening(state) {
        when (it) {
            is VaultState.SignedOut -> SignInScreen(it.server, it.email)
            is VaultState.Locked -> UnlockScreen(it)
            is VaultState.Unlocked -> VaultScreens(it, import, ::chooseFile)
        }
    }
}

/**
 * The vault behind its door. Unlocking opens the window in the logo onto it. What is locked is gone at
 * once, and only the empty window closes.
 */
@Composable
internal fun Opening(state: VaultState, screen: @Composable (VaultState) -> Unit) {
    val window = remember { OrielWindow() }
    val unlocked = state as? VaultState.Unlocked
    val opening = remember { Animatable(if (unlocked == null) 0f else 1f) }
    LaunchedEffect(unlocked != null) {
        if (unlocked == null) {
            opening.animateTo(0f, tween(Motion.CLOSE, easing = Motion.standard))
        } else {
            // The first picture of the vault takes longer than the others.
            repeat(2) { withFrameNanos {} }
            opening.animateTo(1f, tween(Motion.OPEN, easing = Motion.standard))
        }
    }
    CompositionLocalProvider(LocalWindow provides window) {
        Box(Modifier.fillMaxSize()) {
            if (unlocked != null) {
                Box(
                    Modifier.graphicsLayer {
                        val scale = 0.94f + 0.06f * opening.value
                        scaleX = scale
                        scaleY = scale
                    }
                ) { screen(unlocked) }
            }
            if (opening.value < 1f) Wall(opening::value, window)
            AnimatedContent(
                targetState = state.takeIf { it !is VaultState.Unlocked },
                contentKey = { it?.javaClass },
                transitionSpec = {
                    fadeIn(tween(Motion.SMALL, delayMillis = Motion.LEAVE)) togetherWith
                        fadeOut(Motion.leave()) using null
                },
                label = "door"
            ) { if (it != null) screen(it) }
        }
    }
}

/** The wall around the window. Without the logo while the window is closed, which the door has. */
@Composable
private fun Wall(opened: () -> Float, window: OrielWindow) {
    val colors = Oriel.colors
    Canvas(Modifier.fillMaxSize()) {
        val part = opened()
        val pane = window.pane
        if (part == 0f || pane == null) {
            drawRect(colors.railBase)
            return@Canvas
        }
        val hole = lerp(pane, Rect(0f, 0f, size.width, size.height), part)
        clipRect(hole.left, hole.top, hole.right, hole.bottom, ClipOp.Difference) {
            drawRect(colors.railBase)
        }
        sides(hole, pane.width / PANE.width, colors.brandPane)
        val glass = (1f - part * 1.8f).coerceAtLeast(0f)
        drawRect(colors.brandLight.copy(alpha = glass), hole.topLeft, hole.size)
    }
}
