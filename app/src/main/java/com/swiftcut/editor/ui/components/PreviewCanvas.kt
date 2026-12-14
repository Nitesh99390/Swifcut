package com.swiftcut.editor.ui.components

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.swiftcut.editor.model.*
import com.swiftcut.editor.ui.theme.*
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PreviewCanvas(
    state: EditorUiState,
    exoPlayer: ExoPlayer,
    onAddMediaClick: () -> Unit,
    onSelectSticker: (String?) -> Unit,
    onMoveSticker: (String, Float, Float) -> Unit,
    onTransformSticker: (String, Float, Float) -> Unit,
    onSelectText: (String?) -> Unit,
    onMoveText: (String, Float, Float) -> Unit,
    onResizeText: (String, Int) -> Unit,
    onResizeSticker: (String, Float) -> Unit,
    onLayerGestureStart: () -> Unit,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val infiniteTransition = rememberInfiniteTransition(label = "neon_bar")
    val barSwing by infiniteTransition.animateFloat(
        initialValue = -0.32f,
        targetValue = 0.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(3000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar_swing"
    )

    // In a picture project, show the picture that is on screen at the playhead.
    val pictureUri = state.pictureSpans.firstOrNull { state.playheadMs in it }?.item?.uri
        ?: state.pictureSpans.lastOrNull { it.lengthMs > 0L }?.item?.uri
        ?: state.visualClip?.uri

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(PreviewBlack),
        contentAlignment = Alignment.Center
    ) {
        var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

        Box(
            modifier = Modifier
                .aspectRatio(state.exportSettings.aspectRatio.ratio)
                .background(PreviewBlack)
                .onSizeChanged { canvasSize = it }
                .clickable {
                    onSelectSticker(null)
                    onSelectText(null)
                },
            contentAlignment = Alignment.Center
        ) {
            if (state.visualClip != null && state.visualClip.type != VisualType.STATIC_IMAGE) {
                AndroidView(
                    factory = { ctx -> PlayerView(ctx).apply { player = exoPlayer; useController = false } },
                    modifier = Modifier.fillMaxSize()
                )
            } else if (state.visualClip != null) {
                val imgUri = pictureUri
                if (state.exportSettings.backgroundStyle == CanvasBackgroundStyle.BLUR) {
                    AsyncImage(model = imgUri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().blur(22.dp))
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
                }
                AsyncImage(
                    model = imgUri,
                    contentDescription = "Preview",
                    contentScale = if (state.exportSettings.backgroundStyle == CanvasBackgroundStyle.CROP_FILL) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onAddMediaClick)
                        .padding(20.dp)
                ) {
                    Box(
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(Indigo),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, tint = Marigold, modifier = Modifier.size(28.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Add a cover image or a video", style = SwiftType.BodyStrong, color = Paper)
                    Text("Tap here to pick one", style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist)
                }
            }

            // Color Filter Preview Tint
            state.exportSettings.colorFilter.previewTintHex?.let { tintHex ->
                val tintColor = remember(tintHex) { runCatching { Color(AndroidColor.parseColor(tintHex)) }.getOrDefault(Color.Transparent) }
                Box(Modifier.fillMaxSize().background(tintColor))
            }

            // Snap-to-Center Guides
            val activeSnapX = state.stickers.find { it.id == state.selectedStickerId }?.normalizedX
                ?: state.textLayers.find { it.id == state.selectedTextId }?.normalizedX
            val activeSnapY = state.stickers.find { it.id == state.selectedStickerId }?.normalizedY
                ?: state.textLayers.find { it.id == state.selectedTextId }?.normalizedY

            if (activeSnapX != null || activeSnapY != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (activeSnapX != null && abs(activeSnapX - 0.5f) < 0.01f) {
                        drawLine(Marigold.copy(alpha = 0.7f), Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), strokeWidth = 2f)
                    }
                    if (activeSnapY != null && abs(activeSnapY - 0.5f) < 0.01f) {
                        drawLine(Marigold.copy(alpha = 0.7f), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 2f)
                    }
                }
            }

            // Neon frame, in the same cyan the export draws.
            if (state.exportSettings.neonFrameBorder) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                        .border(2.5.dp, NeonCyan.copy(alpha = 0.78f), RoundedCornerShape(6.dp))
                )
            }

            // Built-in Animated Neon Pulse Bar
            if (state.exportSettings.animatedNeonBar) {
                val barOffsetPx = (barSwing * canvasSize.width).roundToInt()
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .offset { IntOffset(barOffsetPx, 0) }
                        .fillMaxWidth(0.28f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(NeonCyan.copy(alpha = 0.85f))
                )
            }

            // GIF and PNG overlays, the same size as in the export: a share of the video's width.
            state.stickers.forEach { st ->
                key(st.id) {
                    val isSelected = state.selectedStickerId == st.id
                    val offsetX = ((st.normalizedX - 0.5f) * canvasSize.width).roundToInt()
                    val offsetY = ((st.normalizedY - 0.5f) * canvasSize.height).roundToInt()
                    val stickerWidthDp = with(density) { (canvasSize.width * st.widthFraction).toDp() }
                    val latest by rememberUpdatedState(st)
                    var startWidth by remember { mutableFloatStateOf(st.widthFraction) }

                    LayerFrame(
                        selected = isSelected,
                        modifier = Modifier
                            .wrapContentSize(unbounded = true)
                            .offset { IntOffset(offsetX, offsetY) }
                            .graphicsLayer { rotationZ = st.rotationDeg }
                            .pointerInput(st.id, canvasSize) {
                                detectTransformGestures { _, pan, zoom, rotation ->
                                    onSelectSticker(st.id)
                                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                                        onMoveSticker(st.id, pan.x / canvasSize.width.toFloat(), pan.y / canvasSize.height.toFloat())
                                    }
                                    if (abs(zoom - 1f) > 0.005f || abs(rotation) > 0.2f) {
                                        onTransformSticker(st.id, zoom, rotation)
                                    }
                                }
                            }
                            .clickable { onSelectSticker(st.id) },
                        onResizeStart = {
                            startWidth = latest.widthFraction
                            onLayerGestureStart()
                        },
                        onResize = { k -> onResizeSticker(latest.id, startWidth * k) }
                    ) {
                        AsyncImage(
                            model = st.uri,
                            contentDescription = st.displayName,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .width(stickerWidthDp.coerceAtLeast(12.dp))
                                .alpha(st.opacity)
                        )
                    }
                }
            }

            // Text layers, drawn at the size the export uses: the export's font size is in pixels of a
            // 1080-pixel-tall frame, so the preview scales it to the preview's height.
            state.textLayers.forEach { overlay ->
                key(overlay.id) {
                    val isSelected = state.selectedTextId == overlay.id
                    val parsedColor = remember(overlay.colorHex) { runCatching { Color(AndroidColor.parseColor(overlay.colorHex)) }.getOrDefault(Color.White) }
                    val fontFamily = remember(overlay.customFontPath) {
                        val path = overlay.customFontPath
                        if (!path.isNullOrBlank() && File(path).exists()) {
                            runCatching { FontFamily(Typeface.createFromFile(File(path))) }.getOrDefault(FontFamily.Default)
                        } else FontFamily.Default
                    }
                    val offsetX = ((overlay.normalizedX - 0.5f) * canvasSize.width).roundToInt()
                    val offsetY = ((overlay.normalizedY - 0.5f) * canvasSize.height).roundToInt()
                    val previewH = canvasSize.height.toFloat()
                    val fontSize = with(density) { (overlay.fontSizeSp * previewH / 1080f).coerceAtLeast(4f).toSp() }
                    val boxPad = with(density) { (14f * previewH / state.exportSettings.targetHeight).toDp() }
                    val latest by rememberUpdatedState(overlay)
                    var startSize by remember { mutableIntStateOf(overlay.fontSizeSp) }

                    LayerFrame(
                        selected = isSelected,
                        modifier = Modifier
                            .wrapContentSize(unbounded = true)
                            .offset { IntOffset(offsetX, offsetY) }
                            .pointerInput(overlay.id, canvasSize) {
                                detectDragGestures(onDragStart = { onSelectText(overlay.id); onLayerGestureStart() }) { change, dragAmount ->
                                    change.consume()
                                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                                        onMoveText(overlay.id, dragAmount.x / canvasSize.width.toFloat(), dragAmount.y / canvasSize.height.toFloat())
                                    }
                                }
                            }
                            .clickable { onSelectText(overlay.id) },
                        onResizeStart = {
                            startSize = latest.fontSizeSp
                            onLayerGestureStart()
                        },
                        onResize = { k -> onResizeText(latest.id, (startSize * k).roundToInt()) }
                    ) {
                        Text(
                            text = overlay.text,
                            color = parsedColor,
                            fontFamily = fontFamily,
                            fontSize = fontSize,
                            fontWeight = FontWeight.Bold,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier
                                .background(if (overlay.showBackgroundPill) Color.Black.copy(alpha = 0.55f) else Color.Transparent)
                                .padding(if (overlay.showBackgroundPill) boxPad else 0.dp)
                        )
                    }
                }
            }
        }

        // In full screen the timeline is hidden, so the time moves onto the preview.
        if (isFullscreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Dusk.copy(alpha = 0.85f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "${formatClock(state.playheadMs)} / ${formatClock(state.totalDurationMs)}",
                    style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = Paper
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 12.dp)
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Dusk.copy(alpha = 0.85f))
                .clickable(onClick = onToggleFullscreen),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                contentDescription = if (isFullscreen) "Leave full screen" else "Full screen",
                tint = Paper,
                modifier = Modifier.size(20.dp)
            )
        }

    }
}

