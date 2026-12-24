package com.oriel.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.oriel.design.OrielCubicBezier
import com.oriel.design.OrielTokens

/**
 * How things move. Compose follows the setting of the phone that removes animations, so nothing here
 * has to ask for it.
 */
object Motion {
    /** The window that opens onto the vault. */
    const val OPEN = 560
    const val CLOSE = 320

    /** One screen to another. */
    const val SCREEN = 400

    /** Something that changes where it is. */
    val SMALL = OrielTokens.motion.durationMove.inWholeMilliseconds.toInt()
    val LEAVE = OrielTokens.motion.durationExit.inWholeMilliseconds.toInt()

    val standard = OrielTokens.motion.easingStandard.toEasing()
    val enter = OrielTokens.motion.easingEnter.toEasing()

    fun <T> small(): FiniteAnimationSpec<T> = tween(SMALL, easing = standard)

    fun <T> leave(): FiniteAnimationSpec<T> = tween(LEAVE)

    /** Slower to start than `standard`. On the way across a whole screen, the eye has to follow. */
    private val across = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    fun <T> screen(): FiniteAnimationSpec<T> = tween(SCREEN, easing = across)

    private fun OrielCubicBezier.toEasing() = CubicBezierEasing(x1, y1, x2, y2)
}

/** Says no once for every new `error`. */
@Composable
fun Modifier.shakeOn(error: String?): Modifier {
    val offset = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        offset.animateTo(
            0f,
            keyframes {
                durationMillis = 360
                -9f at 60
                8f at 130
                -5f at 200
                3f at 270
            }
        )
    }
    return graphicsLayer { translationX = offset.value.dp.toPx() }
}
