package com.swiftcut.editor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val AmoledBlack = Color(0xFF09090D)
val EditorSurface = Color(0xFF13131A)
val EditorCard = Color(0xFF1A1A23)
val AccentCyan = Color(0xFFFF2E63)        // Signature Rose-Pink Pro Accent (kept symbol name for clean compatibility)
val AccentPinkMuted = Color(0xFF5A172B)   // Disabled / subtle rose pill
val AccentCyanGlow = Color(0xFFFF5C8A)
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
    onPrimary = Color.White,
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
