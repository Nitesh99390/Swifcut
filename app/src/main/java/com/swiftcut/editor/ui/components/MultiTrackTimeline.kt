package com.swiftcut.editor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.model.VisualType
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
            .background(Dusk)
    ) {
        HorizontalDivider(color = Hairline, thickness = 1.dp)
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(formatClock(state.playheadMs), style = SwiftType.Timecode, color = Paper)
                Text(
                    "/ ${formatClock(state.totalDurationMs)}",
                    style = SwiftType.BodySmall.copy(fontFeatureSettings = "tnum"),
                    color = Dim,
                    modifier = Modifier.weight(1f)
                )
                PillButton(text = "Add media", icon = Icons.Default.Add, onClick = onQuickAddClick, modifier = Modifier.height(36.dp))
            }

            // Ruler, tracks and playhead share one box so the playhead runs through all of them.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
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
                Column {
                    TimeRuler(totalMs = totalMs)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        val visual = state.visualClip
                        TrackBar(
                            icon = if (visual?.type == VisualType.STATIC_IMAGE || visual == null) Icons.Outlined.Image else Icons.Outlined.Movie,
                            label = visual?.displayName ?: "Add a cover image or a video",
                            color = Sky,
                            textColor = Color(0xFFCFE0FF),
                            active = visual != null
                        )

                        val audio = state.audioClip
                        val audioLabel = audio?.let {
                            buildString {
                                append(it.displayName)
                                if (abs(it.volume - 1f) > 0.05f) append(", ${(it.volume * 100).toInt()}%")
                                state.bgmClip?.let { bgm -> append(", music: ${bgm.displayName}") }
                            }
                        } ?: "Add a long audio"
                        val trimStartFrac = if (audio != null && audio.durationMs > 0L) audio.trimStartMs.toFloat() / audio.durationMs else 0f
                        val trimEndFrac = if (audio != null && audio.durationMs > 0L) audio.trimEndMs.toFloat() / audio.durationMs else 1f
                        AudioTrack(
                            label = audioLabel,
                            active = audio != null,
                            trimStartFrac = trimStartFrac,
                            trimEndFrac = trimEndFrac
                        )

                        val overlayActive = state.stickers.isNotEmpty() || state.exportSettings.animatedNeonBar
                        TrackBar(
                            icon = Icons.Outlined.Layers,
                            label = when {
                                state.stickers.isNotEmpty() -> state.stickers.joinToString(", ") { it.displayName } +
                                    if (state.exportSettings.animatedNeonBar) ", neon bar" else ""
                                state.exportSettings.animatedNeonBar -> "Neon bar"
                                else -> "Add a GIF, logo or neon bar"
                            },
                            color = Mint,
                            textColor = Color(0xFFBFF3DC),
                            active = overlayActive
                        )

                        TrackBar(
                            icon = Icons.Outlined.Title,
                            label = if (state.textLayers.isNotEmpty()) state.textLayers.joinToString(", ") { it.text } else "Add a title or watermark",
                            color = Lilac,
                            textColor = Color(0xFFE6D8FF),
                            active = state.textLayers.isNotEmpty()
                        )
                    }
                }

                // Playhead: a paper line with a marigold knob on the ruler.
                Canvas(modifier = Modifier.matchParentSize()) {
                    val x = (size.width * playheadFraction).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                    val knobY = 18.dp.toPx()
                    drawLine(Paper, Offset(x, knobY), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                    drawCircle(Dusk, radius = 9.dp.toPx(), center = Offset(x, knobY))
                    drawCircle(Marigold, radius = 7.dp.toPx(), center = Offset(x, knobY))
                }
            }
        }
    }
}

/** Hour (or minute) labels with major and minor ticks, spaced on round values. */
@Composable
private fun TimeRuler(totalMs: Long) {
    val measurer = rememberTextMeasurer()
    val labelStyle = SwiftType.Caption.copy(fontSize = 11.sp, lineHeight = 14.sp, color = Dim, fontFeatureSettings = "tnum")
    val step = remember(totalMs) { rulerStep(totalMs) }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
    ) {
        val labelHeight = 16.dp.toPx()
        val tickTop = labelHeight
        val tickBottom = size.height
        val pxPerMs = size.width / totalMs.toFloat()

        val minorStep = step / 5
        if (minorStep * pxPerMs >= 6.dp.toPx()) {
            var t = minorStep
            while (t < totalMs) {
                if (t % step != 0L) {
                    val x = t * pxPerMs
                    drawLine(Groove, Offset(x, tickTop + (tickBottom - tickTop) / 2f), Offset(x, tickBottom), strokeWidth = 1.dp.toPx())
                }
                t += minorStep
            }
        }

        var lastLabelEnd = -1f
        var t = 0L
        while (t <= totalMs) {
            val x = (t * pxPerMs).coerceIn(0.5.dp.toPx(), size.width - 0.5.dp.toPx())
            drawLine(Groove, Offset(x, tickTop), Offset(x, tickBottom), strokeWidth = 1.dp.toPx())
            val layout = measurer.measure(compactTime(t, step), labelStyle)
            val left = when {
                t == 0L -> 0f
                x + layout.size.width / 2f > size.width -> size.width - layout.size.width
                else -> x - layout.size.width / 2f
            }
            if (left > lastLabelEnd + 4.dp.toPx()) {
                drawText(layout, topLeft = Offset(left, 0f))
                lastLabelEnd = left + layout.size.width
            }
            t += step
        }
    }
}

