package com.swiftcut.editor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.model.TimeSpan
import com.swiftcut.editor.model.VisualClip
import com.swiftcut.editor.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin

/** Which clip on the timeline is selected. */
sealed interface ClipSelection {
    data class Picture(val id: String) : ClipSelection
    data class Video(val id: String) : ClipSelection
    data class Audio(val id: String) : ClipSelection
}

// Row layout of the track area, top to bottom.
private val RulerH = 22.dp
private val RowGap = 6.dp
private val PictureH = 46.dp
private val AudioH = 46.dp
private val LayerH = 28.dp
private val PictureTop = RulerH + RowGap
private val AudioTop = PictureTop + PictureH + RowGap
private val OverlayTop = AudioTop + AudioH + RowGap
private val TextTop = OverlayTop + LayerH + RowGap
private val TrackAreaH = TextTop + LayerH + 8.dp

/** Finest zoom: 10 ms per pixel, about a third of a second per finger width. */
private const val MIN_MS_PER_PX = 10f

/**
 * The editor timeline. The playhead stays in the middle and the tracks move under it: drag to move
 * through time, pinch (or the zoom buttons) to zoom, tap a clip to select it, drag a selected
 * picture's right edge to change how long it shows.
 */
@Composable
fun MultiTrackTimeline(
    state: EditorUiState,
    selection: ClipSelection?,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onSelect: (ClipSelection?) -> Unit,
    onAddMedia: () -> Unit,
    onAddPicture: () -> Unit,
    onAddAudio: () -> Unit,
    onOpenOverlays: () -> Unit,
    onOpenText: () -> Unit,
    onResizePictureStart: () -> Unit,
    onResizePicture: (id: String, durationMs: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalMs = state.totalDurationMs.coerceAtLeast(1_000L)
    var widthPx by remember { mutableIntStateOf(0) }
    var msPerPx by remember { mutableFloatStateOf(0f) }
    var userZoomed by remember { mutableStateOf(false) }

    // "Fit" shows the whole project in the right half, so all of it is visible with the playhead at the start.
    val fitMsPerPx = if (widthPx > 0) totalMs / (widthPx * 0.5f) else 0f
    val maxMsPerPx by rememberUpdatedState(maxOf(fitMsPerPx * 2f, MIN_MS_PER_PX))
    LaunchedEffect(totalMs, widthPx) {
        if (widthPx > 0 && (!userZoomed || msPerPx <= 0f)) msPerPx = fitMsPerPx.coerceAtLeast(MIN_MS_PER_PX)
        if (msPerPx > maxMsPerPx) msPerPx = maxMsPerPx
    }
    val zoomBy: (Float) -> Unit = remember {
        { factor ->
            if (msPerPx > 0f) {
                msPerPx = (msPerPx / factor).coerceIn(MIN_MS_PER_PX, maxMsPerPx)
                userZoomed = true
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Dusk)
    ) {
        HorizontalDivider(color = Hairline, thickness = 1.dp)
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(formatClock(state.playheadMs), style = SwiftType.Timecode, color = Paper)
            Text(
                " / ${formatClock(state.totalDurationMs)}",
                style = SwiftType.BodySmall.copy(fontFeatureSettings = "tnum"),
                color = Dim,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { zoomBy(0.5f) }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.ZoomOut, contentDescription = "Zoom out", tint = Mist, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = { zoomBy(2f) }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.ZoomIn, contentDescription = "Zoom in", tint = Mist, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(4.dp))
            PillButton(text = "Add media", icon = Icons.Default.Add, onClick = onAddMedia, modifier = Modifier.height(36.dp))
        }

        val measurer = rememberTextMeasurer(cacheSize = 64)
        val scope = rememberCoroutineScope()
        val flingJob = remember { arrayOfNulls<Job>(1) }
        val latestState by rememberUpdatedState(state)
        val latestSelection by rememberUpdatedState(selection)
        val latestTotal by rememberUpdatedState(totalMs)
        val cb by rememberUpdatedState(
            TimelineCallbacks(
                onScrubStart, onScrub, onSeek, onSelect, onAddPicture, onAddAudio,
                onOpenOverlays, onOpenText, onResizePictureStart, onResizePicture
            )
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(TrackAreaH)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { widthPx = it.width }
                    .semantics { contentDescription = "Timeline. Drag to move through the video, pinch to zoom, tap a clip to select it." }
                    .pointerInput(Unit) {
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            flingJob[0]?.cancel()
                            val st = latestState
                            val scale = msPerPx
                            if (scale <= 0f) return@awaitEachGesture
                            val cx = size.width / 2f
                            fun timeAt(x: Float) = (st.playheadMs + (x - cx) * scale).toLong()

                            // A selected picture's right edge can be dragged to change its length.
                            val resizeTarget = (latestSelection as? ClipSelection.Picture)?.let { sel ->
                                val spans = st.pictureSpans
                                val i = spans.indexOfFirst { it.item.id == sel.id }
                                val span = spans.getOrNull(i) ?: return@let null
                                val lastFills = i == spans.lastIndex && st.audioDurationMs > 0L
                                val edgeX = cx + (span.endMs - st.playheadMs) / scale
                                val inRow = down.position.y in PictureTop.toPx()..(PictureTop + PictureH).toPx()
                                if (!lastFills && inRow && abs(down.position.x - edgeX) <= 24.dp.toPx()) span else null
                            }

                            var mode = if (resizeTarget != null) DragMode.RESIZE else DragMode.UNDECIDED
                            var moved = false
                            var travelled = Offset.Zero
                            var scrubMs = st.playheadMs.toFloat()
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)

                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    if (mode == DragMode.SCROLL) cb.onSeek(scrubMs.toLong())
                                    mode = DragMode.ZOOM
                                    moved = true
                                    val z = event.calculateZoom()
                                    if (z != 1f) zoomBy(z)
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                                if (mode == DragMode.ZOOM) continue
                                val change = pressed.first()
                                travelled += change.positionChange()
                                if (!moved && travelled.getDistance() > slop) {
                                    moved = true
                                    if (mode == DragMode.UNDECIDED) {
                                        mode = DragMode.SCROLL
                                        cb.onScrubStart()
                                    } else {
                                        cb.onResizePictureStart()
                                    }
                                }
                                if (!moved) continue
                                if (mode == DragMode.SCROLL) {
                                    val dx = change.position.x - change.previousPosition.x
                                    scrubMs = (scrubMs - dx * msPerPx).coerceIn(0f, latestTotal.toFloat())
                                    cb.onScrub(scrubMs.toLong())
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                } else if (mode == DragMode.RESIZE && resizeTarget != null) {
                                    // Whole seconds when zoomed out, tenths when zoomed in.
                                    val snap = if (scale < 40f) 100.0 else 1000.0
                                    val raw = timeAt(change.position.x) - resizeTarget.startMs
                                    val dur = ((raw / snap).roundToLong() * snap).toLong()
                                    cb.onResizePicture(resizeTarget.item.id, dur.coerceAtLeast(EditorUiState.MIN_PICTURE_MS))
                                }
                                change.consume()
                            }

                            if (!moved) {
                                handleTap(down.position, timeAt(down.position.x), st, cb, this)
                            } else if (mode == DragMode.SCROLL) {
                                val velocity = tracker.calculateVelocity().x
                                if (abs(velocity) < 300f) {
                                    cb.onSeek(scrubMs.toLong())
                                } else {
                                    // Keep gliding after a quick swipe, slowing down smoothly.
                                    flingJob[0] = scope.launch {
                                        var v = velocity
                                        var t = scrubMs
                                        var last = withFrameNanos { it }
                                        while (isActive && abs(v) > 60f) {
                                            val now = withFrameNanos { it }
                                            val dt = (now - last) / 1_000_000_000f
                                            last = now
                                            t = (t - v * dt * msPerPx).coerceIn(0f, latestTotal.toFloat())
                                            cb.onScrub(t.toLong())
                                            v *= exp(-4f * dt)
                                            if (t <= 0f || t >= latestTotal) break
                                        }
                                        cb.onSeek(t.toLong())
                                    }
                                }
                            }
                        }
                    }
            ) {
                val scale = msPerPx
                if (scale > 0f) drawTimeline(state, selection, scale, measurer)
            }

            // Add buttons stay at the right end of the picture and audio rows.
            RowAddButton(
                label = "Add picture",
                onClick = onAddPicture,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = PictureTop + (PictureH - 34.dp) / 2, end = 8.dp)
            )
            RowAddButton(
                label = "Add audio",
                onClick = onAddAudio,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = AudioTop + (AudioH - 34.dp) / 2, end = 8.dp)
            )
        }
    }
}

