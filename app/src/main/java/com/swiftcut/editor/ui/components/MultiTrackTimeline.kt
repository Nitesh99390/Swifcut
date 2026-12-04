package com.swiftcut.editor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.ui.theme.*
import java.util.Locale
import kotlin.math.sin

/**
 * 10-Hour Safe Multi-Track Timeline.
 * Uses O(1) lightweight Canvas rendering (no bitmap strip decoding per second),
 * so even a 10-hour or 24-hour audiobook timeline scrolls at 60fps with zero OOM.
 */
@Composable
fun MultiTrackTimeline(
    state: EditorUiState,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalMs = state.totalDurationMs.coerceAtLeast(10_000L)
    val playheadFraction = (state.playheadMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(EditorSurface)
            .padding(vertical = 8.dp)
    ) {
        // Time Ruler Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(formatTimecode(0L), color = TextSecondary, fontSize = 10.sp)
            Text(formatTimecode(totalMs / 2), color = TextSecondary, fontSize = 10.sp)
            Text(formatTimecode(totalMs), color = TextSecondary, fontSize = 10.sp)
        }

        // Interactive Multi-Track Deck with Playhead Overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp)
                .padding(horizontal = 12.dp)
                .pointerInput(totalMs) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeek((frac * totalMs).toLong())
                    }
                }
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Track 1: Visual Layer (Image / Loop Video / Video)
                TrackBar(
                    label = state.visualClip?.let { "${it.type.name.replace("_", " ")} • ${it.displayName}" }
                        ?: "Tap 'Media' to add Image or Video",
                    color = if (state.visualClip != null) TrackVisualBlue else EditorCard,
                    showWaveform = false
                )

                // Track 2: Audio Layer (10-Hour Ready)
                TrackBar(
                    label = state.audioClip?.let {
                        "AUDIO • ${it.displayName} (${formatTimecode(it.durationMs)})"
                    } ?: "Tap 'Audio' to add Long Audio / Voiceover",
                    color = if (state.audioClip != null) TrackAudioAmber else EditorCard,
                    showWaveform = state.audioClip != null
                )

                // Track 3: Text / Watermark Overlay Layer
                TrackBar(
                    label = state.textOverlay?.let { "TEXT • ${it.text}" }
                        ?: "Tap 'Text' to add Title / Watermark",
                    color = if (state.textOverlay != null) TrackTextPurple else EditorCard,
                    showWaveform = false
                )
            }

            // Playhead vertical line
            Canvas(modifier = Modifier.fillMaxSize()) {
                val x = size.width * playheadFraction
                drawLine(
                    color = AccentCyan,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 5f
                )
                drawCircle(
                    color = AccentCyan,
                    radius = 10f,
                    center = Offset(x, 6f)
                )
            }
        }
    }
}

@Composable
private fun TrackBar(
    label: String,
    color: Color,
    showWaveform: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.22f))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (showWaveform) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barCount = 60
                val step = size.width / barCount
                val centerY = size.height / 2f
                for (i in 0 until barCount) {
                    val amp = (0.25f + 0.65f * kotlin.math.abs(sin(i * 0.7f))).coerceIn(0.2f, 0.9f)
                    val h = size.height * amp * 0.7f
                    drawLine(
                        color = color.copy(alpha = 0.35f),
                        start = Offset(i * step, centerY - h / 2f),
                        end = Offset(i * step, centerY + h / 2f),
                        strokeWidth = 3f
                    )
                }
            }
        }
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

fun formatTimecode(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}
