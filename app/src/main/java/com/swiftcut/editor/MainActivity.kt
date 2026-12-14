package com.swiftcut.editor

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.WaterDrop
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.swiftcut.editor.model.*
import com.swiftcut.editor.ui.components.*
import com.swiftcut.editor.ui.screens.AnimatedSplashOverlay
import com.swiftcut.editor.ui.screens.HomeScreen
import com.swiftcut.editor.ui.screens.templateSummary
import com.swiftcut.editor.ui.theme.*
import com.swiftcut.editor.viewmodel.EditorViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = AndroidColor.parseColor("#141833")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(night),
            navigationBarStyle = SystemBarStyle.dark(night)
        )
        setContent {
            SwiftCutTheme {
                SwiftCutAppRoot()
            }
        }
    }
}

private enum class EditorEntry { NONE, BATCH, CHAPTERS }

@Composable
fun SwiftCutAppRoot(vm: EditorViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    var showSplash by remember { mutableStateOf(true) }
    var inEditor by remember { mutableStateOf(false) }
    var entry by remember { mutableStateOf(EditorEntry.NONE) }

    Box(modifier = Modifier.fillMaxSize().background(Night)) {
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
                        entry = EditorEntry.NONE
                        inEditor = true
                    },
                    onResumeProject = {
                        entry = EditorEntry.NONE
                        inEditor = true
                    },
                    onOpenBatchMode = {
                        entry = EditorEntry.BATCH
                        inEditor = true
                    },
                    onOpenChapterJoiner = {
                        entry = EditorEntry.CHAPTERS
                        inEditor = true
                    },
                    onLoadTemplate = { tpl ->
                        vm.applyTemplate(tpl)
                        entry = EditorEntry.NONE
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
                    initialOpenBatch = entry == EditorEntry.BATCH,
                    initialOpenChapters = entry == EditorEntry.CHAPTERS,
                    onBackHome = { inEditor = false }
                )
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

        AnimatedVisibility(
            visible = showSplash,
            exit = fadeOut(tween(380))
        ) {
            AnimatedSplashOverlay(onFinished = { showSplash = false })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwiftCutEditorScreen(
    vm: EditorViewModel = viewModel(),
    initialOpenBatch: Boolean = false,
    initialOpenChapters: Boolean = false,
    onBackHome: () -> Unit = {}
) {
    BackHandler(onBack = onBackHome)
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var showBatchSheet by remember { mutableStateOf(initialOpenBatch) }
    var showChaptersSheet by remember { mutableStateOf(initialOpenChapters) }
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

    val projectName = remember(state.audioClip?.displayName, state.visualClip?.displayName) {
        val raw = state.audioClip?.displayName ?: state.visualClip?.displayName
        raw?.let { if (it.contains('.')) it.substringBeforeLast('.') else it } ?: "New project"
    }
    val projectKind = run {
        val visual = when (state.visualClip?.type) {
            VisualType.STATIC_IMAGE -> "Image"
            VisualType.LOOP_VIDEO -> "Loop video"
            VisualType.STANDARD_VIDEO -> "Video"
            null -> null
        }
        val parts = listOfNotNull(visual, if (state.audioClip != null) "audio" else null)
        val what = if (parts.isEmpty()) "Nothing added yet" else parts.joinToString(" + ")
        "$what, ${state.exportSettings.aspectRatio.label}"
    }

    Scaffold(
        containerColor = Night,
        topBar = {
            EditorTopBar(
                title = projectName,
                subtitle = projectKind,
                canUndo = state.canUndo,
                canRedo = state.canRedo,
                canExport = state.visualClip != null,
                onBack = onBackHome,
                onUndo = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); vm.undo() },
                onRedo = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); vm.redo() },
                onExport = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showExportSheet = true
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

            // Transport: start, back 10 s, play, still frame, audio.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { vm.updatePlayhead(0L); exoPlayer.seekTo(0L) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Go to start", tint = Paper, modifier = Modifier.size(24.dp))
                    }
                    IconButton(onClick = {
                        val t = (state.playheadMs - 10_000L).coerceAtLeast(0L)
                        vm.updatePlayhead(t); exoPlayer.seekTo(t)
                    }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Replay10, contentDescription = "Back 10 seconds", tint = Mist, modifier = Modifier.size(24.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(Marigold)
                        .bounceClick(0.92f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val nextPlay = !state.isPlaying
                            vm.setPlaying(nextPlay)
                            if (nextPlay) exoPlayer.play() else exoPlayer.pause()
                        }
                        .semantics { contentDescription = if (state.isPlaying) "Pause" else "Play" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Ink,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { vm.exportThumbnailSnapshot() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = "Save a still frame", tint = Paper, modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = { showAudioStudioSheet = true }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Audio", tint = Paper, modifier = Modifier.size(22.dp))
                    }
                }
            }

            if (!isFullscreen) {
                MultiTrackTimeline(
                    state = state,
                    onSeek = { ms -> vm.updatePlayhead(ms); exoPlayer.seekTo(ms) },
                    onQuickAddClick = { showMediaChoiceDialog = true }
                )

                // Tool dock. Items are 60 dp wide so the last one is cut off, which shows the row scrolls.
                Column(Modifier.fillMaxWidth().background(Night)) {
                    HorizontalDivider(color = Hairline, thickness = 1.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(88.dp)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        DockButton(Icons.Outlined.Title, "Text", state.textLayers.size) { showTextSheet = true }
                        DockButton(Icons.Outlined.Layers, "Overlay", state.stickers.size) { showStickerSheet = true }
                        DockButton(Icons.Outlined.MusicNote, "Audio") { audioPicker.launch(arrayOf("audio/*")) }
                        DockButton(Icons.Outlined.AspectRatio, "Canvas") { showCanvasSheet = true }
                        DockButton(Icons.Outlined.WaterDrop, "Filter") { showFilterSheet = true }
                        DockButton(Icons.Outlined.ContentCut, "Trim") { showTrimSheet = true }
                        DockButton(Icons.Default.MergeType, "Join", state.chapterQueue.size) { showChaptersSheet = true }
                        DockButton(Icons.Default.QueueMusic, "Batch", state.batchQueue.size) { showBatchSheet = true }
                        DockButton(Icons.Outlined.BookmarkBorder, "Templates") { showTemplatesSheet = true }
                    }
                }
            }
        }
    }

    // Chapter joiner: many audio files into one video, with YouTube chapter times.
    if (showChaptersSheet) {
        LongPlaySheet(onDismissRequest = { showChaptersSheet = false }) {
            SheetTitle("Chapter joiner") {
                PillButton(text = "Add chapters", icon = Icons.Default.Add, onClick = { chapterAudioPicker.launch(arrayOf("audio/*")) })
            }
            Text(
                "Chapters play in this order as one long video. Each start time is ready to paste into your YouTube description.",
                style = SwiftType.BodySmall,
                color = Mist
            )

            if (state.chapterQueue.isEmpty()) {
                EmptyListNote("No chapters yet. Tap Add chapters and pick all of them at once.")
            } else {
                val starts = remember(state.chapterQueue) {
                    state.chapterQueue.runningFold(0L) { acc, ch -> acc + ch.durationMs }
                }
                ListCard {
                    state.chapterQueue.forEachIndexed { idx, ch ->
                        if (idx > 0) HorizontalDivider(color = Hairline, thickness = 1.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            NumberBadge(idx + 1)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(ch.displayName, style = SwiftType.BodySmall.copy(fontWeight = FontWeight.SemiBold), color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(formatClock(starts[idx]), style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = Marigold)
                                    Text("${formatClock(ch.durationMs)} long", style = SwiftType.Label.copy(fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum"), color = Dim)
                                }
                            }
                            IconButton(onClick = { vm.moveChapter(idx, idx - 1) }, enabled = idx > 0, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move up", tint = if (idx > 0) Paper else Groove)
                            }
                            IconButton(onClick = { vm.moveChapter(idx, idx + 1) }, enabled = idx < state.chapterQueue.lastIndex, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move down", tint = if (idx < state.chapterQueue.lastIndex) Paper else Groove)
                            }
                            IconButton(onClick = { vm.removeChapterItem(ch.id) }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Remove ${ch.displayName}", tint = Dim, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                TotalsRow(
                    left = "${state.chapterQueue.size} ${if (state.chapterQueue.size == 1) "chapter" else "chapters"}",
                    right = "${formatClock(starts.last())} in total"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SecondaryButton(
                        text = "Copy timestamps",
                        onClick = {
                            val ts = vm.buildYouTubeTimestamps()
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("YouTube chapters", ts))
                            Toast.makeText(context, "Timestamps copied", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = "Join and export",
                        onClick = { showChaptersSheet = false; vm.startMergedChaptersExport() },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    // Batch queue: one video per audio file, made one after another.
    if (showBatchSheet) {
        LongPlaySheet(onDismissRequest = { showBatchSheet = false }) {
            SheetTitle("Batch queue") {
                PillButton(text = "Add audio", icon = Icons.Default.Add, onClick = { batchAudioPicker.launch(arrayOf("audio/*")) })
            }
            Text(
                "Each audio file becomes its own video, with the cover, overlays and text you set up here. They export one after another.",
                style = SwiftType.BodySmall,
                color = Mist
            )

            if (state.batchQueue.isEmpty()) {
                EmptyListNote("No audio files yet. Tap Add audio and pick several at once.")
            } else {
                ListCard {
                    state.batchQueue.forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider(color = Hairline, thickness = 1.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            NumberBadge(idx + 1)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(item.displayName, style = SwiftType.BodySmall.copy(fontWeight = FontWeight.SemiBold), color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatClock(item.durationMs), style = SwiftType.Label.copy(fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum"), color = Dim)
                            }
                            IconButton(onClick = { vm.removeBatchItem(item.id) }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Remove ${item.displayName}", tint = Dim, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                TotalsRow(
                    left = "${state.batchQueue.size} audio ${if (state.batchQueue.size == 1) "file" else "files"}",
                    right = "${formatClock(state.batchQueue.sumOf { it.durationMs })} in total"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SecondaryButton(text = "Clear all", onClick = { vm.clearBatchQueue() }, modifier = Modifier.weight(1f))
                    PrimaryButton(
                        text = "Export all ${state.batchQueue.size}",
                        onClick = { showBatchSheet = false; vm.startBatchExport() },
                        modifier = Modifier.weight(1.3f)
                    )
                }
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

    // Templates: save this setup, or load a saved one.
    if (showTemplatesSheet) {
        var templateName by remember { mutableStateOf("") }
        LongPlaySheet(onDismissRequest = { showTemplatesSheet = false }) {
            SheetTitle("Templates") {
                QuietButton(text = "Start over", onClick = { vm.resetProject(); showTemplatesSheet = false }, color = Ember)
            }
            Text(
                "A template keeps your cover, music, overlays, text, canvas and filter, so the next episode takes one tap.",
                style = SwiftType.BodySmall,
                color = Mist
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = templateName,
                    onValueChange = { templateName = it },
                    placeholder = { Text("Name, like Audiobook 16:9") },
                    singleLine = true,
                    textStyle = SwiftType.Body,
                    shape = FieldShape,
                    colors = longPlayFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                PrimaryButton(text = "Save", onClick = { vm.saveCurrentAsTemplate(templateName); templateName = "" })
            }
            if (state.savedTemplates.isEmpty()) {
                EmptyListNote("No saved templates yet.")
            } else {
                ListCard {
                    state.savedTemplates.forEachIndexed { idx, tpl ->
                        if (idx > 0) HorizontalDivider(color = Hairline, thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.applyTemplate(tpl); showTemplatesSheet = false }
                                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(tpl.name, style = SwiftType.BodySmall.copy(fontWeight = FontWeight.SemiBold), color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(templateSummary(tpl), style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Dim)
                            }
                            Text("Load", style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold), color = Marigold, modifier = Modifier.padding(horizontal = 8.dp))
                            IconButton(onClick = { vm.deleteTemplate(tpl.id) }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete ${tpl.name}", tint = Mist, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // Audio: voice volume, fades and background music.
    if (showAudioStudioSheet) {
        var mainVol by remember(state.audioClip?.volume) { mutableFloatStateOf(state.audioClip?.volume ?: 1.0f) }
        var fadeIn by remember(state.audioClip?.fadeInSec) { mutableFloatStateOf((state.audioClip?.fadeInSec ?: 0).toFloat()) }
        var fadeOut by remember(state.audioClip?.fadeOutSec) { mutableFloatStateOf((state.audioClip?.fadeOutSec ?: 0).toFloat()) }
        var bgmVol by remember(state.bgmClip?.volume) { mutableFloatStateOf(state.bgmClip?.volume ?: 0.15f) }

        LongPlaySheet(onDismissRequest = { showAudioStudioSheet = false }) {
            SheetTitle("Audio")
            Column {
                ValueLabel("Voice volume", "${(mainVol * 100).toInt()}%")
                Slider(value = mainVol, onValueChange = { mainVol = it }, valueRange = 0.5f..2.0f, colors = longPlaySliderColors())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) {
                    ValueLabel("Fade in", "${fadeIn.toInt()} s")
                    Slider(value = fadeIn, onValueChange = { fadeIn = it }, valueRange = 0f..10f, colors = longPlaySliderColors())
                }
                Column(Modifier.weight(1f)) {
                    ValueLabel("Fade out", "${fadeOut.toInt()} s")
                    Slider(value = fadeOut, onValueChange = { fadeOut = it }, valueRange = 0f..10f, colors = longPlaySliderColors())
                }
            }
            CardSurface(color = Night, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IconTile(Icons.Outlined.MusicNote)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("Background music", style = SwiftType.BodySmall.copy(fontWeight = FontWeight.SemiBold), color = Paper)
                        Text(state.bgmClip?.displayName ?: "None. It loops quietly under the voice.", style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (state.bgmClip != null) {
                        QuietButton(text = "Remove", onClick = { vm.removeBgm() }, color = Ember)
                    } else {
                        PillButton(text = "Add", icon = Icons.Default.Add, onClick = { bgmPicker.launch(arrayOf("audio/*")) })
                    }
                }
            }
            if (state.bgmClip != null) {
                Column {
                    ValueLabel("Music volume", "${(bgmVol * 100).toInt()}%")
                    Slider(value = bgmVol, onValueChange = { bgmVol = it }, valueRange = 0.05f..0.50f, colors = longPlaySliderColors())
                }
            }
            PrimaryButton(
                text = "Apply audio changes",
                onClick = { vm.updateAudioStudio(mainVol, fadeIn.toInt(), fadeOut.toInt(), bgmVol); showAudioStudioSheet = false },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Overlays: GIF and PNG layers on top of the video.
    if (showStickerSheet) {
        val selected = state.stickers.find { it.id == state.selectedStickerId } ?: state.stickers.lastOrNull()
        LongPlaySheet(onDismissRequest = { showStickerSheet = false }) {
            SheetTitle("Overlays") {
                PillButton(text = "Add GIF or PNG", icon = Icons.Default.Add, onClick = { stickerPicker.launch(arrayOf("image/gif", "image/png", "image/webp", "image/*")) })
            }
            if (state.stickers.isEmpty()) {
                EmptyListNote("Add a GIF, logo or PNG to place it over your video. Drag it on the preview to move it, pinch to resize.")
            } else {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.stickers.forEach { st ->
                        ChoiceChip(label = st.displayName, selected = st.id == selected?.id, onClick = { vm.selectSticker(st.id) })
                    }
                }
                if (selected != null) {
                    Column {
                        ValueLabel("Size", "${(selected.widthFraction * 100).toInt()}%")
                        Slider(value = selected.widthFraction, onValueChange = { vm.updateStickerStyle(selected.id, it, selected.opacity) }, valueRange = 0.10f..0.75f, colors = longPlaySliderColors())
                    }
                    Column {
                        ValueLabel("Opacity", "${(selected.opacity * 100).toInt()}%")
                        Slider(value = selected.opacity, onValueChange = { vm.updateStickerStyle(selected.id, selected.widthFraction, it) }, valueRange = 0.15f..1.0f, colors = longPlaySliderColors())
                    }
                    DangerOutlineButton(text = "Remove this overlay", onClick = { vm.removeSticker(selected.id) }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    // Filter and moving neon effects.
    if (showFilterSheet) {
        LongPlaySheet(onDismissRequest = { showFilterSheet = false }) {
            SheetTitle("Filter")
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ColorFilterPreset.entries.forEach { preset ->
                    ChoiceChip(
                        label = filterLabel(preset),
                        selected = state.exportSettings.colorFilter == preset,
                        onClick = { vm.updateExportSettings { it.copy(colorFilter = preset) } }
                    )
                }
            }
            ToggleRow(
                title = "Neon bar",
                description = "A light bar that glides along the bottom. Still fast for 10-hour videos.",
                checked = state.exportSettings.animatedNeonBar,
                onCheckedChange = { checked -> vm.updateExportSettings { it.copy(animatedNeonBar = checked) } }
            )
            ToggleRow(
                title = "Neon frame",
                description = "A glowing cyan border around the video and the still frame.",
                checked = state.exportSettings.neonFrameBorder,
                onCheckedChange = { checked -> vm.updateExportSettings { it.copy(neonFrameBorder = checked) } }
            )
        }
    }

    // Canvas: shape of the video and what fills the space around the picture.
    if (showCanvasSheet) {
        LongPlaySheet(onDismissRequest = { showCanvasSheet = false }) {
            SheetTitle("Canvas")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel("Shape")
                val ratios = AspectRatioPreset.entries
                SegmentedControl(
                    options = ratios.map { it.label },
                    selectedIndex = ratios.indexOf(state.exportSettings.aspectRatio),
                    onSelect = { i -> vm.updateExportSettings { it.copy(aspectRatio = ratios[i]) } }
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel("Around the picture")
                val styles = CanvasBackgroundStyle.entries
                SegmentedControl(
                    options = styles.map { backgroundLabel(it) },
                    selectedIndex = styles.indexOf(state.exportSettings.backgroundStyle),
                    onSelect = { i -> vm.updateExportSettings { it.copy(backgroundStyle = styles[i]) } }
                )
            }
        }
    }

    // Text layers, with colour, size and your own font.
    if (showTextSheet) {
        val activeLayer = state.textLayers.find { it.id == state.selectedTextId }
        var editingId by remember(activeLayer?.id) { mutableStateOf(activeLayer?.id) }
        var textInput by remember(activeLayer?.id) { mutableStateOf(activeLayer?.text ?: "") }
        var fontSize by remember(activeLayer?.id) { mutableFloatStateOf((activeLayer?.fontSizeSp ?: 46).toFloat()) }
        var selectedColor by remember(activeLayer?.id) { mutableStateOf(activeLayer?.colorHex ?: "#FFFFFF") }
        var showPill by remember(activeLayer?.id) { mutableStateOf(activeLayer?.showBackgroundPill ?: true) }
        val palette = listOf("#FFFFFF", "#FACC15", "#22D3EE", "#FB7185", "#4ADE80", "#F97316")

        LongPlaySheet(onDismissRequest = { showTextSheet = false }) {
            SheetTitle("Text") {
                PillButton(text = "New text", icon = Icons.Default.Add, onClick = { editingId = null; textInput = ""; vm.selectTextLayer(null) })
            }
            if (state.textLayers.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.textLayers.forEach { layer ->
                        ChoiceChip(
                            label = layer.text,
                            selected = layer.id == editingId,
                            onClick = {
                                editingId = layer.id; textInput = layer.text; fontSize = layer.fontSizeSp.toFloat()
                                selectedColor = layer.colorHex; showPill = layer.showBackgroundPill; vm.selectTextLayer(layer.id)
                            }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = textInput,
                onValueChange = { textInput = it },
                placeholder = { Text("Title, chapter name or watermark") },
                singleLine = true,
                textStyle = SwiftType.Body,
                shape = FieldShape,
                colors = longPlayFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                palette.forEach { hex ->
                    val c = Color(AndroidColor.parseColor(hex))
                    val isSelected = selectedColor == hex
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .border(if (isSelected) 3.dp else 1.dp, if (isSelected) Marigold else Groove, CircleShape)
                            .padding(if (isSelected) 5.dp else 0.dp)
                            .clip(CircleShape)
                            .background(c)
                            .selectable(selected = isSelected, role = Role.RadioButton, onClick = { selectedColor = hex })
                    )
                }
                Spacer(Modifier.weight(1f))
                ChoiceChip(label = "Box", selected = showPill, onClick = { showPill = !showPill })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    FieldLabel("Font")
                    Text(activeLayer?.customFontName ?: "Default", style = SwiftType.BodySmall.copy(fontWeight = FontWeight.SemiBold), color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                QuietButton(
                    text = "Use my font",
                    onClick = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*")) },
                    color = Marigold
                )
            }
            Column {
                ValueLabel("Size", "${fontSize.toInt()} px")
                Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 24f..88f, colors = longPlaySliderColors())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (editingId != null) {
                    DangerOutlineButton(text = "Delete", onClick = { vm.removeTextLayer(editingId!!); showTextSheet = false }, modifier = Modifier.weight(1f).height(56.dp))
                }
                PrimaryButton(
                    text = if (editingId != null) "Update text" else "Add text",
                    onClick = { vm.addOrUpdateTextLayer(editingId, textInput, fontSize.toInt(), selectedColor, showPill); showTextSheet = false },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    // Trim without re-encoding.
    if (showTrimSheet) {
        val maxDur = (state.audioClip?.durationMs ?: state.visualClip?.durationMs ?: 10_000L).coerceAtLeast(1000L)
        val curStart = state.audioClip?.trimStartMs ?: state.visualClip?.trimStartMs ?: 0L
        val curEnd = state.audioClip?.trimEndMs ?: state.visualClip?.trimEndMs ?: maxDur
        var sliderRange by remember(maxDur, curStart, curEnd) { mutableStateOf(curStart.toFloat()..curEnd.toFloat()) }

        LongPlaySheet(onDismissRequest = { showTrimSheet = false }) {
            SheetTitle("Trim")
            Text("Cuts without re-encoding, so applying it is instant.", style = SwiftType.BodySmall, color = Mist)
            FactsCard(
                facts = listOf(
                    "Start" to formatClock(sliderRange.start.toLong()),
                    "End" to formatClock(sliderRange.endInclusive.toLong()),
                    "Length" to formatClock((sliderRange.endInclusive - sliderRange.start).toLong())
                ),
                color = Night
            )
            RangeSlider(value = sliderRange, onValueChange = { sliderRange = it }, valueRange = 0f..maxDur.toFloat(), colors = longPlaySliderColors())
            PrimaryButton(
                text = "Apply trim",
                onClick = { vm.updateTrimRange(sliderRange.start.toLong(), sliderRange.endInclusive.toLong()); showTrimSheet = false },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Export settings.
    if (showExportSheet) {
        val settings = state.exportSettings
        LongPlaySheet(onDismissRequest = { showExportSheet = false }) {
            SheetTitle("Export")

            val audioPart = if (state.needsAudioProcessing) "your audio is mixed once with your volume and music settings" else "your audio is copied as it is"
            val (modeTitle, modeBody) = when (state.visualClip?.type) {
                VisualType.STANDARD_VIDEO -> "Lossless cut" to "The video is cut without re-encoding, so it is quick. Overlays, text and filters are left out of this kind of export."
                VisualType.LOOP_VIDEO -> "Fast mode" to "Your clip is looped without re-encoding, and $audioPart. A 10-hour video takes minutes, not hours."
                VisualType.STATIC_IMAGE -> "Fast mode" to (
                    if (state.hasAnimatedVisuals) "A short animated loop is drawn once and repeated, and $audioPart. A 10-hour video takes minutes, not hours."
                    else "The picture is drawn once and looped, and $audioPart. A 10-hour video takes minutes, not hours."
                    )
                null -> "Nothing to export yet" to "Add a cover image or a video first. Tap Add media under the preview."
            }
            CardSurface(color = Night, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    IconTile(Icons.Default.Bolt)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(modeTitle, style = SwiftType.Title, color = Paper)
                        Text(modeBody, style = SwiftType.BodySmall, color = Mist)
                    }
                }
            }

            FactsCard(
                facts = listOf(
                    "Length" to formatClock(state.totalDurationMs),
                    "Picture size" to "${settings.targetWidth}×${settings.targetHeight}"
                ),
                color = Night
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel("File name")
                OutlinedTextField(
                    value = settings.outputFileName,
                    onValueChange = { name -> vm.updateOutputFileName(name) },
                    singleLine = true,
                    textStyle = SwiftType.Body,
                    suffix = { Text(".${settings.container.ext}", style = SwiftType.Body) },
                    shape = FieldShape,
                    colors = longPlayFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel("Format")
                val containers = OutputContainer.entries
                SegmentedControl(
                    options = containers.map { it.ext.uppercase() },
                    selectedIndex = containers.indexOf(settings.container),
                    onSelect = { i -> vm.updateExportSettings { it.copy(container = containers[i]) } }
                )
                Text("MKV keeps MP3 and Opus audio without converting it.", style = SwiftType.Caption, color = Dim)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel("Resolution")
                val resolutions = ExportResolution.entries
                SegmentedControl(
                    options = resolutions.map { it.label },
                    selectedIndex = resolutions.indexOf(settings.resolution),
                    onSelect = { i -> vm.updateExportSettings { it.copy(resolution = resolutions[i]) } }
                )
            }
            PrimaryButton(
                text = "Export video",
                onClick = { showExportSheet = false; vm.startExport() },
                enabled = state.visualClip != null,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Keeps going if you leave the app. You get a notification when it is done.",
                style = SwiftType.Caption,
                color = Dim,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun EditorTopBar(
    title: String,
    subtitle: String,
    canUndo: Boolean,
    canRedo: Boolean,
    canExport: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExport: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Night)
            .statusBarsPadding()
            .height(60.dp)
            .padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Home", tint = Paper)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = SwiftType.BodyStrong, color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = SwiftType.Caption, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(44.dp)) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo", tint = if (canUndo) Paper else Groove, modifier = Modifier.size(22.dp))
        }
        IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(44.dp)) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo", tint = if (canRedo) Paper else Groove, modifier = Modifier.size(22.dp))
        }
        Box(
            modifier = Modifier
                .padding(start = 6.dp)
                .height(40.dp)
                .clip(CircleShape)
                .background(if (canExport) Marigold else Indigo)
                .bounceClick(0.94f, onExport)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("Export", style = SwiftType.Button.copy(fontSize = 15.sp), color = if (canExport) Ink else Dim)
        }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, count: Int = 0, onClick: () -> Unit) {
    val text = if (count > 0) "$label $count" else label
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        modifier = Modifier
            .width(60.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick, onClickLabel = label)
    ) {
        Icon(icon, contentDescription = null, tint = Paper, modifier = Modifier.size(24.dp))
        Text(
            text,
            style = SwiftType.Caption.copy(fontFeatureSettings = "tnum"),
            color = if (count > 0) Marigold else Mist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Rows of a list inside a sheet, on Night so they stand apart from the Dusk sheet. */
@Composable
private fun ListCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 340.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Night)
            .verticalScroll(rememberScrollState()),
        content = content
    )
}

@Composable
private fun TotalsRow(left: String, right: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(left, style = SwiftType.Label, color = Mist, modifier = Modifier.weight(1f))
        Text(right, style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = Paper)
    }
}

@Composable
private fun EmptyListNote(text: String) {
    Text(
        text,
        style = SwiftType.BodySmall,
        color = Dim,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Night)
            .padding(18.dp)
    )
}

private fun filterLabel(preset: ColorFilterPreset): String = when (preset) {
    ColorFilterPreset.NONE -> "Original"
    ColorFilterPreset.CINEMATIC -> "Cinematic"
    ColorFilterPreset.WARM_GOLD -> "Warm gold"
    ColorFilterPreset.COOL_NIGHT -> "Cool night"
    ColorFilterPreset.VIVID -> "Vivid"
    ColorFilterPreset.NOIR_BW -> "Black and white"
}

private fun backgroundLabel(style: CanvasBackgroundStyle): String = when (style) {
    CanvasBackgroundStyle.BLUR -> "Blurred"
    CanvasBackgroundStyle.BLACK -> "Black bars"
    CanvasBackgroundStyle.CROP_FILL -> "Fill"
}