private enum class DragMode { UNDECIDED, SCROLL, RESIZE, ZOOM }

private class TimelineCallbacks(
    val onScrubStart: () -> Unit,
    val onScrub: (Long) -> Unit,
    val onSeek: (Long) -> Unit,
    val onSelect: (ClipSelection?) -> Unit,
    val onAddPicture: () -> Unit,
    val onAddAudio: () -> Unit,
    val onOpenOverlays: () -> Unit,
    val onOpenText: () -> Unit,
    val onResizePictureStart: () -> Unit,
    val onResizePicture: (String, Long) -> Unit
)

/** A tap selects the clip under the finger; a tap on an empty row opens the matching file picker. */
private fun handleTap(at: Offset, timeMs: Long, st: EditorUiState, cb: TimelineCallbacks, density: Density) = with(density) {
    val y = at.y
    when {
        y < PictureTop.toPx() -> cb.onSeek(timeMs.coerceIn(0L, st.totalDurationMs))
        y < AudioTop.toPx() -> {
            val span = st.pictureSpans.firstOrNull { timeMs in it }
            val video = st.visualClip?.takeIf { st.pictures.isEmpty() }
            when {
                span != null -> cb.onSelect(ClipSelection.Picture(span.item.id))
                video != null && timeMs in 0L until st.totalDurationMs -> cb.onSelect(ClipSelection.Video(video.id))
                st.visualClip == null -> cb.onAddPicture()
                else -> cb.onSelect(null)
            }
        }
        y < OverlayTop.toPx() -> {
            val span = st.audioSpans.firstOrNull { timeMs in it }
            when {
                span != null -> cb.onSelect(ClipSelection.Audio(span.item.id))
                st.audioParts.isEmpty() -> cb.onAddAudio()
                else -> cb.onSelect(null)
            }
        }
        y < TextTop.toPx() -> cb.onOpenOverlays()
        else -> cb.onOpenText()
    }
}

