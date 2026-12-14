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
    onCenterSelected: () -> Unit,
    onEditSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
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

    val hasSelectedLayer = state.selectedStickerId != null || state.selectedTextId != null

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
                val imgUri = state.visualClip.uri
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

            // Draggable GIF & PNG Stickers
            state.stickers.forEach { st ->
                val isSelected = state.selectedStickerId == st.id
                val offsetX = ((st.normalizedX - 0.5f) * canvasSize.width).roundToInt()
                val offsetY = ((st.normalizedY - 0.5f) * canvasSize.height).roundToInt()
                val stickerWidthDp = with(density) { (canvasSize.width * st.widthFraction).toDp() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetX, offsetY) }
                        .graphicsLayer { rotationZ = st.rotationDeg }
                        .width(stickerWidthDp.coerceAtLeast(36.dp))
                        .alpha(st.opacity)
                        .then(if (isSelected) Modifier.border(2.dp, Marigold, RoundedCornerShape(4.dp)) else Modifier)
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
                        .clickable { onSelectSticker(st.id) }
                ) {
                    AsyncImage(model = st.uri, contentDescription = st.displayName, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
                }
            }

            // Multiple Draggable Text Layers
            state.textLayers.forEach { overlay ->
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

                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetX, offsetY) }
                        .then(if (isSelected) Modifier.border(2.dp, Marigold, RoundedCornerShape(6.dp)) else Modifier)
                        .pointerInput(overlay.id, canvasSize) {
                            detectDragGestures(onDragStart = { onSelectText(overlay.id) }) { change, dragAmount ->
                                change.consume()
                                if (canvasSize.width > 0 && canvasSize.height > 0) {
                                    onMoveText(overlay.id, dragAmount.x / canvasSize.width.toFloat(), dragAmount.y / canvasSize.height.toFloat())
                                }
                            }
                        }
                        .clickable { onSelectText(overlay.id) }
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (overlay.showBackgroundPill) Color.Black.copy(alpha = 0.58f) else Color.Transparent)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = overlay.text,
                        color = parsedColor,
                        fontFamily = fontFamily,
                        fontSize = (overlay.fontSizeSp * 0.42f).sp,
                        fontWeight = FontWeight.Bold
                    )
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

        // Actions for the selected overlay or text.
        if (hasSelectedLayer) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Dusk)
                    .border(1.dp, Hairline, RoundedCornerShape(50))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onCenterSelected, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.FilterCenterFocus, contentDescription = "Center layer", tint = Paper, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onEditSelected, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit layer", tint = Paper, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDeleteSelected, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete layer", tint = Ember, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