/**
 * A text or overlay on the preview. When selected it gets an outline and a handle on each corner;
 * dragging any corner away from the middle makes it bigger, towards the middle smaller.
 * [onResize] gets the size factor since the drag started.
 */
@Composable
private fun LayerFrame(
    selected: Boolean,
    modifier: Modifier,
    onResizeStart: () -> Unit,
    onResize: (Float) -> Unit,
    content: @Composable () -> Unit
) {
    var frameSize by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier = modifier.onSizeChanged { frameSize = it }) {
        Box(
            modifier = Modifier
                .padding(HandleSize / 2)
                .then(if (selected) Modifier.border(1.5.dp, Marigold) else Modifier)
        ) {
            content()
        }
        if (selected) {
            CornerHandle(Alignment.TopStart, -1f, -1f, frameSize, onResizeStart, onResize)
            CornerHandle(Alignment.TopEnd, 1f, -1f, frameSize, onResizeStart, onResize)
            CornerHandle(Alignment.BottomStart, -1f, 1f, frameSize, onResizeStart, onResize)
            CornerHandle(Alignment.BottomEnd, 1f, 1f, frameSize, onResizeStart, onResize)
        }
    }
}

private val HandleSize = 28.dp

@Composable
private fun BoxScope.CornerHandle(
    corner: Alignment,
    signX: Float,
    signY: Float,
    frameSize: IntSize,
    onResizeStart: () -> Unit,
    onResize: (Float) -> Unit
) {
    val start by rememberUpdatedState(onResizeStart)
    val resize by rememberUpdatedState(onResize)
    val frame by rememberUpdatedState(frameSize)
    Box(
        modifier = Modifier
            .align(corner)
            .size(HandleSize)
            .pointerInput(Unit) {
                var from = Offset.Zero
                var moved = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        // Where this corner sits, measured from the middle of the layer.
                        val half = HandleSize.toPx() / 2f
                        from = Offset(signX * (frame.width / 2f - half), signY * (frame.height / 2f - half))
                        moved = Offset.Zero
                        start()
                    }
                ) { change, drag ->
                    change.consume()
                    moved += drag
                    val d0 = from.getDistance()
                    if (d0 > 1f) resize(((from + moved).getDistance() / d0).coerceIn(0.05f, 20f))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(Marigold)
                .border(2.dp, Ink, CircleShape)
        )
    }
}
