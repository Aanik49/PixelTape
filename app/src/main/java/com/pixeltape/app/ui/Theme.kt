package com.pixeltape.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object Pt {
    val Bg = Color(0xFF0A1030)
    val Card = Color(0xFF141C45)
    val Blue = Color(0xFF2F6BFF)
    val Purple = Color(0xFF6A2BFF)
    val Red = Color(0xFFFF3B3B)
    val Muted = Color(0xFF9AA3C7)
    val CardBrush = Brush.linearGradient(listOf(Color(0xFF2F6BFF), Color(0xFF5B2DD8)))
}

@Composable
fun PixelTapeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pt.Blue,
            background = Pt.Bg,
            surface = Pt.Bg,
            surfaceContainer = Pt.Card,
            onBackground = Color.White,
            onSurface = Color.White,
            error = Color(0xFFFF6B6B),
        ),
        content = content,
    )
}
