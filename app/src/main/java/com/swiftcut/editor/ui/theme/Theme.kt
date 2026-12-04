package com.swiftcut.editor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val AmoledBlack = Color(0xFF0A0A0D)
val EditorSurface = Color(0xFF14141A)
val EditorCard = Color(0xFF1C1C24)
val AccentCyan = Color(0xFF22D3EE)
val TrackAudioAmber = Color(0xFFF59E0B)
val TrackTextPurple = Color(0xFFA855F7)
val TrackVisualBlue = Color(0xFF3B82F6)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)

private val DarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    background = AmoledBlack,
    surface = EditorSurface,
    surfaceVariant = EditorCard,
    onPrimary = Color.Black,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextSecondary
)

@Composable
fun SwiftCutTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        content = content
    )
}