@Composable
private fun RowAddButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Indigo)
    ) {
        Icon(Icons.Default.Add, contentDescription = label, tint = Marigold, modifier = Modifier.size(20.dp))
    }
}

private val RulerSteps = longArrayOf(
    1_000L, 2_000L, 5_000L, 10_000L, 15_000L, 30_000L,
    60_000L, 2 * 60_000L, 5 * 60_000L, 10 * 60_000L, 15 * 60_000L, 30 * 60_000L,
    3_600_000L, 2 * 3_600_000L, 5 * 3_600_000L
)

private fun DrawScope.drawTimeline(
    state: EditorUiState,
    selection: ClipSelection?,
    msPerPx: Float,
    measurer: TextMeasurer
) {
    val total = state.totalDurationMs.coerceAtLeast(1_000L)
    val cx = size.width / 2f
    val playhead = state.playheadMs
    fun x(t: Long) = cx + (t - playhead) / msPerPx
    fun t(xPx: Float) = playhead + (xPx - cx) * msPerPx
    val visibleStart = t(0f).toLong().coerceAtLeast(0L)
    val visibleEnd = t(size.width).toLong().coerceAtMost(total)

    // Ruler: labelled ticks at least 64 dp apart, with minor ticks between.
    val step = RulerSteps.firstOrNull { it / msPerPx >= 64.dp.toPx() } ?: RulerSteps.last()
    val labelStyle = TextStyle(fontFamily = AnekLatin, fontSize = 11.sp, color = Dim, fontFeatureSettings = "tnum")
    val minor = step / 4
    if (minor / msPerPx >= 8.dp.toPx()) {
        var m = (visibleStart / minor) * minor
        while (m <= visibleEnd) {
            if (m % step != 0L) {
                val px = x(m)
                drawLine(Groove, Offset(px, RulerH.toPx() - 5.dp.toPx()), Offset(px, RulerH.toPx()), strokeWidth = 1.dp.toPx())
            }
            m += minor
        }
    }
    var major = (visibleStart / step) * step
    while (major <= visibleEnd) {
        val px = x(major)
        drawLine(Groove, Offset(px, RulerH.toPx() - 9.dp.toPx()), Offset(px, RulerH.toPx()), strokeWidth = 1.dp.toPx())
        drawText(measurer.measure(formatClock(major), labelStyle), topLeft = Offset(px + 3.dp.toPx(), 0f))
        major += step
    }

    val selectedId = when (selection) {
        is ClipSelection.Picture -> selection.id
        is ClipSelection.Video -> selection.id
        is ClipSelection.Audio -> selection.id
        null -> null
    }
    val pictureText = Color(0xFFCFE0FF)

    // Pictures, or the one video.
    val pictureSpans = state.pictureSpans
    val video = state.visualClip?.takeIf { pictureSpans.isEmpty() }
    when {
        pictureSpans.isNotEmpty() -> pictureSpans.forEachIndexed { i, span ->
            val lastFills = i == pictureSpans.lastIndex && state.audioDurationMs > 0L
            val selected = span.item.id == selectedId
            drawClip(span, PictureTop.toPx(), PictureH.toPx(), x(span.startMs), x(span.endMs), pictureText, selected, selected && !lastFills, measurer)
        }
        video != null -> drawClip(
            TimeSpan(video, 0L, total), PictureTop.toPx(), PictureH.toPx(), x(0L), x(total),
            pictureText, video.id == selectedId, false, measurer
        )
        else -> drawPlaceholder(PictureTop.toPx(), PictureH.toPx(), "Tap to add a picture or video", measurer)
    }

    // Audio parts, with a waveform pattern fixed to time so it moves with the clip.
    val audioSpans = state.audioSpans
    if (audioSpans.isEmpty()) {
        drawPlaceholder(AudioTop.toPx(), AudioH.toPx(), "Tap to add audio", measurer)
    } else {
        val top = AudioTop.toPx()
        val h = AudioH.toPx()
        val barMs = msPerPx * 4.dp.toPx()
        val radius = CornerRadius(8.dp.toPx())
        audioSpans.forEach { span ->
            val x0 = x(span.startMs)
            val x1 = x(span.endMs)
            if (x1 < 0f || x0 > size.width) return@forEach
            val l = x0 + 1.dp.toPx()
            val r = x1 - 1.dp.toPx()
            if (r <= l) return@forEach
            drawRoundRect(Marigold.copy(alpha = 0.16f), Offset(l, top), Size(r - l, h), radius)
            var b = floor(maxOf(span.startMs.toFloat(), t(0f)) / barMs).toLong()
            val bEnd = (minOf(span.endMs.toFloat(), t(size.width)) / barMs).toLong()
            val seed = span.item.id.hashCode() % 97
            while (b <= bEnd) {
                val bx = x((b * barMs).toLong())
                if (bx >= l + 2.dp.toPx() && bx <= r - 2.dp.toPx()) {
                    val amp = 0.2f + 0.7f * abs(sin(b * 0.61f + seed) * sin(b * 0.17f + 1.3f))
                    val bh = h * 0.7f * amp
                    drawRect(Marigold.copy(alpha = 0.55f), Offset(bx, top + (h - bh) / 2f), Size(1.6.dp.toPx(), bh))
                }
                b++
            }
            if (span.item.id == selectedId) {
                drawRoundRect(Marigold, Offset(l, top), Size(r - l, h), radius, style = Stroke(2.dp.toPx()))
            }
            // Boundary between two parts, so cuts are easy to see.
            drawLine(Night, Offset(r + 1.dp.toPx(), top), Offset(r + 1.dp.toPx(), top + h), strokeWidth = 2.dp.toPx())
            drawLabel(span.item.displayName, l, r, top, h, Color(0xFFFFE2A8), withPill = true, measurer = measurer)
        }
    }

    // Overlays and text run for the whole video.
    val overlayNames = buildList {
        addAll(state.stickers.map { it.displayName })
        if (state.exportSettings.animatedNeonBar) add("Neon bar")
        if (state.exportSettings.neonFrameBorder) add("Neon frame")
    }
    if (overlayNames.isEmpty()) {
        drawPlaceholder(OverlayTop.toPx(), LayerH.toPx(), "Tap to add a GIF, logo or neon bar", measurer, rightInset = 8.dp)
    } else {
        drawLayerBar(OverlayTop.toPx(), x(0L), x(total), Mint, Color(0xFFBFF3DC), overlayNames.joinToString(", "), measurer)
    }
    if (state.textLayers.isEmpty()) {
        drawPlaceholder(TextTop.toPx(), LayerH.toPx(), "Tap to add a title or watermark", measurer, rightInset = 8.dp)
    } else {
        drawLayerBar(TextTop.toPx(), x(0L), x(total), Lilac, Color(0xFFE6D8FF), state.textLayers.joinToString(", ") { it.text }, measurer)
    }

    // Playhead, fixed in the middle.
    drawLine(Paper, Offset(cx, 11.dp.toPx()), Offset(cx, size.height), strokeWidth = 2.dp.toPx())
    drawCircle(Dusk, radius = 9.dp.toPx(), center = Offset(cx, 11.dp.toPx()))
    drawCircle(Marigold, radius = 7.dp.toPx(), center = Offset(cx, 11.dp.toPx()))
}