private val RulerSteps = longArrayOf(
    1_000L, 5_000L, 10_000L, 15_000L, 30_000L,
    60_000L, 2 * 60_000L, 5 * 60_000L, 10 * 60_000L, 15 * 60_000L, 30 * 60_000L,
    3_600_000L, 2 * 3_600_000L, 3 * 3_600_000L, 5 * 3_600_000L, 10 * 3_600_000L
)

/** The smallest round step that keeps the ruler to about six labels. */
internal fun rulerStep(totalMs: Long): Long =
    RulerSteps.firstOrNull { totalMs / it <= 6 } ?: RulerSteps.last()

/** "0h", "2h", "1h30", "45m", "30s": short ruler labels. Zero takes the unit of [step]. */
internal fun compactTime(ms: Long, step: Long): String {
    val h = ms / 3_600_000L
    val m = (ms % 3_600_000L) / 60_000L
    val s = (ms % 60_000L) / 1000L
    return when {
        ms == 0L -> when {
            step >= 3_600_000L -> "0h"
            step >= 60_000L -> "0m"
            else -> "0s"
        }
        h > 0 && m > 0 -> String.format(Locale.US, "%dh%02d", h, m)
        h > 0 -> "${h}h"
        m > 0 && s > 0 -> String.format(Locale.US, "%dm%02d", m, s)
        m > 0 -> "${m}m"
        else -> "${s}s"
    }
}

@Composable
private fun TrackBar(
    icon: ImageVector,
    label: String,
    color: Color,
    textColor: Color,
    active: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) color.copy(alpha = 0.2f) else Night)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (active) color else Dim, modifier = Modifier.size(16.dp))
        Text(
            text = label,
            style = SwiftType.Label.copy(fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.Medium else androidx.compose.ui.text.font.FontWeight.Normal),
            color = if (active) textColor else Dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AudioTrack(
    label: String,
    active: Boolean,
    trimStartFrac: Float,
    trimEndFrac: Float
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Marigold.copy(alpha = 0.18f) else Night),
        contentAlignment = Alignment.CenterStart
    ) {
        if (active) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barWidth = 2.dp.toPx()
                val gap = 5.dp.toPx()
                val count = (size.width / gap).toInt()
                val centerY = size.height / 2f
                for (i in 0 until count) {
                    val amp = (0.22f + 0.70f * abs(sin(i * 0.62f) * sin(i * 0.23f + 1f))).coerceIn(0.18f, 0.9f)
                    val h = size.height * amp * 0.7f
                    val x = 4.dp.toPx() + i * gap
                    drawRect(Marigold.copy(alpha = 0.55f), Offset(x, centerY - h / 2f), Size(barWidth, h))
                }
                // Trimmed-off parts are dimmed.
                if (trimStartFrac > 0.005f) {
                    drawRect(Night.copy(alpha = 0.6f), Offset.Zero, Size(size.width * trimStartFrac, size.height))
                }
                if (trimEndFrac < 0.995f) {
                    val startX = size.width * trimEndFrac
                    drawRect(Night.copy(alpha = 0.6f), Offset(startX, 0f), Size(size.width - startX, size.height))
                }
            }
            Text(
                text = label,
                style = SwiftType.Label,
                color = Color(0xFFFFE2A8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = 10.dp, end = 10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Night.copy(alpha = 0.7f))
                    .padding(horizontal = 6.dp)
            )
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = Dim, modifier = Modifier.size(16.dp))
                Text(label, style = SwiftType.Label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = Dim, maxLines = 1)
            }
        }
    }
}

/** "01:02:03", always with hours. YouTube chapter lists rely on this exact format. */
fun formatTimecode(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}
