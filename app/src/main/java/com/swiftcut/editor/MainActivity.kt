package com.swiftcut.editor

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.swiftcut.editor.model.*
import com.swiftcut.editor.ui.components.MultiTrackTimeline
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.ui.theme.*
import com.swiftcut.editor.viewmodel.EditorViewModel
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SwiftCutTheme {
                SwiftCutEditorScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwiftCutEditorScreen(vm: EditorViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current

    var showTextSheet by remember { mutableStateOf(false) }
    var showCanvasSheet by remember { mutableStateOf(false) }
    var showTrimSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showMediaChoiceDialog by remember { mutableStateOf(false) }
    var pendingVisualType by remember { mutableStateOf(VisualType.STATIC_IMAGE) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val visualPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            vm.selectVisualMedia(uri, pendingVisualType)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            vm.selectAudioMedia(uri)
        }
    }

    val exoPlayer = remember { ExoPlayer.Builder(context).build() }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    LaunchedEffect(state.visualClip?.uri, state.audioClip?.uri) {
        val previewUri = when (state.visualClip?.type) {
            VisualType.STANDARD_VIDEO, VisualType.LOOP_VIDEO -> state.visualClip?.uri
            else -> state.audioClip?.uri
        }
        if (previewUri != null) {
            exoPlayer.setMediaItem(MediaItem.fromUri(previewUri))
            exoPlayer.prepare()
        }
    }

    // Live playhead sync while playing
    LaunchedEffect(state.isPlaying) {
        while (state.isPlaying) {
            vm.updatePlayhead(exoPlayer.currentPosition)
            delay(200L)
        }
    }

    Scaffold(
        containerColor = AmoledBlack,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AmoledBlack),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SwiftCut", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 18.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            state.exportSettings.aspectRatio.label,
                            color = AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(AccentCyan.copy(alpha = 0.15f))
                                .clickable { showCanvasSheet = true }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                },
                actions = {
                    Button(
                        onClick = { showExportSheet = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.padding(end = 10.dp)
                    ) {
                        Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 1. Pro Video / Image Preview Canvas with Aspect Ratio + Blur BG + Draggable Text
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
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
                        .onSizeChanged { canvasSize = it },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.visualClip != null && state.visualClip?.type != VisualType.STATIC_IMAGE) {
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
                        val imgUri = state.visualClip!!.uri
                        if (state.exportSettings.backgroundStyle == CanvasBackgroundStyle.BLUR) {
                            AsyncImage(
                                model = imgUri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(22.dp)
                            )
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.25f))
                            )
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
                            modifier = Modifier.clickable { showMediaChoiceDialog = true }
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

                    // Draggable Live Text Overlay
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
                                            vm.moveTextOverlay(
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

            // 2. Transport Controls Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AmoledBlack)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "${formatTimecode(state.playheadMs)} / ${formatTimecode(state.totalDurationMs)}",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                IconButton(onClick = {
                    val nextPlay = !state.isPlaying
                    vm.setPlaying(nextPlay)
                    if (nextPlay) exoPlayer.play() else exoPlayer.pause()
                }) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                        contentDescription = "Play/Pause",
                        tint = AccentCyan,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Text(
                    text = "${state.exportSettings.backgroundStyle.label} • Fast",
                    color = AccentCyan,
                    fontSize = 11.sp
                )
            }

            // 3. 10-Hour Safe Multi-Track Timeline
            MultiTrackTimeline(
                state = state,
                onSeek = { ms ->
                    vm.updatePlayhead(ms)
                    exoPlayer.seekTo(ms)
                }
            )

            // 4. Bottom 5-Tool Pro Dock
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AmoledBlack)
                    .padding(vertical = 10.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                DockButton(Icons.Default.PermMedia, "Media") { showMediaChoiceDialog = true }
                DockButton(Icons.Default.LibraryMusic, "Audio") { audioPicker.launch(arrayOf("audio/*")) }
                DockButton(Icons.Default.Title, "Text") { showTextSheet = true }
                DockButton(Icons.Default.AspectRatio, "Canvas") { showCanvasSheet = true }
                DockButton(Icons.Default.ContentCut, "Trim") { showTrimSheet = true }
            }
        }
    }

    // Media Source Picker Dialog
    if (showMediaChoiceDialog) {
        AlertDialog(
            onDismissRequest = { showMediaChoiceDialog = false },
            containerColor = EditorCard,
            title = { Text("Choose Visual Source", color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            pendingVisualType = VisualType.STATIC_IMAGE
                            showMediaChoiceDialog = false
                            visualPicker.launch(arrayOf("image/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Static Image (10-Hr Instant Mode)") }

                    Button(
                        onClick = {
                            pendingVisualType = VisualType.LOOP_VIDEO
                            showMediaChoiceDialog = false
                            visualPicker.launch(arrayOf("video/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Looping Video (10-Hr Instant)") }

                    OutlinedButton(
                        onClick = {
                            pendingVisualType = VisualType.STANDARD_VIDEO
                            showMediaChoiceDialog = false
                            visualPicker.launch(arrayOf("video/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Standard Video (Lossless Cut)") }
                }
            },
            confirmButton = {}
        )
    }

    // Canvas Aspect Ratio & Blur Background Sheet
    if (showCanvasSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCanvasSheet = false },
            containerColor = EditorSurface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Canvas & Background", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Aspect Ratio", color = TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectRatioPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.exportSettings.aspectRatio == preset,
                            onClick = { vm.updateExportSettings { it.copy(aspectRatio = preset) } },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Text("Background Fill", color = TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CanvasBackgroundStyle.entries.forEach { style ->
                        FilterChip(
                            selected = state.exportSettings.backgroundStyle == style,
                            onClick = { vm.updateExportSettings { it.copy(backgroundStyle = style) } },
                            label = { Text(style.label) }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Pro Text Overlay Sheet (Text + Color + Size + Background Pill)
    if (showTextSheet) {
        var textInput by remember { mutableStateOf(state.textOverlay?.text ?: "") }
        var fontSize by remember { mutableFloatStateOf((state.textOverlay?.fontSizeSp ?: 44).toFloat()) }
        var selectedColor by remember { mutableStateOf(state.textOverlay?.colorHex ?: "#FFFFFF") }
        var showPill by remember { mutableStateOf(state.textOverlay?.showBackgroundPill ?: true) }
        val palette = listOf("#FFFFFF", "#FACC15", "#22D3EE", "#FB7185", "#4ADE80")

        ModalBottomSheet(
            onDismissRequest = { showTextSheet = false },
            containerColor = EditorSurface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Title / Watermark Overlay", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Tip: Drag text directly on the preview to reposition.", color = TextSecondary, fontSize = 11.sp)
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    placeholder = { Text("Enter channel name or title...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    palette.forEach { hex ->
                        val c = Color(AndroidColor.parseColor(hex))
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (selectedColor == hex) 3.dp else 1.dp,
                                    color = if (selectedColor == hex) AccentCyan else Color.Gray,
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = hex }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    FilterChip(
                        selected = showPill,
                        onClick = { showPill = !showPill },
                        label = { Text("BG Box") }
                    )
                }
                Text("Size: ${fontSize.toInt()}px", color = TextSecondary, fontSize = 12.sp)
                Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 24f..80f)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            vm.updateTextOverlay("")
                            showTextSheet = false
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Remove") }
                    Button(
                        onClick = {
                            vm.updateTextOverlay(textInput, fontSize.toInt(), selectedColor, showPill)
                            showTextSheet = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                        modifier = Modifier.weight(1f)
                    ) { Text("Apply", fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Pro Trim Sheet (RangeSlider for long audio/video)
    if (showTrimSheet) {
        val maxDur = (state.audioClip?.durationMs ?: state.visualClip?.durationMs ?: 10_000L).coerceAtLeast(1000L)
        val curStart = state.audioClip?.trimStartMs ?: state.visualClip?.trimStartMs ?: 0L
        val curEnd = state.audioClip?.trimEndMs ?: state.visualClip?.trimEndMs ?: maxDur
        var sliderRange by remember(maxDur, curStart, curEnd) {
            mutableStateOf(curStart.toFloat()..curEnd.toFloat())
        }

        ModalBottomSheet(
            onDismissRequest = { showTrimSheet = false },
            containerColor = EditorSurface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Lossless Trim", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Start: ${formatTimecode(sliderRange.start.toLong())}", color = AccentCyan, fontSize = 13.sp)
                    Text("End: ${formatTimecode(sliderRange.endInclusive.toLong())}", color = AccentCyan, fontSize = 13.sp)
                }
                RangeSlider(
                    value = sliderRange,
                    onValueChange = { sliderRange = it },
                    valueRange = 0f..maxDur.toFloat()
                )
                Text(
                    "Final Duration: ${formatTimecode((sliderRange.endInclusive - sliderRange.start).toLong())}",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Button(
                    onClick = {
                        vm.updateTrimRange(sliderRange.start.toLong(), sliderRange.endInclusive.toLong())
                        showTrimSheet = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Apply Trim", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Export Bottom Sheet
    if (showExportSheet) {
        ModalBottomSheet(
            onDismissRequest = { showExportSheet = false },
            containerColor = EditorSurface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Fast Export Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${state.exportSettings.targetWidth}×${state.exportSettings.targetHeight} • Zero-Reencode Stream Copy",
                    color = AccentCyan,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = state.exportSettings.outputFileName,
                    onValueChange = { name -> vm.updateExportSettings { it.copy(outputFileName = name) } },
                    label = { Text("Output File Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutputContainer.entries.forEach { container ->
                        FilterChip(
                            selected = state.exportSettings.container == container,
                            onClick = { vm.updateExportSettings { it.copy(container = container) } },
                            label = { Text(container.ext.uppercase()) }
                        )
                    }
                    ExportResolution.entries.forEach { res ->
                        FilterChip(
                            selected = state.exportSettings.resolution == res,
                            onClick = { vm.updateExportSettings { it.copy(resolution = res) } },
                            label = { Text(res.label) }
                        )
                    }
                }
                Button(
                    onClick = {
                        showExportSheet = false
                        vm.startExport()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Start Instant Export", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Export Progress / Result Dialog
    when (val exp = state.exportState) {
        is ExportState.Running -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = EditorCard,
                title = { Text("Exporting...", color = TextPrimary) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(exp.stage, color = TextSecondary, fontSize = 13.sp)
                        LinearProgressIndicator(
                            progress = { exp.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = AccentCyan
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${exp.progressPercent}%", color = TextPrimary, fontWeight = FontWeight.Bold)
                            if (exp.speedLabel.isNotBlank()) {
                                Text("Speed: ${exp.speedLabel}", color = AccentCyan, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { vm.cancelExport() }) { Text("Cancel", color = Color.Red) }
                }
            )
        }
        is ExportState.Success -> {
            AlertDialog(
                onDismissRequest = { vm.dismissExportResult() },
                containerColor = EditorCard,
                title = { Text("Export Complete!", color = AccentCyan) },
                text = {
                    Text(
                        "Saved in ${String.format(Locale.US, "%.1f", exp.elapsedSeconds)} seconds! — Location: ${exp.outputPath}",
                        color = TextPrimary,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Row {
                        if (exp.contentUri != null) {
                            TextButton(onClick = {
                                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(exp.contentUri, "video/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(viewIntent) }
                            }) { Text("Play Video", color = AccentCyan) }
                        }
                        TextButton(onClick = { vm.dismissExportResult() }) { Text("Done", color = TextPrimary) }
                    }
                }
            )
        }
        is ExportState.Error -> {
            AlertDialog(
                onDismissRequest = { vm.dismissExportResult() },
                containerColor = EditorCard,
                title = { Text("Export Failed", color = Color.Red) },
                text = { Text(exp.message, color = TextPrimary, fontSize = 12.sp) },
                confirmButton = {
                    TextButton(onClick = { vm.dismissExportResult() }) { Text("OK") }
                }
            )
        }
        ExportState.Idle -> {}
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = TextPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = TextSecondary, fontSize = 11.sp)
    }
}
