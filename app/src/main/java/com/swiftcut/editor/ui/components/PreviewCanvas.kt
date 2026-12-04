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
            .background(Color(0xFF050507))
            .padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

        Box(
            modifier = Modifier
                .aspectRatio(state.exportSettings.aspectRatio.ratio)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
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
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onAddMediaClick)) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(46.dp))
                    Spacer(Modifier.height(6.dp))
                    Text("Tap to Add Image or Video", color = TextSecondary, fontSize = 13.sp)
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
                        drawLine(AccentCyan.copy(alpha = 0.65f), Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), strokeWidth = 2f)
                    }
                    if (activeSnapY != null && abs(activeSnapY - 0.5f) < 0.01f) {
                        drawLine(AccentCyan.copy(alpha = 0.65f), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 2f)
                    }
                }
            }

            // Built-in Glowing Neon Frame Border
            if (state.exportSettings.neonFrameBorder) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                        .border(2.5.dp, AccentCyan.copy(alpha = 0.78f), RoundedCornerShape(6.dp))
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
                        .background(AccentCyan.copy(alpha = 0.85f))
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
                        .then(if (isSelected) Modifier.border(1.5.dp, AccentCyan, RoundedCornerShape(4.dp)) else Modifier)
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
                        .then(if (isSelected) Modifier.border(1.5.dp, TrackTextPurple, RoundedCornerShape(6.dp)) else Modifier)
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

        // LibreCuts-style Floating Timecode Pill (Bottom-Left)
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, bottom = 14.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 12.dp, vertical = 5.dp)
        ) {
            Text(
                text = "${formatTimecode(state.playheadMs)} / ${formatTimecode(state.totalDurationMs)}",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // LibreCuts-style Circular Fullscreen Button (Bottom-Right)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 14.dp)
                .size(36.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color.Black.copy(alpha = 0.65f))
                .clickable(onClick = onToggleFullscreen),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                contentDescription = "Fullscreen",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }

        // Floating Quick-Action Pill when a Sticker or Text layer is selected
        if (hasSelectedLayer) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xDD14141A))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onCenterSelected, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.FilterCenterFocus, contentDescription = "Center", tint = AccentCyan, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onEditSelected, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDeleteSelected, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFFB7185), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
