package com.swiftcut.editor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.ui.theme.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun MultiTrackTimeline(
    state: EditorUiState,
    onSeek: (Long) -> Unit,
    onQuickAddClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val totalMs = state.totalDurationMs.coerceAtLeast(10_000L)
    val playheadFraction = (state.playheadMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(EditorSurface)
            .padding(top = 6.dp, bottom = 8.dp)
    ) {
        // Time Ruler with subtle tick marks
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatTimecode(0L), color = TextSecondary, fontSize = 10.sp)
                    Text(formatTimecode(totalMs / 4), color = TextSecondary.copy(alpha = 0.65f), fontSize = 10.sp)
                    Text(formatTimecode(totalMs / 2), color = TextSecondary, fontSize = 10.sp)
                    Text(formatTimecode((totalMs * 3) / 4), color = TextSecondary.copy(alpha = 0.65f), fontSize = 10.sp)
                    Text(formatTimecode(totalMs), color = TextSecondary, fontSize = 10.sp)
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                ) {
                    val ticks = 40
                    val step = size.width / ticks
                    for (i in 0..ticks) {
                        val isMajor = i % 5 == 0
                        val h = if (isMajor) size.height else size.height * 0.45f
                        drawLine(
                            color = Color.White.copy(alpha = if (isMajor) 0.28f else 0.12f),
                            start = Offset(i * step, size.height - h),
                            end = Offset(i * step, size.height),
                            strokeWidth = if (isMajor) 2f else 1f
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // Interactive Multi-Track Deck (supports both Tap-to-Jump and Drag-Scrub!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(174.dp)
                .padding(horizontal = 12.dp)
                .pointerInput(totalMs) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeek((frac * totalMs).toLong())
                    }
                }
                .pointerInput(totalMs) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeek((frac * totalMs).toLong())
                    }
                }
        ) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TrackBar(
                    badge = state.visualClip?.type?.badge ?: "MEDIA",
                    label = state.visualClip?.displayName ?: "Add Image or Video",
                    color = if (state.visualClip != null) TrackVisualBlue else EditorCard,
                    active = state.visualClip != null,
                    showWaveform = false
                )

                val audio = state.audioClip
                val trimStartFrac = if (audio != null && audio.durationMs > 0L) (audio.trimStartMs.toFloat() / audio.durationMs) else 0f
                val trimEndFrac = if (audio != null && audio.durationMs > 0L) (audio.trimEndMs.toFloat() / audio.durationMs) else 1f
                val audioSummary = audio?.let {
                    val dur = (it.trimEndMs - it.trimStartMs).coerceAtLeast(0L)
                    val bgmTag = if (state.bgmClip != null) " + BGM" else ""
                    val volTag = if (abs(it.volume - 1f) > 0.05f) " ${(it.volume * 100).toInt()}%" else ""
                    "${it.displayName} (${formatTimecode(dur)})$volTag$bgmTag"
                } ?: "Add Long Audio / Voiceover"

                TrackBar(
                    badge = if (state.bgmClip != null) "MIX" else "AUDIO",
                    label = audioSummary,
                    color = if (audio != null) TrackAudioAmber else EditorCard,
                    active = audio != null,
                    showWaveform = audio != null,
                    trimStartFrac = trimStartFrac,
                    trimEndFrac = trimEndFrac
                )

                TrackBar(
                    badge = if (state.hasAnimatedVisuals) "GIF/FX" else "STICKER",
                    label = if (state.stickers.isNotEmpty()) {
                        "${state.stickers.size} layer(s): " + state.stickers.joinToString(", ") { it.displayName }
                    } else if (state.exportSettings.animatedNeonBar) {
                        "Animated Neon Pulse Bar active"
                    } else {
                        "Add Animated GIF or PNG Sticker / Logo"
                    },
                    color = if (state.stickers.isNotEmpty() || state.exportSettings.animatedNeonBar) Color(0xFF10B981) else EditorCard,
                    active = state.stickers.isNotEmpty() || state.exportSettings.animatedNeonBar,
                    showWaveform = false
                )

                TrackBar(
                    badge = "TEXT (${state.textLayers.size})",
                    label = if (state.textLayers.isNotEmpty()) {
                        state.textLayers.joinToString(" • ") { it.text }
                    } else {
                        "Add Multiple Titles / Watermarks + Custom Fonts"
                    },
                    color = if (state.textLayers.isNotEmpty()) TrackTextPurple else EditorCard,
                    active = state.textLayers.isNotEmpty(),
                    showWaveform = false
                )
            }

            // LibreCuts-style Rose-Pink Playhead Pill Cap + Vertical Line
            Canvas(modifier = Modifier.fillMaxSize()) {
                val x = size.width * playheadFraction
                drawLine(AccentCyan, Offset(x, 0f), Offset(x, size.height), strokeWidth = 4.5f)
                drawRoundRect(
                    color = AccentCyan,
                    topLeft = Offset((x - 10f).coerceIn(0f, size.width - 20f), 0f),
                    size = Size(20f, 34f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                )
            }

            // Floating Circular Pink '+' Button on right edge
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(AccentCyan)
                    .bounceClick(0.9f, onQuickAddClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Media", tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun TrackBar(
    badge: String,
    label: String,
    color: Color,
    active: Boolean,
    showWaveform: Boolean,
    trimStartFrac: Float = 0f,
    trimEndFrac: Float = 1f
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) color.copy(alpha = 0.18f) else EditorCard)
            .border(1.dp, if (active) color.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.06f), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.CenterStart
    ) {
        if (showWaveform) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Dim trimmed-out edges if trimmed
                if (trimStartFrac > 0.01f) {
                    drawRect(Color.Black.copy(alpha = 0.52f), Offset.Zero, Size(size.width * trimStartFrac, size.height))
                }
                if (trimEndFrac < 0.99f) {
                    val startX = size.width * trimEndFrac
                    drawRect(Color.Black.copy(alpha = 0.52f), Offset(startX, 0f), Size(size.width - startX, size.height))
                }
                val barCount = 76
                val step = size.width / barCount
                val centerY = size.height / 2f
                for (i in 0 until barCount) {
                    val amp = (0.20f + 0.70f * abs(sin(i * 0.62f))).coerceIn(0.18f, 0.9f)
                    val h = size.height * amp * 0.66f
                    drawLine(color.copy(alpha = 0.36f), Offset(i * step, centerY - h / 2f), Offset(i * step, centerY + h / 2f), strokeWidth = 2.8f)
                }
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = badge,
                color = if (active) color else TextSecondary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.50f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
            Text(
                text = label,
                color = if (active) TextPrimary else TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

fun formatTimecode(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}
