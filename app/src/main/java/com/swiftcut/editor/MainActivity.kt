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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.swiftcut.editor.model.*
import com.swiftcut.editor.ui.components.MultiTrackTimeline
import com.swiftcut.editor.ui.components.PreviewCanvas
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.ui.theme.*
import com.swiftcut.editor.viewmodel.EditorViewModel
import kotlinx.coroutines.delay
import java.util.Locale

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

    var showStickerSheet by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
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

    val visualPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.selectVisualMedia(uri, pendingVisualType)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.selectAudioMedia(uri)
        }
    }

    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.addSticker(uri)
        }
    }

    val exoPlayer = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) { onDispose { exoPlayer.release() } }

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
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            PreviewCanvas(
                state = state,
                exoPlayer = exoPlayer,
                onAddMediaClick = { showMediaChoiceDialog = true },
                onSelectSticker = { vm.selectSticker(it) },
                onMoveSticker = { id, dx, dy -> vm.moveSticker(id, dx, dy) },
                onMoveText = { dx, dy -> vm.moveTextOverlay(dx, dy) },
                modifier = Modifier.weight(1f)
            )

            // Transport Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AmoledBlack)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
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
                    text = if (state.hasAnimatedGif) "GIF Loop • Fast" else "Stream-Copy Ready",
                    color = AccentCyan,
                    fontSize = 11.sp
                )
            }

            // 4-Track 10-Hour Safe Timeline
            MultiTrackTimeline(
                state = state,
                onSeek = { ms ->
                    vm.updatePlayhead(ms)
                    exoPlayer.seekTo(ms)
                }
            )

            // Scrollable Pro Studio Tool Dock
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AmoledBlack)
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DockButton(Icons.Default.PermMedia, "Media") { showMediaChoiceDialog = true }
                DockButton(Icons.Default.LibraryMusic, "Audio") { audioPicker.launch(arrayOf("audio/*")) }
                DockButton(Icons.Default.AutoAwesome, "GIF/Sticker") { showStickerSheet = true }
                DockButton(Icons.Default.Title, "Text") { showTextSheet = true }
                DockButton(Icons.Default.ColorLens, "Filter") { showFilterSheet = true }
                DockButton(Icons.Default.AspectRatio, "Canvas") { showCanvasSheet = true }
                DockButton(Icons.Default.ContentCut, "Trim") { showTrimSheet = true }
            }
        }
    }

    // Media Picker Dialog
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

    // GIF & PNG Sticker Manager Sheet
    if (showStickerSheet) {
        val selected = state.stickers.find { it.id == state.selectedStickerId } ?: state.stickers.lastOrNull()
        ModalBottomSheet(onDismissRequest = { showStickerSheet = false }, containerColor = EditorSurface) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("GIF & PNG Stickers", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = { stickerPicker.launch(arrayOf("image/gif", "image/png", "image/webp", "image/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add GIF/PNG", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                Text("Drag stickers directly on the preview. Animated GIFs loop seamlessly across 10-hour videos!", color = TextSecondary, fontSize = 11.sp)

                if (state.stickers.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.stickers.forEach { st ->
                            FilterChip(
                                selected = st.id == selected?.id,
                                onClick = { vm.selectSticker(st.id) },
                                label = {
                                    Text(
                                        (if (st.isAnimatedGif) "GIF: " else "IMG: ") + st.displayName,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }

                    if (selected != null) {
                        Text("Size: ${(selected.widthFraction * 100).toInt()}%", color = TextSecondary, fontSize = 12.sp)
                        Slider(
                            value = selected.widthFraction,
                            onValueChange = { vm.updateStickerStyle(selected.id, it, selected.opacity) },
                            valueRange = 0.10f..0.75f
                        )
                        Text("Opacity: ${(selected.opacity * 100).toInt()}%", color = TextSecondary, fontSize = 12.sp)
                        Slider(
                            value = selected.opacity,
                            onValueChange = { vm.updateStickerStyle(selected.id, selected.widthFraction, it) },
                            valueRange = 0.15f..1.0f
                        )
                        OutlinedButton(
                            onClick = { vm.removeSticker(selected.id) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Remove Selected Sticker", color = Color(0xFFFB7185)) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Color Filter Sheet
    if (showFilterSheet) {
        ModalBottomSheet(onDismissRequest = { showFilterSheet = false }, containerColor = EditorSurface) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Color Filters", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ColorFilterPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.exportSettings.colorFilter == preset,
                            onClick = { vm.updateExportSettings { it.copy(colorFilter = preset) } },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // Canvas Sheet
    if (showCanvasSheet) {
        ModalBottomSheet(onDismissRequest = { showCanvasSheet = false }, containerColor = EditorSurface) {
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

    // Text Sheet
    if (showTextSheet) {
        var textInput by remember { mutableStateOf(state.textOverlay?.text ?: "") }
        var fontSize by remember { mutableFloatStateOf((state.textOverlay?.fontSizeSp ?: 46).toFloat()) }
        var selectedColor by remember { mutableStateOf(state.textOverlay?.colorHex ?: "#FFFFFF") }
        var showPill by remember { mutableStateOf(state.textOverlay?.showBackgroundPill ?: true) }
        val palette = listOf("#FFFFFF", "#FACC15", "#22D3EE", "#FB7185", "#4ADE80")

        ModalBottomSheet(onDismissRequest = { showTextSheet = false }, containerColor = EditorSurface) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Title / Watermark Overlay", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    placeholder = { Text("Enter channel name or title...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    FilterChip(selected = showPill, onClick = { showPill = !showPill }, label = { Text("BG Box") })
                }
                Text("Size: ${fontSize.toInt()}px", color = TextSecondary, fontSize = 12.sp)
                Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 24f..84f)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { vm.updateTextOverlay(""); showTextSheet = false }, modifier = Modifier.weight(1f)) {
                        Text("Remove")
                    }
                    Button(
                        onClick = { vm.updateTextOverlay(textInput, fontSize.toInt(), selectedColor, showPill); showTextSheet = false },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                        modifier = Modifier.weight(1f)
                    ) { Text("Apply", fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Trim Sheet
    if (showTrimSheet) {
        val maxDur = (state.audioClip?.durationMs ?: state.visualClip?.durationMs ?: 10_000L).coerceAtLeast(1000L)
        val curStart = state.audioClip?.trimStartMs ?: state.visualClip?.trimStartMs ?: 0L
        val curEnd = state.audioClip?.trimEndMs ?: state.visualClip?.trimEndMs ?: maxDur
        var sliderRange by remember(maxDur, curStart, curEnd) { mutableStateOf(curStart.toFloat()..curEnd.toFloat()) }

        ModalBottomSheet(onDismissRequest = { showTrimSheet = false }, containerColor = EditorSurface) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Lossless Trim", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Start: ${formatTimecode(sliderRange.start.toLong())}", color = AccentCyan, fontSize = 13.sp)
                    Text("End: ${formatTimecode(sliderRange.endInclusive.toLong())}", color = AccentCyan, fontSize = 13.sp)
                }
                RangeSlider(value = sliderRange, onValueChange = { sliderRange = it }, valueRange = 0f..maxDur.toFloat())
                Text("Final Duration: ${formatTimecode((sliderRange.endInclusive - sliderRange.start).toLong())}", color = TextSecondary, fontSize = 12.sp)
                Button(
                    onClick = { vm.updateTrimRange(sliderRange.start.toLong(), sliderRange.endInclusive.toLong()); showTrimSheet = false },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Apply Trim", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Export Sheet
    if (showExportSheet) {
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }, containerColor = EditorSurface) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Fast Export Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${state.exportSettings.targetWidth}×${state.exportSettings.targetHeight} • " +
                        if (state.hasAnimatedGif) "GIF Base-Loop + Stream Copy" else "1-FPS Base-Loop + Stream Copy",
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
                    onClick = { showExportSheet = false; vm.startExport() },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Start Instant Export", fontWeight = FontWeight.Bold) }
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
                        LinearProgressIndicator(progress = { exp.progressPercent / 100f }, modifier = Modifier.fillMaxWidth(), color = AccentCyan)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${exp.progressPercent}%", color = TextPrimary, fontWeight = FontWeight.Bold)
                            if (exp.speedLabel.isNotBlank()) Text("Speed: ${exp.speedLabel}", color = AccentCyan, fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { vm.cancelExport() }) { Text("Cancel", color = Color.Red) } }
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
                title = { Text("Export Failed", color = Color(0xFFFB7185)) },
                text = { Text(exp.message, color = TextPrimary, fontSize = 12.sp) },
                confirmButton = { TextButton(onClick = { vm.dismissExportResult() }) { Text("OK") } }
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
