package com.swiftcut.editor

import android.Manifest
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.swiftcut.editor.model.*
import com.swiftcut.editor.ui.components.MultiTrackTimeline
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.ui.theme.*
import com.swiftcut.editor.viewmodel.EditorViewModel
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

    var showTextDialog by remember { mutableStateOf(false) }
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

    // Media3 ExoPlayer for lightweight preview
    val exoPlayer = remember {
        ExoPlayer.Builder(context).build()
    }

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
                            "FAST ENGINE",
                            color = AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(AccentCyan.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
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
            // 1. Video Preview Canvas (Top 45%)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black),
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
                } else {
                    val previewBitmap = remember(state.visualClip?.uri) {
                        state.visualClip?.uri?.let { uri ->
                            runCatching {
                                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                                context.contentResolver.openInputStream(uri)?.use {
                                    BitmapFactory.decodeStream(it, null, opts)?.asImageBitmap()
                                }
                            }.getOrNull()
                        }
                    }
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = "Preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.MovieCreation,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Add Image, Loop Video, or Clip",
                                color = TextPrimary,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                // Live Text Overlay Preview
                state.textOverlay?.let { overlay ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(overlay.text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // 2. Transport Controls Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AmoledBlack)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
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
                        modifier = Modifier.size(34.dp)
                    )
                }
                Text(
                    text = if (state.visualClip?.type == VisualType.STATIC_IMAGE || state.visualClip?.type == VisualType.LOOP_VIDEO)
                        "Stream-Copy Ready" else "Lossless Ready",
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

            // 4. Bottom Pro Tool Dock
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AmoledBlack)
                    .padding(vertical = 10.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                DockButton(Icons.Default.PermMedia, "Media") { showMediaChoiceDialog = true }
                DockButton(Icons.Default.LibraryMusic, "Audio") { audioPicker.launch(arrayOf("audio/*")) }
                DockButton(Icons.Default.Title, "Text") { showTextDialog = true }
                DockButton(Icons.Default.ContentCut, "Trim") { vm.selectTool(EditorTool.TRIM) }
                DockButton(Icons.Default.RocketLaunch, "Export") { showExportSheet = true }
            }
        }
    }

    // Media Type Picker Dialog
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
                    ) { Text("Looping Motion Video (10-Hr Instant)") }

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

    // Text Overlay Dialog
    if (showTextDialog) {
        var textInput by remember { mutableStateOf(state.textOverlay?.text ?: "") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            containerColor = EditorCard,
            title = { Text("Title / Watermark Overlay", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    placeholder = { Text("Enter text...") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setTextOverlay(textInput)
                    showTextDialog = false
                }) { Text("Apply", color = AccentCyan) }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Export Bottom Sheet
    if (showExportSheet) {
        ModalBottomSheet(
            onDismissRequest = { showExportSheet = false },
            containerColor = EditorSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Fast Export Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Engine: Zero-Reencode Stream Copy (10 hrs in ~5–15 sec)",
                    color = AccentCyan,
                    fontSize = 12.sp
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
                        "Saved in ${String.format(Locale.US, "%.1f", exp.elapsedSeconds)} seconds:\n${exp.outputPath}",
                        color = TextPrimary,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = { vm.dismissExportResult() }) { Text("Done", color = AccentCyan) }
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
