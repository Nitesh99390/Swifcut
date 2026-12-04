package com.swiftcut.editor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    modifier: Modifier = Modifier
) {
    val totalMs = state.totalDurationMs.coerceAtLeast(10_000L)
    val playheadFraction = (state.playheadMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(EditorSurface)
            .padding(vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(formatTimecode(0L), color = TextSecondary, fontSize = 10.sp)
            Text(formatTimecode(totalMs / 4), color = TextSecondary.copy(alpha = 0.7f), fontSize = 10.sp)
            Text(formatTimecode(totalMs / 2), color = TextSecondary, fontSize = 10.sp)
            Text(formatTimecode((totalMs * 3) / 4), color = TextSecondary.copy(alpha = 0.7f), fontSize = 10.sp)
            Text(formatTimecode(totalMs), color = TextSecondary, fontSize = 10.sp)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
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
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrackBar(
                    badge = state.visualClip?.type?.badge ?: "MEDIA",
                    label = state.visualClip?.displayName ?: "Add Image or Video",
                    color = if (state.visualClip != null) TrackVisualBlue else EditorCard,
                    active = state.visualClip != null,
                    showWaveform = false
                )

                TrackBar(
                    badge = "AUDIO",
                    label = state.audioClip?.let {
                        val dur = (it.trimEndMs - it.trimStartMs).coerceAtLeast(0L)
                        "${it.displayName} (${formatTimecode(dur)})"
                    } ?: "Add Long Audio / Voiceover",
                    color = if (state.audioClip != null) TrackAudioAmber else EditorCard,
                    active = state.audioClip != null,
                    showWaveform = state.audioClip != null
                )

                TrackBar(
                    badge = if (state.hasAnimatedGif) "GIF" else "STICKER",
                    label = if (state.stickers.isNotEmpty()) {
                        "${state.stickers.size} layer(s): " + state.stickers.joinToString(", ") { it.displayName }
                    } else {
                        "Add Animated GIF or PNG Sticker / Logo"
                    },
                    color = if (state.stickers.isNotEmpty()) Color(0xFF10B981) else EditorCard,
                    active = state.stickers.isNotEmpty(),
                    showWaveform = false
                )

                TrackBar(
                    badge = "TEXT",
                    label = state.textOverlay?.text ?: "Add Draggable Title / Watermark",
                    color = if (state.textOverlay != null) TrackTextPurple else EditorCard,
                    active = state.textOverlay != null,
                    showWaveform = false
                )
            }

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
                    radius = 9f,
                    center = Offset(x, 5f)
                )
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
    showWaveform: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) color.copy(alpha = 0.20f) else EditorCard)
            .border(
                width = 1.dp,
                color = if (active) color.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.06f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (showWaveform) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barCount = 72
                val step = size.width / barCount
                val centerY = size.height / 2f
                for (i in 0 until barCount) {
                    val amp = (0.22f + 0.68f * abs(sin(i * 0.65f))).coerceIn(0.18f, 0.9f)
                    val h = size.height * amp * 0.68f
                    drawLine(
                        color = color.copy(alpha = 0.35f),
                        start = Offset(i * step, centerY - h / 2f),
                        end = Offset(i * step, centerY + h / 2f),
                        strokeWidth = 3f
                    )
                }
            }
        }
        Row(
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
                    .background(Color.Black.copy(alpha = 0.45f))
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
