package com.swiftcut.editor

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import com.swiftcut.editor.model.*
import com.swiftcut.editor.ui.components.*
import com.swiftcut.editor.ui.screens.AnimatedSplashOverlay
import com.swiftcut.editor.ui.screens.HomeScreen
import com.swiftcut.editor.ui.screens.templateSummary
import com.swiftcut.editor.ui.theme.*
import com.swiftcut.editor.service.ExportController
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

    override fun onResume() {
        super.onResume()
        // If a phone kept an export's progress notification after the export ended, clear it.
        ExportController.clearStaleNotification(this)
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

    fun keepAccess(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    val visualPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            keepAccess(uri)
            vm.selectVisualMedia(uri, pendingVisualType)
        }
    }

    // Pictures go in at the playhead; audio files go after the last audio part.
    val picturesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { keepAccess(it) }
            vm.addPictures(uris)
        }
    }

    val audioPartsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { keepAccess(it) }
            vm.addAudioParts(uris)
        }
    }

    var replaceTargetId by remember { mutableStateOf<String?>(null) }
    val replacePicturePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = replaceTargetId
        if (uri != null && id != null) {
            keepAccess(uri)
            vm.replacePicture(id, uri)
        }
    }
    val replaceAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = replaceTargetId
        if (uri != null && id != null) {
            keepAccess(uri)
            vm.replaceAudioPart(id, uri)
        }
    }
    val addPictures = { picturesPicker.launch(arrayOf("image/*")) }
    val addAudio = { audioPartsPicker.launch(arrayOf("audio/*")) }

    val chapterAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { keepAccess(it) }
            vm.addChapterFiles(uris)
        }
    }

    val batchAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { keepAccess(it) }
            vm.addBatchAudioFiles(uris)
        }
    }

    val bgmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            keepAccess(uri)
            vm.selectBgmAudio(uri)
        }
    }

    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            keepAccess(uri)
            vm.addSticker(uri)
        }
    }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCustomFontForSelectedText(uri)
    }

    val exoPlayer = remember { buildPreviewPlayer(context) }
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                vm.setPlaying(playWhenReady)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    exoPlayer.pause()
                    vm.updatePlayhead(0L)
                    exoPlayer.seekTo(0, 0L)
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Leaving the app pauses the preview, so audio doesn't keep playing in the background.
    val activity = context as? ComponentActivity
    DisposableEffect(activity, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && (exoPlayer.playWhenReady || vm.uiState.value.isPlaying)) {
                exoPlayer.pause()
                vm.setPlaying(false)
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    // A video project previews the video. Otherwise the player holds every audio part in order,
    // each clipped to the part's range, so the timeline's time maps onto (part, position in part).
    val playsVideo = state.visualClip?.type == VisualType.LOOP_VIDEO || state.visualClip?.type == VisualType.STANDARD_VIDEO
    val audioKey = state.audioParts.map { Triple(it.uri, it.trimStartMs, it.trimEndMs) }
    LaunchedEffect(state.visualClip?.uri, playsVideo, audioKey) {
        val visual = state.visualClip
        val parts = state.audioParts
        if (playsVideo && visual != null) {
            exoPlayer.repeatMode = if (visual.type == VisualType.LOOP_VIDEO) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            exoPlayer.setMediaItem(MediaItem.fromUri(visual.uri))
            exoPlayer.prepare()
        } else if (parts.isNotEmpty()) {
            val items = parts.map { part ->
                val clip = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(part.trimStartMs)
                    .apply { if (part.trimEndMs < part.durationMs) setEndPositionMs(part.trimEndMs) }
                    .build()
                MediaItem.Builder().setUri(part.uri).setClippingConfiguration(clip).build()
            }
            val (index, offset) = playerPositionFor(state, state.playheadMs)
            exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            exoPlayer.setMediaItems(items, index, offset)
            exoPlayer.prepare()
        } else {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        }
    }

    fun seekPreview(ms: Long) {
        vm.updatePlayhead(ms)
        if (playsVideo) {
            exoPlayer.seekTo(ms)
        } else if (state.audioParts.isNotEmpty()) {
            val (index, offset) = playerPositionFor(state, ms)
            exoPlayer.seekTo(index, offset)
        }
    }

    // Move the playhead while playing. Pictures with no audio play on a clock of their own.
    LaunchedEffect(state.isPlaying) {
        var lastTick = SystemClock.uptimeMillis()
        while (state.isPlaying) {
            val st = state
            val now = SystemClock.uptimeMillis()
            if (st.visualClip?.type == VisualType.STATIC_IMAGE && st.audioParts.isEmpty()) {
                val next = st.playheadMs + (now - lastTick)
                if (next >= st.totalDurationMs) {
                    exoPlayer.pause()
                    vm.setPlaying(false)
                    vm.updatePlayhead(0L)
                } else {
                    vm.updatePlayhead(next)
                }
            } else if (st.visualClip?.type == VisualType.LOOP_VIDEO || st.visualClip?.type == VisualType.STANDARD_VIDEO) {
                vm.updatePlayhead(exoPlayer.currentPosition)
            } else {
                val start = st.audioSpans.getOrNull(exoPlayer.currentMediaItemIndex)?.startMs ?: 0L
                vm.updatePlayhead(start + exoPlayer.currentPosition)
            }
            lastTick = now
            delay(40L)
        }
    }

    // What is selected on the timeline. It is dropped when the clip is gone (deleted, undone).
    var selection by remember { mutableStateOf<ClipSelection?>(null) }
    val activeSelection = when (val sel = selection) {
        is ClipSelection.Picture -> sel.takeIf { state.pictures.any { it.id == sel.id } }
        is ClipSelection.Video -> sel.takeIf { state.pictures.isEmpty() && state.visualClip?.id == sel.id }
        is ClipSelection.Audio -> sel.takeIf { state.audioParts.any { it.id == sel.id } }
        null -> null
    }
    fun selectClip(sel: ClipSelection?) {
        selection = sel
        if (sel != null) {
            vm.selectSticker(null)
            vm.selectTextLayer(null)
        }
    }
    var trimTarget by remember { mutableStateOf<String?>(null) }
    var durationFor by remember { mutableStateOf<String?>(null) }

    val projectName = remember(state.audioClip?.displayName, state.visualClip?.displayName) {
        val raw = state.audioClip?.displayName ?: state.visualClip?.displayName
        raw?.let { if (it.contains('.')) it.substringBeforeLast('.') else it } ?: "New project"
    }
    val projectKind = run {
        val pictures = state.pictures.size
        val visual = when (state.visualClip?.type) {
            VisualType.STATIC_IMAGE -> if (pictures == 1) "1 picture" else "$pictures pictures"
            VisualType.LOOP_VIDEO -> "Loop video"
            VisualType.STANDARD_VIDEO -> "Video"
            null -> null
        }
        val audio = when (val n = state.audioParts.size) {
            0 -> null
            1 -> "audio"
            else -> "$n audio parts"
        }
        val parts = listOfNotNull(visual, audio)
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
                onSelectSticker = { id ->
                    vm.selectSticker(id)
                    if (id != null) selection = null
                },
                onMoveSticker = { id, dx, dy -> vm.moveSticker(id, dx, dy) },
                onTransformSticker = { id, z, r -> vm.transformSticker(id, z, r) },
                onSelectText = { id ->
                    vm.selectTextLayer(id)
                    if (id != null) selection = null
                },
                onMoveText = { id, dx, dy -> vm.moveTextLayer(id, dx, dy) },
                onResizeText = { id, size -> vm.resizeTextLayer(id, size) },
                onResizeSticker = { id, w ->
                    val st = state.stickers.find { it.id == id }
                    if (st != null) vm.updateStickerStyle(id, w, st.opacity)
                },
                onLayerGestureStart = { vm.beginEditGesture() },
                isFullscreen = isFullscreen,
                onToggleFullscreen = { isFullscreen = !isFullscreen },
                modifier = Modifier.weight(1f)
            )

            // Transport: start, back 10 s, play, still frame, sound.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { seekPreview(0L) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Go to start", tint = Paper, modifier = Modifier.size(24.dp))
                    }
                    IconButton(onClick = { seekPreview((state.playheadMs - 10_000L).coerceAtLeast(0L)) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Replay10, contentDescription = "Back 10 seconds", tint = Mist, modifier = Modifier.size(24.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Marigold)
                        .bounceClick(0.92f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val nextPlay = !state.isPlaying
                            if (nextPlay && state.playheadMs >= state.totalDurationMs - 200L) seekPreview(0L)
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
                    IconButton(onClick = { seekPreview((state.playheadMs + 10_000L).coerceAtMost(state.totalDurationMs)) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Forward10, contentDescription = "Forward 10 seconds", tint = Mist, modifier = Modifier.size(24.dp))
                    }
                    IconButton(onClick = { vm.exportThumbnailSnapshot() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = "Save a still frame", tint = Paper, modifier = Modifier.size(22.dp))
                    }
                }
            }

            if (!isFullscreen) {
                MultiTrackTimeline(
                    state = state,
                    selection = activeSelection,
                    onScrubStart = {
                        if (state.isPlaying) {
                            exoPlayer.pause()
                            vm.setPlaying(false)
                        }
                    },
                    onScrub = { ms -> vm.updatePlayhead(ms) },
                    onSeek = { ms -> seekPreview(ms) },
                    onSelect = { sel ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectClip(sel)
                    },
                    onAddMedia = { showMediaChoiceDialog = true },
                    onAddPicture = addPictures,
                    onAddAudio = addAudio,
                    onOpenOverlays = { selectClip(null); showStickerSheet = true },
                    onOpenText = { selectClip(null); showTextSheet = true },
                    onResizePictureStart = { vm.beginEditGesture() },
                    onResizePicture = { id, ms -> vm.setPictureDuration(id, ms) }
                )

                // Bottom bar: the tools, or the actions for what is selected.
                val selectedText = state.textLayers.find { it.id == state.selectedTextId }
                val selectedSticker = state.stickers.find { it.id == state.selectedStickerId }
                val barKey = when {
                    selectedText != null -> "text"
                    selectedSticker != null -> "overlay"
                    activeSelection is ClipSelection.Picture -> "picture"
                    activeSelection is ClipSelection.Video -> "video"
                    activeSelection is ClipSelection.Audio -> "audio"
                    else -> "tools"
                }
                Column(Modifier.fillMaxWidth().background(Night)) {
                    HorizontalDivider(color = Hairline, thickness = 1.dp)
                    Crossfade(targetState = barKey, animationSpec = tween(160), label = "bottom_bar") { key ->
                        when (key) {
                            "text" -> ActionBar(
                                caption = "Text selected. Drag it to move, drag a corner to resize.",
                                onDone = { vm.selectTextLayer(null) }
                            ) {
                                val t = state.textLayers.find { it.id == state.selectedTextId }
                                DockButton(Icons.Default.Edit, "Edit") { showTextSheet = true }
                                DockButton(Icons.Default.Add, "Bigger") { t?.let { vm.beginEditGesture(); vm.resizeTextLayer(it.id, (it.fontSizeSp * 1.15f).toInt() + 1) } }
                                DockButton(Icons.Default.Remove, "Smaller") { t?.let { vm.beginEditGesture(); vm.resizeTextLayer(it.id, (it.fontSizeSp / 1.15f).toInt()) } }
                                DockButton(Icons.Default.FilterCenterFocus, "Center") {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    vm.beginEditGesture(); vm.centerSelectedLayer()
                                }
                                DockButton(Icons.Default.DeleteOutline, "Delete", tint = Ember) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    t?.let { vm.removeTextLayer(it.id) }
                                    vm.selectTextLayer(null)
                                }
                            }
                            "overlay" -> ActionBar(
                                caption = "Overlay selected. Drag it to move, drag a corner to resize.",
                                onDone = { vm.selectSticker(null) }
                            ) {
                                val o = state.stickers.find { it.id == state.selectedStickerId }
                                DockButton(Icons.Default.Tune, "Adjust") { showStickerSheet = true }
                                DockButton(Icons.Default.Add, "Bigger") { o?.let { vm.beginEditGesture(); vm.updateStickerStyle(it.id, it.widthFraction * 1.15f, it.opacity) } }
                                DockButton(Icons.Default.Remove, "Smaller") { o?.let { vm.beginEditGesture(); vm.updateStickerStyle(it.id, it.widthFraction / 1.15f, it.opacity) } }
                                DockButton(Icons.Default.FilterCenterFocus, "Center") {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    vm.beginEditGesture(); vm.centerSelectedLayer()
                                }
                                DockButton(Icons.Default.DeleteOutline, "Delete", tint = Ember) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    o?.let { vm.removeSticker(it.id) }
                                    vm.selectSticker(null)
                                }
                            }
                            "picture" -> {
                                val spans = state.pictureSpans
                                val i = spans.indexOfFirst { it.item.id == (activeSelection as? ClipSelection.Picture)?.id }
                                val span = spans.getOrNull(i)
                                val fillsToEnd = i == spans.lastIndex && state.audioDurationMs > 0L
                                val caption = when {
                                    span == null -> ""
                                    fillsToEnd -> "Picture ${i + 1} of ${spans.size}. The last picture stays until the audio ends."
                                    span.lengthMs == 0L -> "Picture ${i + 1} of ${spans.size}. It starts after the audio ends, so it is left out."
                                    else -> "Picture ${i + 1} of ${spans.size}, on screen for ${formatClock(span.lengthMs)}. Drag its right edge to change."
                                }
                                ActionBar(caption = caption, onDone = { selectClip(null) }) {
                                    DockButton(Icons.Default.SwapHoriz, "Replace") {
                                        replaceTargetId = span?.item?.id
                                        replacePicturePicker.launch(arrayOf("image/*"))
                                    }
                                    DockButton(Icons.Default.Timer, "Duration", enabled = !fillsToEnd) { durationFor = span?.item?.id }
                                    DockButton(Icons.Default.AddPhotoAlternate, "Add more") { addPictures() }
                                    DockButton(Icons.Default.DeleteOutline, "Delete", tint = Ember) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        span?.let { vm.deletePicture(it.item.id) }
                                        selectClip(null)
                                    }
                                }
                            }
                            "video" -> {
                                val v = state.visualClip
                                val isLoop = v?.type == VisualType.LOOP_VIDEO
                                ActionBar(
                                    caption = if (isLoop) "Loop video. It repeats until the audio ends." else "Video. Trim cuts it without re-encoding.",
                                    onDone = { selectClip(null) }
                                ) {
                                    DockButton(Icons.Default.SwapHoriz, "Replace") {
                                        pendingVisualType = v?.type ?: VisualType.LOOP_VIDEO
                                        visualPicker.launch(arrayOf("video/*"))
                                    }
                                    if (!isLoop) DockButton(Icons.Default.ContentCut, "Trim") { trimTarget = TRIM_VIDEO }
                                    DockButton(Icons.Default.DeleteOutline, "Delete", tint = Ember) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        vm.removeVisual()
                                        selectClip(null)
                                    }
                                }
                            }
                            "audio" -> {
                                val spans = state.audioSpans
                                val i = spans.indexOfFirst { it.item.id == (activeSelection as? ClipSelection.Audio)?.id }
                                val span = spans.getOrNull(i)
                                val canSplit = span != null && state.playheadMs - span.startMs >= 500L && span.endMs - state.playheadMs >= 500L
                                val caption = if (span == null) "" else
                                    "Audio ${i + 1} of ${spans.size}, ${formatClock(span.lengthMs)} long. " +
                                        if (canSplit) "Split cuts it at the playhead." else "Move the playhead onto it to split it."
                                ActionBar(caption = caption, onDone = { selectClip(null) }) {
                                    DockButton(Icons.Default.ContentCut, "Split", enabled = canSplit) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        vm.splitAudioAt(state.playheadMs)
                                    }
                                    DockButton(Icons.Default.Crop, "Trim") { trimTarget = span?.item?.id }
                                    DockButton(Icons.Default.SwapHoriz, "Replace") {
                                        replaceTargetId = span?.item?.id
                                        replaceAudioPicker.launch(arrayOf("audio/*"))
                                    }
                                    DockButton(Icons.Default.LibraryMusic, "Add more") { addAudio() }
                                    DockButton(Icons.AutoMirrored.Filled.VolumeUp, "Sound") { showAudioStudioSheet = true }
                                    DockButton(Icons.Default.DeleteOutline, "Delete", tint = Ember) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        span?.let { vm.deleteAudioPart(it.item.id) }
                                        selectClip(null)
                                    }
                                }
                            }
                            else -> Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(88.dp)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                // Items are 62 dp wide so the last one is cut off, which shows the row scrolls.
                                DockButton(Icons.Default.AddPhotoAlternate, "Pictures", state.pictures.size) { addPictures() }
                                DockButton(Icons.Default.LibraryMusic, "Audio", state.audioParts.size) { addAudio() }
                                DockButton(Icons.Default.ContentCut, "Split") {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (state.audioParts.isEmpty()) {
                                        Toast.makeText(context, "Add audio first, then split it at the playhead", Toast.LENGTH_SHORT).show()
                                    } else {
                                        vm.splitAudioAt(state.playheadMs)
                                    }
                                }
                                DockButton(Icons.Outlined.Title, "Text", state.textLayers.size) { showTextSheet = true }
                                DockButton(Icons.Outlined.Layers, "Overlay", state.stickers.size) { showStickerSheet = true }
                                DockButton(Icons.AutoMirrored.Filled.VolumeUp, "Sound") { showAudioStudioSheet = true }
                                DockButton(Icons.Outlined.AspectRatio, "Canvas") { showCanvasSheet = true }
                                DockButton(Icons.Outlined.WaterDrop, "Filter") { showFilterSheet = true }
                                if (state.visualClip?.type == VisualType.STANDARD_VIDEO) {
                                    DockButton(Icons.Outlined.ContentCut, "Trim") { trimTarget = TRIM_VIDEO }
                                }
                                DockButton(Icons.Default.MergeType, "Join", state.chapterQueue.size) { showChaptersSheet = true }
                                DockButton(Icons.Default.QueueMusic, "Batch", state.batchQueue.size) { showBatchSheet = true }
                                DockButton(Icons.Outlined.BookmarkBorder, "Templates") { showTemplatesSheet = true }
                            }
                        }
                    }
                }
            }
        }
    }

    val durationPicture = durationFor?.let { id -> state.pictures.find { it.id == id } }
    if (durationPicture != null) {
        PictureDurationDialog(
            currentMs = durationPicture.durationMs,
            onDismiss = { durationFor = null },
            onSet = { ms ->
                vm.beginEditGesture()
                vm.setPictureDuration(durationPicture.id, ms)
                durationFor = null
            }
        )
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
                showMediaChoiceDialog = false
                if (type == VisualType.STATIC_IMAGE) {
                    addPictures()
                } else {
                    pendingVisualType = type
                    visualPicker.launch(arrayOf("video/*"))
                }
            },
            onPickAudio = {
                showMediaChoiceDialog = false
                addAudio()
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
            SheetTitle("Sound")
            Text(
                "Volume, fades and music make the export slower, because the audio has to be re-encoded. Leave them as they are for the fastest export.",
                style = SwiftType.BodySmall,
                color = Mist
            )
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
                EmptyListNote("Add a GIF, logo or PNG to place it over your video. Drag it on the preview to move it, drag a corner to resize.")
            } else {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.stickers.forEach { st ->
                        ChoiceChip(label = st.displayName, selected = st.id == selected?.id, onClick = { vm.selectSticker(st.id) })
                    }
                }
                if (selected != null) {
                    Column {
                        ValueLabel("Size", "${(selected.widthFraction * 100).toInt()}%")
                        Slider(value = selected.widthFraction, onValueChange = { vm.updateStickerStyle(selected.id, it, selected.opacity) }, valueRange = 0.05f..0.95f, colors = longPlaySliderColors())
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
                Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 12f..240f, colors = longPlaySliderColors())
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

    // Trim an audio part or the video, without re-encoding.
    trimTarget?.let { target ->
        val part = state.audioParts.find { it.id == target }
        val video = state.visualClip?.takeIf { target == TRIM_VIDEO && it.type == VisualType.STANDARD_VIDEO }
        if (part != null || video != null) {
            val maxDur = (part?.durationMs ?: video?.durationMs ?: 10_000L).coerceAtLeast(1000L)
            val curStart = part?.trimStartMs ?: video?.trimStartMs ?: 0L
            val curEnd = part?.trimEndMs ?: video?.trimEndMs ?: maxDur
            var sliderRange by remember(target, maxDur, curStart, curEnd) { mutableStateOf(curStart.toFloat()..curEnd.toFloat()) }

            LongPlaySheet(onDismissRequest = { trimTarget = null }) {
                SheetTitle(if (part != null) "Trim audio" else "Trim video")
                Text(
                    (part?.displayName?.let { "$it. " } ?: "") + "Drag the two handles to keep only the part you want. Nothing is re-encoded, so it stays fast.",
                    style = SwiftType.BodySmall,
                    color = Mist
                )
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
                    onClick = {
                        if (part != null) vm.trimAudioPart(part.id, sliderRange.start.toLong(), sliderRange.endInclusive.toLong())
                        else vm.updateTrimRange(sliderRange.start.toLong(), sliderRange.endInclusive.toLong())
                        trimTarget = null
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // Export settings.
    if (showExportSheet) {
        val settings = state.exportSettings
        LongPlaySheet(onDismissRequest = { showExportSheet = false }) {
            SheetTitle("Export")

            val parts = state.audioParts.size
            val audioLine = when {
                state.needsAudioProcessing -> "The audio is re-encoded once for your volume, fade or music settings. This is the slowest step."
                parts > 1 -> "Your $parts audio parts are joined and copied as they are."
                else -> "The audio is copied as it is."
            }
            val (modeTitle, modeBody) = when (state.visualClip?.type) {
                VisualType.STANDARD_VIDEO -> "Lossless cut" to "The video is cut without re-encoding, so it is quick. Overlays, text and filters are left out of this kind of export."
                VisualType.LOOP_VIDEO -> "Fast mode" to "Your clip is looped without re-encoding. $audioLine"
                VisualType.STATIC_IMAGE -> "Fast mode" to (
                    when {
                        state.pictures.size > 1 -> "Each picture is drawn once and repeated for its time, so a 10-hour video takes minutes. "
                        state.hasAnimatedVisuals -> "A short animated loop is drawn once and repeated, so a 10-hour video takes minutes. "
                        else -> "The picture is drawn once and looped, so a 10-hour video takes minutes. "
                    } + audioLine
                    )
                null -> "Nothing to export yet" to "Add pictures or a video first. Tap Add media under the preview."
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
private fun DockButton(
    icon: ImageVector,
    label: String,
    count: Int = 0,
    enabled: Boolean = true,
    tint: Color = Paper,
    onClick: () -> Unit
) {
    val text = if (count > 0) "$label $count" else label
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        modifier = Modifier
            .width(62.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick, onClickLabel = label)
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tint else Groove, modifier = Modifier.size(24.dp))
        Text(
            text,
            style = SwiftType.Caption.copy(fontFeatureSettings = "tnum"),
            color = when {
                !enabled -> Groove
                tint != Paper -> tint
                count > 0 -> Marigold
                else -> Mist
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Actions for what is selected: a line saying what it is, then Done and the action buttons. */
@Composable
private fun ActionBar(caption: String, onDone: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().height(88.dp)) {
        Text(
            caption,
            style = SwiftType.Caption,
            color = Mist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                modifier = Modifier
                    .width(62.dp)
                    .height(64.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onDone, onClickLabel = "Done")
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Marigold), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = Ink, modifier = Modifier.size(20.dp))
                }
                Text("Done", style = SwiftType.Caption, color = Paper)
            }
            Box(Modifier.width(1.dp).height(40.dp).background(Hairline))
            actions()
        }
    }
}

/** How long a picture stays on screen, in hours, minutes and seconds, with quick picks. */
@Composable
private fun PictureDurationDialog(currentMs: Long, onDismiss: () -> Unit, onSet: (Long) -> Unit) {
    val totalSec = currentMs / 1000L
    var hours by remember { mutableStateOf((totalSec / 3600).toString()) }
    var minutes by remember { mutableStateOf(((totalSec % 3600) / 60).toString()) }
    var seconds by remember { mutableStateOf((totalSec % 60).toString()) }
    val chosenMs = ((hours.toLongOrNull() ?: 0L) * 3600L + (minutes.toLongOrNull() ?: 0L) * 60L + (seconds.toLongOrNull() ?: 0L)) * 1000L
    fun setFrom(ms: Long) {
        val sec = ms / 1000L
        hours = (sec / 3600).toString(); minutes = ((sec % 3600) / 60).toString(); seconds = (sec % 60).toString()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Dusk,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Show this picture for", style = SwiftType.Title.copy(fontSize = 20.sp), color = Paper) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Hours" to hours, "Minutes" to minutes, "Seconds" to seconds).forEachIndexed { i, (label, value) ->
                        OutlinedTextField(
                            value = value,
                            onValueChange = { v ->
                                val digits = v.filter { it.isDigit() }.take(if (i == 0) 2 else 3)
                                when (i) { 0 -> hours = digits; 1 -> minutes = digits; else -> seconds = digits }
                            },
                            label = { Text(label) },
                            singleLine = true,
                            textStyle = SwiftType.Body.copy(fontFeatureSettings = "tnum"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = FieldShape,
                            colors = longPlayFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(10_000L to "10 s", 30_000L to "30 s", 60_000L to "1 min", 5 * 60_000L to "5 min", 30 * 60_000L to "30 min", 3_600_000L to "1 hour").forEach { (ms, label) ->
                        ChoiceChip(label = label, selected = chosenMs == ms, onClick = { setFrom(ms) })
                    }
                }
                Text("Pictures after this one move along. The last picture always stays until the audio ends.", style = SwiftType.Caption, color = Dim)
            }
        },
        confirmButton = {
            PrimaryButton(text = "Set", onClick = { onSet(chosenMs.coerceAtLeast(EditorUiState.MIN_PICTURE_MS)) }, enabled = chosenMs >= 1000L)
        },
        dismissButton = { QuietButton(text = "Cancel", onClick = onDismiss) }
    )
}

private const val TRIM_VIDEO = "video"

/**
 * The preview player. Constant-bitrate seeking lets it start an MP3 part from the middle (after a
 * cut or trim); without it, MP3s that have no seek table can't be clipped.
 */
@androidx.annotation.OptIn(UnstableApi::class)
private fun buildPreviewPlayer(context: Context): ExoPlayer =
    ExoPlayer.Builder(context)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(context, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true))
        )
        .build()

/** The audio part playing at [ms] on the timeline, and how far into that part it is. */
private fun playerPositionFor(state: EditorUiState, ms: Long): Pair<Int, Long> {
    val spans = state.audioSpans
    if (spans.isEmpty()) return 0 to 0L
    val i = spans.indexOfLast { it.startMs <= ms }.coerceAtLeast(0)
    return i to (ms - spans[i].startMs).coerceIn(0L, spans[i].lengthMs)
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