private fun DrawScope.drawClip(
    span: TimeSpan<VisualClip>,
    top: Float,
    height: Float,
    x0: Float,
    x1: Float,
    labelColor: Color,
    selected: Boolean,
    showEndHandle: Boolean,
    measurer: TextMeasurer
) {
    if (span.lengthMs <= 0L || x1 < 0f || x0 > size.width) return
    val l = x0 + 1.dp.toPx()
    val r = x1 - 1.dp.toPx()
    if (r <= l) return
    val radius = CornerRadius(8.dp.toPx())
    drawRoundRect(Sky.copy(alpha = 0.22f), Offset(l, top), Size(r - l, height), radius)
    if (selected) drawRoundRect(Marigold, Offset(l, top), Size(r - l, height), radius, style = Stroke(2.dp.toPx()))
    drawLabel(span.item.displayName, l, r, top, height, labelColor, withPill = false, measurer = measurer)
    if (showEndHandle) {
        // A grip on the right edge: drag it to make the picture show longer or shorter.
        val hw = 12.dp.toPx()
        drawRoundRect(Marigold, Offset(r - hw / 2f, top - 2.dp.toPx()), Size(hw, height + 4.dp.toPx()), CornerRadius(4.dp.toPx()))
        drawLine(Ink, Offset(r - 2.dp.toPx(), top + height * 0.32f), Offset(r - 2.dp.toPx(), top + height * 0.68f), strokeWidth = 1.5.dp.toPx())
        drawLine(Ink, Offset(r + 2.dp.toPx(), top + height * 0.32f), Offset(r + 2.dp.toPx(), top + height * 0.68f), strokeWidth = 1.5.dp.toPx())
    }
}

