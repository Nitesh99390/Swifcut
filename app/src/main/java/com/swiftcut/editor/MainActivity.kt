package com.swiftcut.editor

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.Brush
import androidx.media3.common.Player
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.swiftcut.editor.ui.components.ExportStatusDialogs
import com.swiftcut.editor.ui.components.MediaSourcePickerDialog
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.swiftcut.editor.model.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.swiftcut.editor.ui.components.MultiTrackTimeline
import com.swiftcut.editor.ui.components.bounceClick
import com.swiftcut.editor.ui.screens.AnimatedSplashOverlay
import com.swiftcut.editor.ui.screens.HomeScreen
import com.swiftcut.editor.ui.components.PreviewCanvas
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.ui.theme.*
import com.swiftcut.editor.viewmodel.EditorViewModel
import kotlinx.coroutines.delay
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0A0A0D")),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0A0A0D"))
        )
        setContent {
            SwiftCutTheme {
                SwiftCutAppRoot()
            }
        }
    }
}

@Composable
fun SwiftCutAppRoot(vm: EditorViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    var showSplash by remember { mutableStateOf(true) }
    var inEditor by remember { mutableStateOf(false) }
    var openBatchOnEnter by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(AmoledBlack)) {
        AnimatedContent(
            targetState = inEditor,
            transitionSpec = {
                if (targetState) {
                    (slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 5 } + fadeOut(tween(200)))
                } else {
                    (slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 3 } + fadeIn(tween(240))) togetherWith
                        (slideOutHorizontally(tween(240)) { it / 3 } + fadeOut(tween(180)))
                }
            },
            label = "root_nav"
        ) { editorOpen ->
            if (!editorOpen) {
                HomeScreen(
                    state = state,
                    onNewProject = {
                        vm.resetProject()
                        openBatchOnEnter = false
                        inEditor = true
                    },
                    onResumeProject = {
                        openBatchOnEnter = false
                        inEditor = true
                    },
                    onOpenBatchMode = {
                        openBatchOnEnter = true
                        inEditor = true
                    },
                    onLoadTemplate = { tpl ->
                        vm.applyTemplate(tpl)
                        openBatchOnEnter = false
                        inEditor = true
                    },
                    onDeleteTemplate = { vm.deleteTemplate(it) },
                    onSetDefaultResolution = { res -> vm.setPersistentResolution(res) },
                    onSetDefaultContainer = { c -> vm.setPersistentContainer(c) },
                    onRefreshExports = { vm.refreshRecentExports() }
                )
            } else {
                SwiftCutEditorScreen(
                    vm = vm,
                    initialOpenBatch = openBatchOnEnter,
                    onBackHome = { inEditor = false }
                )
            }
        }

        AnimatedVisibility(
            visible = showSplash,
            exit = fadeOut(tween(380))
        ) {
            AnimatedSplashOverlay(onFinished = { showSplash = false })
        }
    }

    // Shown at the root, not only in the editor: an export keeps running after the app is closed,
    // and reopening SwiftCut lands on Home, where its progress or result should still appear.
    if (!showSplash) {
        ExportStatusDialogs(
            exportState = state.exportState,
            context = LocalContext.current,
            onCancel = { vm.cancelExport() },
            onDismiss = { vm.dismissExportResult() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwiftCutEditorScreen(vm: EditorViewModel = viewModel(), initialOpenBatch: Boolean = false, onBackHome: () -> Unit = {}) {
    BackHandler(onBack = onBackHome)
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var showBatchSheet by remember { mutableStateOf(initialOpenBatch) }
    var showChaptersSheet by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var showTemplatesSheet by remember { mutableStateOf(false) }
    var showAudioStudioSheet by remember { mutableStateOf(false) }
    var showStickerSheet by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showTextSheet by remember { mutableStateOf(false) }
    var showCanvasSheet by remember { mutableStateOf(false) }
    var showTrimSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showMediaChoiceDialog by remember { mutableStateOf(false) }
    var pendingVisualType by remember { mutableStateOf(VisualType.STATIC_IMAGE) }

    LaunchedEffect(state.statusToast) {
        state.statusToast?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            vm.clearStatusToast()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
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

    val chapterAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri -> runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            vm.addChapterFiles(uris)
        }
    }

    val batchAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            vm.addBatchAudioFiles(uris)
        }
    }

    val bgmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.selectBgmAudio(uri)
        }
    }

    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.addSticker(uri)
        }
    }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomFontForSelectedText(uri)
    }

    val exoPlayer = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                vm.setPlaying(isPlaying)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    vm.setPlaying(false)
                    vm.updatePlayhead(0L)
                    exoPlayer.seekTo(0L)
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(state.visualClip?.uri, state.audioClip?.uri) {
        val previewUri = when (state.visualClip?.type) {
            VisualType.STANDARD_VIDEO, VisualType.LOOP_VIDEO -> state.visualClip?.uri
            else -> state.audioClip?.uri
        }
        if (previewUri != null) {
            exoPlayer.repeatMode = if (state.visualClip?.type == VisualType.LOOP_VIDEO) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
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
                navigationIcon = {
                    IconButton(onClick = onBackHome) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Home", tint = TextPrimary, modifier = Modifier.size(24.dp))
                    }
                },
                title = {},
                actions = {
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); vm.undo() }, enabled = state.canUndo) {
                        Icon(Icons.Default.Undo, contentDescription = "Undo", tint = if (state.canUndo) TextPrimary else TextSecondary.copy(alpha = 0.35f), modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); vm.redo() }, enabled = state.canRedo) {
                        Icon(Icons.Default.Redo, contentDescription = "Redo", tint = if (state.canRedo) TextPrimary else TextSecondary.copy(alpha = 0.35f), modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    val canExportNow = state.visualClip != null
                    Row(
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (canExportNow) AccentCyan else AccentPinkMuted)
                            .bounceClick(0.93f) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showExportSheet = true
                            }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Export",
                            color = if (canExportNow) Color.White else Color.White.copy(alpha = 0.55f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = if (canExportNow) Color.White else Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(18.dp)
                        )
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
                onTransformSticker = { id, z, r -> vm.transformSticker(id, z, r) },
                onSelectText = { vm.selectTextLayer(it) },
                onMoveText = { id, dx, dy -> vm.moveTextLayer(id, dx, dy) },
                onCenterSelected = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    vm.centerSelectedLayer()
                },
                onEditSelected = {
                    if (state.selectedStickerId != null) showStickerSheet = true
                    else if (state.selectedTextId != null) showTextSheet = true
                },
                onDeleteSelected = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.deleteSelectedLayer()
                },
                isFullscreen = isFullscreen,
                onToggleFullscreen = { isFullscreen = !isFullscreen },
                modifier = Modifier.weight(1f)
            )

            // LibreCuts-Style Clean Transport Control Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(EditorSurface)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left: Jump to start + -10s
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { vm.updatePlayhead(0L); exoPlayer.seekTo(0L) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Start", tint = TextPrimary, modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = {
                        val t = (state.playheadMs - 10_000L).coerceAtLeast(0L)
                        vm.updatePlayhead(t); exoPlayer.seekTo(t)
                    }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = TextSecondary, modifier = Modifier.size(20.dp))
                    }
                }

                // Center: Big Vibrant Circular Rose-Pink Play/Pause Button!
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(AccentCyan)
                        .bounceClick(0.90f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val nextPlay = !state.isPlaying
                            vm.setPlaying(nextPlay)
                            if (nextPlay) exoPlayer.play() else exoPlayer.pause()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                // Right: Snapshot Camera + Audio Studio + Aspect Ratio quick icons
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { vm.exportThumbnailSnapshot() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = "Snapshot", tint = TextPrimary, modifier = Modifier.size(21.dp))
                    }
                    IconButton(onClick = { showAudioStudioSheet = true }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.VolumeUp, contentDescription = "Audio Studio", tint = TextPrimary, modifier = Modifier.size(21.dp))
                    }
                }
            }

            if (!isFullscreen) {
                MultiTrackTimeline(
                    state = state,
                    onSeek = { ms -> vm.updatePlayhead(ms); exoPlayer.seekTo(ms) },
                    onQuickAddClick = { showMediaChoiceDialog = true }
                )

                // LibreCuts-Style Rounded Bottom Tool Dock Container
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .background(Color(0xFF0E0E14))
                        .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .padding(vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DockButton(Icons.Default.Title, if (state.textLayers.isNotEmpty()) "Text (${state.textLayers.size})" else "Text") { showTextSheet = true }
                        DockButton(Icons.Default.Layers, if (state.stickers.isNotEmpty()) "Overlay (${state.stickers.size})" else "Overlay") { showStickerSheet = true }
                        DockButton(Icons.Default.MusicNote, "Audio") { audioPicker.launch(arrayOf("audio/*")) }
                        DockButton(Icons.Default.AspectRatio, "Canvas") { showCanvasSheet = true }
                        DockButton(Icons.Default.ColorLens, "Filter") { showFilterSheet = true }
                        DockButton(Icons.Default.ContentCut, "Trim") { showTrimSheet = true }
                        DockButton(Icons.Default.PlaylistAdd, if (state.chapterQueue.isNotEmpty()) "Join (${state.chapterQueue.size})" else "Join") { showChaptersSheet = true }
                        DockButton(Icons.Default.QueueMusic, if (state.batchQueue.isNotEmpty()) "Batch (${state.batchQueue.size})" else "Batch") { showBatchSheet = true }
                        DockButton(Icons.Default.Bookmarks, "Templates") { showTemplatesSheet = true }
                    }
                }
            }
        }
    }


    // Multi-Chapter Audio Joiner + Auto YouTube Timestamps Sheet
    if (showChaptersSheet) {
        ModalBottomSheet(onDismissRequest = { showChaptersSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Chapter Joiner (${state.chapterQueue.size})", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = { chapterAudioPicker.launch(arrayOf("audio/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pick Chapters", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                Text("Join 10-20 audio chapters into ONE 10-hour video + auto-generate YouTube timestamps!", color = TextSecondary, fontSize = 11.sp)

                if (state.chapterQueue.isNotEmpty()) {
                    val totalMs = state.chapterQueue.sumOf { it.durationMs }
                    Text("Total Combined Length: ${formatTimecode(totalMs)}", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.chapterQueue.forEachIndexed { idx, ch ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(EditorCard).padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text("${idx + 1}. ${ch.displayName} (${formatTimecode(ch.durationMs)})", color = TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(onClick = { vm.moveChapter(idx, idx - 1) }, enabled = idx > 0, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move Up", tint = if (idx > 0) AccentCyan else TextSecondary.copy(alpha = 0.3f), modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { vm.moveChapter(idx, idx + 1) }, enabled = idx < state.chapterQueue.lastIndex, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move Down", tint = if (idx < state.chapterQueue.lastIndex) AccentCyan else TextSecondary.copy(alpha = 0.3f), modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { vm.removeChapterItem(ch.id) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove", tint = Color(0xFFFB7185), modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                val ts = vm.buildYouTubeTimestamps()
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("YouTube Chapters", ts))
                                Toast.makeText(context, "YouTube timestamps copied!", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Copy Timestamps", fontSize = 11.sp) }
                        Button(
                            onClick = { showChaptersSheet = false; vm.startMergedChaptersExport() },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White),
                            modifier = Modifier.weight(1.2f)
                        ) { Text("Merge & Export", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Batch Queue Sheet (Multi-Episode Auto Factory!)
    if (showBatchSheet) {
        ModalBottomSheet(onDismissRequest = { showBatchSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Batch Queue (${state.batchQueue.size})", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = { batchAudioPicker.launch(arrayOf("audio/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pick Audios", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                Text("Select 5–20 audiobook episodes at once. SwiftCut renders all of them back-to-back using your current Cover, GIFs, Text & Blur BG!", color = TextSecondary, fontSize = 11.sp)

                if (state.batchQueue.isEmpty()) {
                    Text("Queue is empty. Tap 'Pick Audios' to add multiple files.", color = TextSecondary, fontSize = 12.sp)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.batchQueue.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(EditorCard).padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${idx + 1}. ${item.displayName} (${formatTimecode(item.durationMs)})", color = TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(onClick = { vm.removeBatchItem(item.id) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove", tint = Color(0xFFFB7185), modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { vm.clearBatchQueue() }, modifier = Modifier.weight(1f)) { Text("Clear All") }
                        Button(
                            onClick = { showBatchSheet = false; vm.startBatchExport() },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White),
                            modifier = Modifier.weight(1.4f)
                        ) { Text("Export All (${state.batchQueue.size})", fontWeight = FontWeight.Bold) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showMediaChoiceDialog) {
        MediaSourcePickerDialog(
            onDismiss = { showMediaChoiceDialog = false },
            onPickType = { type ->
                pendingVisualType = type
                showMediaChoiceDialog = false
                visualPicker.launch(arrayOf(if (type == VisualType.STATIC_IMAGE) "image/*" else "video/*"))
            }
        )
    }

    // Templates & Saved Drafts Sheet
    if (showTemplatesSheet) {
        var templateName by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = { showTemplatesSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Templates & Saved Setups", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { vm.resetProject(); showTemplatesSheet = false }) { Text("Reset All", color = Color(0xFFFB7185)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = templateName, onValueChange = { templateName = it }, placeholder = { Text("Template name (e.g. Audiobook 16:9)") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { vm.saveCurrentAsTemplate(templateName); templateName = "" }, colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White)) {
                        Text("Save", fontWeight = FontWeight.Bold)
                    }
                }
                if (state.savedTemplates.isEmpty()) {
                    Text("No saved templates yet.", color = TextSecondary, fontSize = 12.sp)
                } else {
                    state.savedTemplates.forEach { tpl ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(EditorCard).padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).clickable { vm.applyTemplate(tpl); showTemplatesSheet = false }) {
                                Text(tpl.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("${tpl.stickers.size} stickers • ${tpl.textLayers.size} texts • ${tpl.aspectRatioName}", color = TextSecondary, fontSize = 11.sp)
                            }
                            TextButton(onClick = { vm.applyTemplate(tpl); showTemplatesSheet = false }) { Text("Load", color = AccentCyan) }
                            IconButton(onClick = { vm.deleteTemplate(tpl.id) }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFFB7185), modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Audio Studio Sheet
    if (showAudioStudioSheet) {
        var mainVol by remember(state.audioClip?.volume) { mutableFloatStateOf(state.audioClip?.volume ?: 1.0f) }
        var fadeIn by remember(state.audioClip?.fadeInSec) { mutableFloatStateOf((state.audioClip?.fadeInSec ?: 0).toFloat()) }
        var fadeOut by remember(state.audioClip?.fadeOutSec) { mutableFloatStateOf((state.audioClip?.fadeOutSec ?: 0).toFloat()) }
        var bgmVol by remember(state.bgmClip?.volume) { mutableFloatStateOf(state.bgmClip?.volume ?: 0.15f) }

        ModalBottomSheet(onDismissRequest = { showAudioStudioSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Audio Studio (BGM, Boost & Fades)", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Main Voice Volume: ${(mainVol * 100).toInt()}%", color = TextSecondary, fontSize = 12.sp)
                Slider(value = mainVol, onValueChange = { mainVol = it }, valueRange = 0.5f..2.0f)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Fade In: ${fadeIn.toInt()}s", color = TextSecondary, fontSize = 12.sp)
                        Slider(value = fadeIn, onValueChange = { fadeIn = it }, valueRange = 0f..10f)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Fade Out: ${fadeOut.toInt()}s", color = TextSecondary, fontSize = 12.sp)
                        Slider(value = fadeOut, onValueChange = { fadeOut = it }, valueRange = 0f..10f)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(state.bgmClip?.let { "BGM: ${it.displayName}" } ?: "Background Music: None", color = TrackAudioAmber, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (state.bgmClip != null) TextButton(onClick = { vm.removeBgm() }) { Text("Remove", color = Color(0xFFFB7185)) }
                    Button(onClick = { bgmPicker.launch(arrayOf("audio/*")) }, colors = ButtonDefaults.buttonColors(containerColor = EditorCard, contentColor = AccentCyan)) { Text("Pick BGM", fontSize = 12.sp) }
                }
                if (state.bgmClip != null) {
                    Text("BGM Loop Volume: ${(bgmVol * 100).toInt()}%", color = TextSecondary, fontSize = 12.sp)
                    Slider(value = bgmVol, onValueChange = { bgmVol = it }, valueRange = 0.05f..0.50f)
                }
                Button(onClick = { vm.updateAudioStudio(mainVol, fadeIn.toInt(), fadeOut.toInt(), bgmVol); showAudioStudioSheet = false }, colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                    Text("Apply Audio Studio", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // GIF & PNG Sticker Sheet
    if (showStickerSheet) {
        val selected = state.stickers.find { it.id == state.selectedStickerId } ?: state.stickers.lastOrNull()
        ModalBottomSheet(onDismissRequest = { showStickerSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("GIF & PNG Stickers", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Button(onClick = { stickerPicker.launch(arrayOf("image/gif", "image/png", "image/webp", "image/*")) }, colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White)) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add GIF/PNG", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                if (state.stickers.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.stickers.forEach { st ->
                            FilterChip(selected = st.id == selected?.id, onClick = { vm.selectSticker(st.id) }, label = { Text((if (st.isAnimatedGif) "GIF: " else "IMG: ") + st.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                    if (selected != null) {
                        Text("Size: ${(selected.widthFraction * 100).toInt()}%", color = TextSecondary, fontSize = 12.sp)
                        Slider(value = selected.widthFraction, onValueChange = { vm.updateStickerStyle(selected.id, it, selected.opacity) }, valueRange = 0.10f..0.75f)
                        Text("Opacity: ${(selected.opacity * 100).toInt()}%", color = TextSecondary, fontSize = 12.sp)
                        Slider(value = selected.opacity, onValueChange = { vm.updateStickerStyle(selected.id, selected.widthFraction, it) }, valueRange = 0.15f..1.0f)
                        OutlinedButton(onClick = { vm.removeSticker(selected.id) }, modifier = Modifier.fillMaxWidth()) { Text("Remove Selected Sticker", color = Color(0xFFFB7185)) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Filter + Neon Bar Sheet
    if (showFilterSheet) {
        ModalBottomSheet(onDismissRequest = { showFilterSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Filters & Motion FX", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ColorFilterPreset.entries.forEach { preset ->
                        FilterChip(selected = state.exportSettings.colorFilter == preset, onClick = { vm.updateExportSettings { it.copy(colorFilter = preset) } }, label = { Text(preset.label) })
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Animated Neon Pulse Bar", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Built-in smooth looping motion bar (10-hr fast!)", color = TextSecondary, fontSize = 11.sp)
                    }
                    Switch(checked = state.exportSettings.animatedNeonBar, onCheckedChange = { checked -> vm.updateExportSettings { it.copy(animatedNeonBar = checked) } })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Glowing Neon Frame Border", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Crisp cyan studio border on video & thumbnail", color = TextSecondary, fontSize = 11.sp)
                    }
                    Switch(checked = state.exportSettings.neonFrameBorder, onCheckedChange = { checked -> vm.updateExportSettings { it.copy(neonFrameBorder = checked) } })
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Canvas Sheet
    if (showCanvasSheet) {
        ModalBottomSheet(onDismissRequest = { showCanvasSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Canvas & Background", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectRatioPreset.entries.forEach { preset ->
                        FilterChip(selected = state.exportSettings.aspectRatio == preset, onClick = { vm.updateExportSettings { it.copy(aspectRatio = preset) } }, label = { Text(preset.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CanvasBackgroundStyle.entries.forEach { style ->
                        FilterChip(selected = state.exportSettings.backgroundStyle == style, onClick = { vm.updateExportSettings { it.copy(backgroundStyle = style) } }, label = { Text(style.label) })
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Multi-Text + Custom Font Sheet
    if (showTextSheet) {
        val activeLayer = state.textLayers.find { it.id == state.selectedTextId }
        var editingId by remember(activeLayer?.id) { mutableStateOf(activeLayer?.id) }
        var textInput by remember(activeLayer?.id) { mutableStateOf(activeLayer?.text ?: "") }
        var fontSize by remember(activeLayer?.id) { mutableFloatStateOf((activeLayer?.fontSizeSp ?: 46).toFloat()) }
        var selectedColor by remember(activeLayer?.id) { mutableStateOf(activeLayer?.colorHex ?: "#FFFFFF") }
        var showPill by remember(activeLayer?.id) { mutableStateOf(activeLayer?.showBackgroundPill ?: true) }
        val palette = listOf("#FFFFFF", "#FACC15", "#22D3EE", "#FB7185", "#4ADE80", "#F97316")

        ModalBottomSheet(onDismissRequest = { showTextSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Multi-Text & Custom Fonts", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { editingId = null; textInput = ""; vm.selectTextLayer(null) }) { Text("+ New Layer", color = AccentCyan) }
                }
                if (state.textLayers.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.textLayers.forEach { layer ->
                            FilterChip(
                                selected = layer.id == editingId,
                                onClick = {
                                    editingId = layer.id; textInput = layer.text; fontSize = layer.fontSizeSp.toFloat()
                                    selectedColor = layer.colorHex; showPill = layer.showBackgroundPill; vm.selectTextLayer(layer.id)
                                },
                                label = { Text(layer.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
                OutlinedTextField(value = textInput, onValueChange = { textInput = it }, placeholder = { Text("Enter title, Hindi text, or watermark...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    palette.forEach { hex ->
                        val c = Color(AndroidColor.parseColor(hex))
                        Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(c).border(if (selectedColor == hex) 3.dp else 1.dp, if (selectedColor == hex) AccentCyan else Color.Gray, CircleShape).clickable { selectedColor = hex })
                    }
                    Spacer(Modifier.weight(1f))
                    FilterChip(selected = showPill, onClick = { showPill = !showPill }, label = { Text("BG Box") })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(activeLayer?.customFontName?.let { "Font: $it" } ?: "Font: System Default", color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*")) }) { Text("Import .TTF/.OTF", color = AccentCyan) }
                }
                Text("Size: ${fontSize.toInt()}px", color = TextSecondary, fontSize = 12.sp)
                Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 24f..88f)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    if (editingId != null) {
                        OutlinedButton(onClick = { vm.removeTextLayer(editingId!!); showTextSheet = false }, modifier = Modifier.weight(1f)) { Text("Delete", color = Color(0xFFFB7185)) }
                    }
                    Button(onClick = { vm.addOrUpdateTextLayer(editingId, textInput, fontSize.toInt(), selectedColor, showPill); showTextSheet = false }, colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White), modifier = Modifier.weight(1f)) {
                        Text(if (editingId != null) "Update Text" else "Add Text", fontWeight = FontWeight.Bold)
                    }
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
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Lossless Trim", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Start: ${formatTimecode(sliderRange.start.toLong())}", color = AccentCyan, fontSize = 13.sp)
                    Text("End: ${formatTimecode(sliderRange.endInclusive.toLong())}", color = AccentCyan, fontSize = 13.sp)
                }
                RangeSlider(value = sliderRange, onValueChange = { sliderRange = it }, valueRange = 0f..maxDur.toFloat())
                Text("Final Duration: ${formatTimecode((sliderRange.endInclusive - sliderRange.start).toLong())}", color = TextSecondary, fontSize = 12.sp)
                Button(onClick = { vm.updateTrimRange(sliderRange.start.toLong(), sliderRange.endInclusive.toLong()); showTrimSheet = false }, colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                    Text("Apply Trim", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Export Sheet
    if (showExportSheet) {
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }, containerColor = EditorSurface) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Fast Export Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    when (state.visualClip?.type) {
                        VisualType.STANDARD_VIDEO -> "Lossless Stream-Copy Cut (No Re-encode; Overlays/Filters skipped)"
                        VisualType.LOOP_VIDEO -> "${state.exportSettings.targetWidth}×${state.exportSettings.targetHeight} • Loop Video + Stream Copy"
                        else -> "${state.exportSettings.targetWidth}×${state.exportSettings.targetHeight} • " +
                            if (state.hasAnimatedVisuals) "Animated Base-Loop + Stream Copy" else "1-FPS Base-Loop + Stream Copy"
                    },
                    color = AccentCyan,
                    fontSize = 12.sp
                )
                OutlinedTextField(value = state.exportSettings.outputFileName, onValueChange = { name -> vm.updateOutputFileName(name) }, label = { Text("Output File Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutputContainer.entries.forEach { container ->
                        FilterChip(selected = state.exportSettings.container == container, onClick = { vm.updateExportSettings { it.copy(container = container) } }, label = { Text(container.ext.uppercase()) })
                    }
                    ExportResolution.entries.forEach { res ->
                        FilterChip(selected = state.exportSettings.resolution == res, onClick = { vm.updateExportSettings { it.copy(resolution = res) } }, label = { Text(res.label) })
                    }
                }
                Button(onClick = { showExportSheet = false; vm.startExport() }, colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White), modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("Start Instant Export", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.bounceClick(0.90f, onClick)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1A1A23)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = TextPrimary.copy(alpha = 0.90f), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
