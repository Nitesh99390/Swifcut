package com.swiftcut.editor.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.R

// "Long Play" palette: an indigo night studio with one marigold accent.
val Night = Color(0xFF141833)      // app background
val Dusk = Color(0xFF1C2140)       // sheets, cards, timeline
val Indigo = Color(0xFF262C52)     // chips, secondary buttons, icon tiles
val Hairline = Color(0xFF2A3056)   // card borders and dividers
val Groove = Color(0xFF3A416C)     // sheet handles, ruler ticks, disabled icons
val Marigold = Color(0xFFFFB020)   // main actions, progress, audio track
val Ink = Color(0xFF1A1405)        // text and icons on marigold
val Paper = Color(0xFFF3F1EA)      // main text
val Mist = Color(0xFFA9AECF)       // secondary text
val Dim = Color(0xFF8389B0)        // hints and captions
val Sky = Color(0xFF6EA8FF)        // picture track
val Mint = Color(0xFF4FD8A0)       // overlay track
val Lilac = Color(0xFFC9A7FF)      // text track
val Ember = Color(0xFFFF6A55)      // cancel and delete
val PreviewBlack = Color(0xFF000000)
val Scrim = Color(0xFF080A18)

/** The neon bar and frame colour that FastRenderEngine burns into exports (0x22D3EE), so the preview matches the video. */
val NeonCyan = Color(0xFF22D3EE)

@OptIn(ExperimentalTextApi::class)
private fun anek(weight: Int, width: Float, fontWeight: FontWeight) = Font(
    resId = R.font.anek_latin,
    weight = fontWeight,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.width(width)
    )
)

/** Anek Latin at normal width, for body text, labels and buttons. */
val AnekLatin = FontFamily(
    anek(400, 100f, FontWeight.Normal),
    anek(550, 100f, FontWeight.Medium),
    anek(650, 100f, FontWeight.SemiBold),
    anek(700, 100f, FontWeight.Bold)
)

/** Anek Latin stretched wide, for screen titles and big numbers. */
val AnekExpanded = FontFamily(
    anek(650, 112f, FontWeight.SemiBold),
    anek(750, 125f, FontWeight.Bold),
    anek(800, 125f, FontWeight.ExtraBold)
)

/** Type scale from the Long Play design. Timecodes use tabular figures so they do not jitter while playing. */
object SwiftType {
    val Hero = TextStyle(fontFamily = AnekExpanded, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 36.sp, letterSpacing = (-0.4).sp)
    val Display = TextStyle(fontFamily = AnekExpanded, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.2).sp)
    val Headline = TextStyle(fontFamily = AnekExpanded, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp)
    val Title = TextStyle(fontFamily = AnekExpanded, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp)
    val BodyStrong = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp)
    val Body = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp)
    val BodySmall = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp)
    val Label = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
    val Caption = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp)
    val Button = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp)
    val Timecode = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 24.sp, fontFeatureSettings = "tnum")
    val Number = TextStyle(fontFamily = AnekLatin, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, fontFeatureSettings = "tnum")
    val BigNumber = TextStyle(fontFamily = AnekExpanded, fontWeight = FontWeight.Bold, fontSize = 56.sp, lineHeight = 58.sp, letterSpacing = (-1).sp, fontFeatureSettings = "tnum")
}

private val LongPlayColors = darkColorScheme(
    primary = Marigold,
    onPrimary = Ink,
    primaryContainer = Indigo,
    onPrimaryContainer = Paper,
    secondary = Mist,
    onSecondary = Night,
    secondaryContainer = Indigo,
    onSecondaryContainer = Paper,
    tertiary = Lilac,
    onTertiary = Night,
    background = Night,
    onBackground = Paper,
    surface = Dusk,
    onSurface = Paper,
    surfaceVariant = Indigo,
    onSurfaceVariant = Mist,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Night,
    surfaceContainerLow = Dusk,
    surfaceContainer = Dusk,
    surfaceContainerHigh = Dusk,
    surfaceContainerHighest = Indigo,
    inverseSurface = Paper,
    inverseOnSurface = Night,
    inversePrimary = Ink,
    outline = Groove,
    outlineVariant = Hairline,
    error = Ember,
    onError = Ink,
    scrim = Scrim
)

private val LongPlayTypography = Typography().let { base ->
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = AnekExpanded),
        displayMedium = base.displayMedium.copy(fontFamily = AnekExpanded),
        displaySmall = base.displaySmall.copy(fontFamily = AnekExpanded),
        headlineLarge = base.headlineLarge.copy(fontFamily = AnekExpanded),
        headlineMedium = base.headlineMedium.copy(fontFamily = AnekExpanded),
        headlineSmall = base.headlineSmall.copy(fontFamily = AnekExpanded, fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontFamily = AnekLatin, fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontFamily = AnekLatin),
        titleSmall = base.titleSmall.copy(fontFamily = AnekLatin),
        bodyLarge = base.bodyLarge.copy(fontFamily = AnekLatin),
        bodyMedium = base.bodyMedium.copy(fontFamily = AnekLatin),
        bodySmall = base.bodySmall.copy(fontFamily = AnekLatin),
        labelLarge = base.labelLarge.copy(fontFamily = AnekLatin, fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.copy(fontFamily = AnekLatin),
        labelSmall = base.labelSmall.copy(fontFamily = AnekLatin)
    )
}

private val LongPlayShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SwiftCutTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LongPlayColors,
        typography = LongPlayTypography,
        shapes = LongPlayShapes,
        content = content
    )
}
