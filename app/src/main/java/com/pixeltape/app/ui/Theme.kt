package com.pixeltape.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** Theme choice stored in Settings.theme. */
object ThemeMode {
    const val SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2
}

private class Palette(val bg: Color, val card: Color, val muted: Color, val blue: Color, val onBg: Color)

private val DarkPalette = Palette(Color(0xFF0A1030), Color(0xFF141C45), Color(0xFF9AA3C7), Color(0xFF2F6BFF), Color.White)
private val LightPalette = Palette(Color(0xFFF4F6FF), Color.White, Color(0xFF5B6488), Color(0xFF2557E0), Color(0xFF0E1433))

private val LocalPalette = staticCompositionLocalOf { DarkPalette }

object Pt {
    val Bg: Color @Composable get() = LocalPalette.current.bg
    val Card: Color @Composable get() = LocalPalette.current.card
    val Muted: Color @Composable get() = LocalPalette.current.muted
    val Blue: Color @Composable get() = LocalPalette.current.blue
    val Text: Color @Composable get() = LocalPalette.current.onBg
    val Red = Color(0xFFFF3B3B)
    val CardBrush = Brush.linearGradient(listOf(Color(0xFF2F6BFF), Color(0xFF5B2DD8)))
}

@Composable
fun PixelTapeTheme(mode: Int = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        else -> isSystemInDarkTheme()
    }
    val p = if (dark) DarkPalette else LightPalette
    val view = LocalView.current
    // Dark status-bar icons on the light background, light icons on dark.
    SideEffect {
        (view.context as? android.app.Activity)?.window?.let {
            it.statusBarColor = p.bg.toArgb()
            WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = !dark
        }
    }
    val base = if (dark) darkColorScheme() else lightColorScheme()
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(
            colorScheme = base.copy(
                primary = p.blue,
                background = p.bg,
                surface = p.bg,
                surfaceContainer = p.card,
                surfaceContainerHigh = p.card,
                onBackground = p.onBg,
                onSurface = p.onBg,
                error = if (dark) Color(0xFFFF6B6B) else Color(0xFFD32F2F),
            ),
            content = content,
        )
    }
}
