package com.swiftcut.editor.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.roundToInt

@Composable
fun PreviewCanvas(
    state: EditorUiState,
    exoPlayer: ExoPlayer,
    onAddMediaClick: () -> Unit,
    onSelectSticker: (String?) -> Unit,
    onMoveSticker: (String, Float, Float) -> Unit,
    onMoveText: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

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
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                .onSizeChanged { canvasSize = it }
                .clickable { onSelectSticker(null) },
            contentAlignment = Alignment.Center
        ) {
            // Base Visual Layer
            if (state.visualClip != null && state.visualClip.type != VisualType.STATIC_IMAGE) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else if (state.visualClip != null) {
                val imgUri = state.visualClip.uri
                if (state.exportSettings.backgroundStyle == CanvasBackgroundStyle.BLUR) {
                    AsyncImage(
                        model = imgUri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(22.dp)
                    )
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
                }
                AsyncImage(
                    model = imgUri,
                    contentDescription = "Preview",
                    contentScale = if (state.exportSettings.backgroundStyle == CanvasBackgroundStyle.CROP_FILL)
                        ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable(onClick = onAddMediaClick)
                ) {
                    Icon(
                        imageVector = Icons.Default.AddPhotoAlternate,
                        contentDescription = null,
                        tint = AccentCyan,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Tap to Add Image or Video", color = TextSecondary, fontSize = 13.sp)
                }
            }

            // Live Color Filter Preview Overlay Tint
            state.exportSettings.colorFilter.previewTintHex?.let { tintHex ->
                val tintColor = remember(tintHex) {
                    runCatching { Color(AndroidColor.parseColor(tintHex)) }.getOrDefault(Color.Transparent)
                }
                Box(Modifier.fillMaxSize().background(tintColor))
            }

            // Live Draggable Animated GIF & PNG Stickers
            state.stickers.forEach { st ->
                val isSelected = state.selectedStickerId == st.id
                val offsetX = ((st.normalizedX - 0.5f) * canvasSize.width).roundToInt()
                val offsetY = ((st.normalizedY - 0.5f) * canvasSize.height).roundToInt()
                val stickerWidthDp = with(density) { (canvasSize.width * st.widthFraction).toDp() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetX, offsetY) }
                        .width(stickerWidthDp.coerceAtLeast(36.dp))
                        .alpha(st.opacity)
                        .then(
                            if (isSelected) Modifier.border(1.5.dp, AccentCyan, RoundedCornerShape(4.dp))
                            else Modifier
                        )
                        .pointerInput(st.id, canvasSize) {
                            detectDragGestures(
                                onDragStart = { onSelectSticker(st.id) }
                            ) { change, dragAmount ->
                                change.consume()
                                if (canvasSize.width > 0 && canvasSize.height > 0) {
                                    onMoveSticker(
                                        st.id,
                                        dragAmount.x / canvasSize.width.toFloat(),
                                        dragAmount.y / canvasSize.height.toFloat()
                                    )
                                }
                            }
                        }
                        .clickable { onSelectSticker(st.id) }
                ) {
                    AsyncImage(
                        model = st.uri,
                        contentDescription = st.displayName,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Live Draggable Text Overlay
            state.textOverlay?.let { overlay ->
                val parsedColor = remember(overlay.colorHex) {
                    runCatching { Color(AndroidColor.parseColor(overlay.colorHex)) }.getOrDefault(Color.White)
                }
                val offsetX = ((overlay.normalizedX - 0.5f) * canvasSize.width).roundToInt()
                val offsetY = ((overlay.normalizedY - 0.5f) * canvasSize.height).roundToInt()

                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetX, offsetY) }
                        .pointerInput(canvasSize) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                if (canvasSize.width > 0 && canvasSize.height > 0) {
                                    onMoveText(
                                        dragAmount.x / canvasSize.width.toFloat(),
                                        dragAmount.y / canvasSize.height.toFloat()
                                    )
                                }
                            }
                        }
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (overlay.showBackgroundPill) Color.Black.copy(alpha = 0.58f)
                            else Color.Transparent
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = overlay.text,
                        color = parsedColor,
                        fontSize = (overlay.fontSizeSp * 0.42f).sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
