package com.oriel.app.ui

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.core.view.inputmethod.EditorInfoCompat
import com.oriel.app.R
import com.oriel.design.OrielColors
import com.oriel.design.OrielTextStyle
import com.oriel.design.OrielTokens

private val LocalColors = staticCompositionLocalOf { OrielTokens.light }

object Oriel {
    val colors: OrielColors
        @Composable @ReadOnlyComposable
        get() = LocalColors.current

    /** Every secret, because its characters are easy to tell apart. */
    val mono = FontFamily(Font(R.font.jetbrains_mono))
}

/** In the typeface of the phone. */
fun OrielTextStyle.toTextStyle() = TextStyle(
    fontSize = fontSize,
    fontWeight = fontWeight,
    lineHeight = lineHeight,
    letterSpacing = letterSpacing
)

@Composable
fun OrielTheme(
    /** Without one, what is behind the window stays visible. */
    hasGround: Boolean = true,
    content: @Composable () -> Unit
) {
    val colors = when {
        hasHighContrast(LocalContext.current) -> OrielTokens.highContrast
        isSystemInDarkTheme() -> OrielTokens.dark
        else -> OrielTokens.light
    }
    CompositionLocalProvider(LocalColors provides colors) {
        MaterialTheme(colorScheme = colors.toScheme(), shapes = shapes, typography = typography) {
            Surface(
                color = if (hasGround) colors.surfaceBase else Color.Transparent,
                contentColor = colors.textDefault
            ) {
                WithoutLearning(content)
            }
        }
    }
}

/** For what stands on the slate of the rail, which is dark in every appearance. */
@Composable
fun OnRail(content: @Composable () -> Unit) {
    val around = Oriel.colors
    val colors = remember(around) {
        OrielTokens.dark.copy(
            surfaceBase = around.railBase,
            railActive = around.railActive,
            surfaceSubtle = around.railActive,
            surfaceSelected = around.railActive,
            textDefault = around.railFg,
            textMuted = around.railMuted,
            borderControl = OrielTokens.dark.brandPane
        )
    }
    CompositionLocalProvider(LocalColors provides colors) {
        MaterialTheme(colors.toScheme(), shapes = shapes, typography = typography) {
            CompositionLocalProvider(LocalContentColor provides colors.textDefault, content = content)
        }
    }
}

private fun hasHighContrast(context: Context) =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        context.getSystemService(UiModeManager::class.java).contrast >= 1f

/** Asks keyboards not to remember what is typed. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WithoutLearning(content: @Composable () -> Unit) = InterceptPlatformTextInput(
    interceptor = { request, next ->
        next.startInputMethod(
            PlatformTextInputMethodRequest { info ->
                request.createInputConnection(info).also {
                    info.imeOptions = info.imeOptions or EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            }
        )
    },
    content = content
)

private val typography = with(OrielTokens.Typography) {
    Typography(
        headlineSmall = heading.toTextStyle(),
        titleLarge = title.toTextStyle(),
        titleMedium = bodyStrong.toTextStyle(),
        bodyLarge = body.toTextStyle(),
        bodyMedium = body.toTextStyle(),
        bodySmall = caption.toTextStyle(),
        labelLarge = label.toTextStyle(),
        labelMedium = caption.toTextStyle()
    )
}

/** Only for dialogs. */
private val shapes = Shapes(extraLarge = RoundedCornerShape(OrielTokens.Radius.lg))

/** The parts of Material that this app uses, in the colors of Oriel. */
private fun OrielColors.toScheme() = lightColorScheme(
    primary = actionPrimaryBg,
    onPrimary = actionPrimaryFg,
    primaryContainer = surfaceSelected,
    onPrimaryContainer = textDefault,
    secondary = textBrand,
    onSecondary = actionPrimaryFg,
    secondaryContainer = surfaceSelected,
    onSecondaryContainer = textDefault,
    tertiary = textBrand,
    background = surfaceBase,
    onBackground = textDefault,
    surface = surfaceBase,
    onSurface = textDefault,
    surfaceVariant = surfaceSubtle,
    onSurfaceVariant = textMuted,
    surfaceTint = surfaceBase,
    surfaceContainerLowest = surfaceRaised,
    surfaceContainerLow = surfaceRaised,
    surfaceContainer = surfaceRaised,
    surfaceContainerHigh = surfaceRaised,
    surfaceContainerHighest = surfaceSubtle,
    inverseSurface = textDefault,
    inverseOnSurface = surfaceBase,
    inversePrimary = brandPane,
    outline = borderControl,
    outlineVariant = borderDivider,
    error = statusDangerFg,
    onError = surfaceRaised
)