private fun DrawScope.drawLayerBar(top: Float, x0: Float, x1: Float, color: Color, textColor: Color, label: String, measurer: TextMeasurer) {
    val l = maxOf(x0, -20f)
    val r = minOf(x1, size.width + 20f)
    if (r <= l) return
    drawRoundRect(color.copy(alpha = 0.2f), Offset(l, top), Size(r - l, LayerH.toPx()), CornerRadius(8.dp.toPx()))
    drawLabel(label, l, r, top, LayerH.toPx(), textColor, withPill = false, measurer = measurer)
}

private fun DrawScope.drawPlaceholder(top: Float, height: Float, text: String, measurer: TextMeasurer, rightInset: Dp = 50.dp) {
    val l = 8.dp.toPx()
    val r = size.width - rightInset.toPx()
    drawRoundRect(Night, Offset(l, top), Size(r - l, height), CornerRadius(8.dp.toPx()))
    drawRoundRect(Hairline, Offset(l, top), Size(r - l, height), CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
    drawLabel(text, l, r, top, height, Mist, withPill = false, measurer = measurer, weight = FontWeight.Normal)
}

/** A one-line label that stays inside the visible part of its clip. */
private fun DrawScope.drawLabel(
    text: String,
    left: Float,
    right: Float,
    top: Float,
    height: Float,
    color: Color,
    withPill: Boolean,
    measurer: TextMeasurer,
    weight: FontWeight = FontWeight.Medium
) {
    val pad = 10.dp.toPx()
    val start = maxOf(left, 0f) + pad
    val end = minOf(right, size.width) - pad
    val maxW = (end - start).toInt()
    if (maxW < 24.dp.toPx()) return
    val layout = measurer.measure(
        text = text,
        style = TextStyle(fontFamily = AnekLatin, fontSize = 13.sp, fontWeight = weight, color = color),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = maxW)
    )
    val y = top + (height - layout.size.height) / 2f
    if (withPill) {
        drawRoundRect(
            Night.copy(alpha = 0.7f),
            Offset(start - 6.dp.toPx(), y - 1.dp.toPx()),
            Size(layout.size.width + 12.dp.toPx(), layout.size.height + 2.dp.toPx()),
            CornerRadius(6.dp.toPx())
        )
    }
    drawText(layout, topLeft = Offset(start, y))
}

/** "01:02:03", always with hours. YouTube chapter lists rely on this exact format. */
fun formatTimecode(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}
