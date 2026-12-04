package com.swiftcut.editor.viewmodel

import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.swiftcut.editor.data.ExportsRepository
import com.swiftcut.editor.data.ProjectRepository
import com.swiftcut.editor.data.SettingsRepository
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.engine.FastRenderEngine
import com.swiftcut.editor.model.*
import com.swiftcut.editor.service.ExportForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private data class UndoSnapshot(
        val stickers: List<StickerOverlay>,
        val textLayers: List<TextOverlay>,
        val exportSettings: ExportSettings,
        val bgmClip: BgmClip?
    )

    private val renderEngine = FastRenderEngine(application)
    private val projectRepo = ProjectRepository(application)
    private val exportsRepo = ExportsRepository(application)
    private val settingsRepo = SettingsRepository(application)

    private val _uiState = MutableStateFlow(EditorUiState(savedTemplates = projectRepo.loadTemplates()))
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    init {
        refreshRecentExports()
        viewModelScope.launch {
            val (res, cont) = settingsRepo.loadDefaults()
            _uiState.update {
                it.copy(exportSettings = it.exportSettings.copy(resolution = res, container = cont))
            }
        }
    }

    private val undoStack = ArrayDeque<UndoSnapshot>()
    private val redoStack = ArrayDeque<UndoSnapshot>()
    private var exportJob: Job? = null
    private var lastNotifUpdateMs: Long = 0L

    private fun pushUndoSnapshot() {
        val s = _uiState.value
        undoStack.addLast(UndoSnapshot(s.stickers, s.textLayers, s.exportSettings, s.bgmClip))
        if (undoStack.size > 25) undoStack.removeFirst()
        redoStack.clear()
        syncUndoFlags()
    }

    private fun syncUndoFlags() {
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val cur = _uiState.value
        redoStack.addLast(UndoSnapshot(cur.stickers, cur.textLayers, cur.exportSettings, cur.bgmClip))
        val prev = undoStack.removeLast()
        _uiState.update {
            it.copy(
                stickers = prev.stickers,
                textLayers = prev.textLayers,
                exportSettings = prev.exportSettings,
                bgmClip = prev.bgmClip,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val cur = _uiState.value
        undoStack.addLast(UndoSnapshot(cur.stickers, cur.textLayers, cur.exportSettings, cur.bgmClip))
        val next = redoStack.removeLast()
        _uiState.update {
            it.copy(
                stickers = next.stickers,
                textLayers = next.textLayers,
                exportSettings = next.exportSettings,
                bgmClip = next.bgmClip,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }


    fun refreshRecentExports() {
        viewModelScope.launch {
            val list = exportsRepo.loadRecentExports()
            _uiState.update { it.copy(recentExports = list) }
        }
    }

    fun transformSticker(id: String, zoomFactor: Float, rotationDeltaDeg: Float) {
        _uiState.update { state ->
            state.copy(
                stickers = state.stickers.map { st ->
                    if (st.id == id) {
                        st.copy(
                            widthFraction = (st.widthFraction * zoomFactor).coerceIn(0.10f, 0.80f),
                            rotationDeg = (st.rotationDeg + rotationDeltaDeg) % 360f
                        )
                    } else st
                }
            )
        }
    }

    fun addChapterFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val items = uris.map { uri ->
                val name = queryDisplayName(uri)
                val mime = getApplication<Application>().contentResolver.getType(uri) ?: "audio/mpeg"
                val dur = probeDurationMs(uri).coerceAtLeast(1_000L)
                BatchAudioItem(uri = uri, displayName = name, mimeType = mime, durationMs = dur)
            }
            _uiState.update {
                it.copy(
                    chapterQueue = it.chapterQueue + items,
                    statusToast = "Added ${items.size} chapter(s) for merging"
                )
            }
        }
    }


    fun setPersistentResolution(res: ExportResolution) {
        _uiState.update { it.copy(exportSettings = it.exportSettings.copy(resolution = res)) }
        viewModelScope.launch { settingsRepo.saveResolution(res) }
    }

    fun setPersistentContainer(container: OutputContainer) {
        _uiState.update { it.copy(exportSettings = it.exportSettings.copy(container = container)) }
        viewModelScope.launch { settingsRepo.saveContainer(container) }
    }

    fun moveChapter(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            val list = state.chapterQueue.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices) return@update state
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            state.copy(chapterQueue = list)
        }
    }

    fun removeChapterItem(id: String) {
        _uiState.update { it.copy(chapterQueue = it.chapterQueue.filterNot { c -> c.id == id }) }
    }

    fun clearChapters() {
        _uiState.update { it.copy(chapterQueue = emptyList()) }
    }

    fun buildYouTubeTimestamps(): String {
        val chapters = _uiState.value.chapterQueue
        if (chapters.isEmpty()) return ""
        val sb = StringBuilder()
        var cursorMs = 0L
        chapters.forEachIndexed { idx, ch ->
            val cleanTitle = ch.displayName.substringBeforeLast('.').ifBlank { "Chapter ${idx + 1}" }
            sb.append(formatTimecode(cursorMs)).append(" ").append(cleanTitle).append("\n")
            cursorMs += ch.durationMs
        }
        return sb.toString().trim()
    }

    fun startMergedChaptersExport() {
        val state = _uiState.value
        if (state.exportState is ExportState.Running) return
        exportJob = viewModelScope.launch {
            try {
                _uiState.update { it.copy(exportState = ExportState.Running("Joining chapters...", 0, "", "Merging ${state.chapterQueue.size} chapters")) }
                startForegroundServiceSafe("Merging ${state.chapterQueue.size} chapters...", 0)
                val outcome = renderEngine.exportMergedChapters(
                    visual = state.visualClip,
                    chapters = state.chapterQueue,
                    bgm = state.bgmClip,
                    stickers = state.stickers,
                    textLayers = state.textLayers,
                    settings = state.exportSettings,
                    onProgress = { stage, pct, speed ->
                        _uiState.update { it.copy(exportState = ExportState.Running(stage, pct, speed, "Chapters Merge (${state.chapterQueue.size})")) }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifUpdateMs >= 500L) {
                            lastNotifUpdateMs = now
                            ExportForegroundService.updateProgressNotification(getApplication(), stage, pct)
                        }
                    }
                )
                stopForegroundServiceSafe()
                refreshRecentExports()
                _uiState.update {
                    when (outcome) {
                        is FastRenderEngine.RenderOutcome.Success ->
                            it.copy(exportState = ExportState.Success(outcome.outputPath, outcome.contentUri, outcome.elapsedSec))
                        is FastRenderEngine.RenderOutcome.Failure ->
                            it.copy(exportState = ExportState.Error(outcome.reason))
                        FastRenderEngine.RenderOutcome.Cancelled ->
                            it.copy(exportState = ExportState.Idle)
                    }
                }
            } catch (ce: CancellationException) {
                stopForegroundServiceSafe()
                _uiState.update { it.copy(exportState = ExportState.Idle) }
                throw ce
            } catch (t: Throwable) {
                stopForegroundServiceSafe()
                _uiState.update { it.copy(exportState = ExportState.Error("Merge error: ${t.javaClass.simpleName}: ${t.message}")) }
            }
        }
    }

    fun exportThumbnailSnapshot() {
        val state = _uiState.value
        if (state.exportState is ExportState.Running) return
        viewModelScope.launch {
            _uiState.update { it.copy(exportState = ExportState.Running("Rendering HD Thumbnail...", 50)) }
            val outcome = renderEngine.exportThumbnail(
                visual = state.visualClip,
                stickers = state.stickers,
                textLayers = state.textLayers,
                settings = state.exportSettings
            )
            _uiState.update {
                when (outcome) {
                    is FastRenderEngine.RenderOutcome.Success ->
                        it.copy(exportState = ExportState.Success(outcome.outputPath, outcome.contentUri, outcome.elapsedSec, isImage = true))
                    is FastRenderEngine.RenderOutcome.Failure ->
                        it.copy(exportState = ExportState.Error(outcome.reason))
                    FastRenderEngine.RenderOutcome.Cancelled ->
                        it.copy(exportState = ExportState.Idle)
                }
            }
        }
    }

    fun clearStatusToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    fun resetProject() {
        pushUndoSnapshot()
        _uiState.update {
            it.copy(
                visualClip = null,
                audioClip = null,
                bgmClip = null,
                stickers = emptyList(),
                selectedStickerId = null,
                textLayers = emptyList(),
                selectedTextId = null,
                batchQueue = emptyList(),
                playheadMs = 0L,
                isPlaying = false,
                statusToast = "Workspace reset"
            )
        }
    }

    fun selectVisualMedia(uri: Uri, type: VisualType) {
        viewModelScope.launch {
            val name = queryDisplayName(uri)
            val durationMs = if (type == VisualType.STATIC_IMAGE) 10_000L else probeDurationMs(uri).coerceAtLeast(1_000L)
            _uiState.update {
                it.copy(
                    visualClip = VisualClip(
                        uri = uri,
                        displayName = name,
                        type = type,
                        durationMs = durationMs,
                        trimStartMs = 0L,
                        trimEndMs = durationMs
                    ),
                    playheadMs = 0L
                )
            }
        }
    }

    fun selectAudioMedia(uri: Uri) {
        viewModelScope.launch {
            val name = queryDisplayName(uri)
            val cleanBaseName = name.substringBeforeLast('.').ifBlank { "SwiftCut_Export" }
            val mime = getApplication<Application>().contentResolver.getType(uri) ?: "audio/mpeg"
            val durationMs = probeDurationMs(uri).coerceAtLeast(1_000L)
            _uiState.update {
                it.copy(
                    audioClip = AudioClip(
                        uri = uri,
                        displayName = name,
                        mimeType = mime,
                        durationMs = durationMs,
                        trimStartMs = 0L,
                        trimEndMs = durationMs
                    ),
                    exportSettings = it.exportSettings.copy(outputFileName = cleanBaseName)
                )
            }
        }
    }

    fun addBatchAudioFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val items = uris.map { uri ->
                val name = queryDisplayName(uri)
                val mime = getApplication<Application>().contentResolver.getType(uri) ?: "audio/mpeg"
                val dur = probeDurationMs(uri).coerceAtLeast(1_000L)
                BatchAudioItem(uri = uri, displayName = name, mimeType = mime, durationMs = dur)
            }
            _uiState.update {
                it.copy(
                    batchQueue = it.batchQueue + items,
                    statusToast = "Added ${items.size} audio file(s) to Batch Queue"
                )
            }
        }
    }

    fun removeBatchItem(id: String) {
        _uiState.update { it.copy(batchQueue = it.batchQueue.filterNot { item -> item.id == id }) }
    }

    fun clearBatchQueue() {
        _uiState.update { it.copy(batchQueue = emptyList()) }
    }

    fun startBatchExport() {
        val state = _uiState.value
        if (state.exportState is ExportState.Running) return
        if (state.visualClip == null) {
            _uiState.update { it.copy(exportState = ExportState.Error("Select a cover Image or Loop Video first for Batch Export.")) }
            return
        }
        if (state.batchQueue.isEmpty()) {
            _uiState.update { it.copy(exportState = ExportState.Error("Add at least 1 audio file to the Batch Queue.")) }
            return
        }

        exportJob = viewModelScope.launch {
            val batchStart = System.currentTimeMillis()
            val total = state.batchQueue.size
            var successCount = 0
            var lastUri: Uri? = null

            try {
                startForegroundServiceSafe("Batch Queue (1/$total)...", 0)
                for ((idx, item) in state.batchQueue.withIndex()) {
                    val epNum = idx + 1
                    val batchLabel = "Episode $epNum / $total • ${item.displayName}"
                    val epAudio = AudioClip(
                        uri = item.uri,
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        durationMs = item.durationMs,
                        trimStartMs = 0L,
                        trimEndMs = item.durationMs,
                        volume = state.audioClip?.volume ?: 1.0f,
                        fadeInSec = state.audioClip?.fadeInSec ?: 0,
                        fadeOutSec = state.audioClip?.fadeOutSec ?: 0
                    )
                    val epSettings = state.exportSettings.copy(
                        outputFileName = item.displayName.substringBeforeLast('.').ifBlank { "SwiftCut_Ep_$epNum" }
                    )

                    val outcome = renderEngine.exportProject(
                        visual = state.visualClip,
                        audio = epAudio,
                        bgm = state.bgmClip,
                        stickers = state.stickers,
                        textLayers = state.textLayers,
                        settings = epSettings,
                        onProgress = { stage, pct, speed ->
                            val overallPct = (((idx * 100) + pct) / total).coerceIn(0, 99)
                            _uiState.update {
                                it.copy(exportState = ExportState.Running(stage, overallPct, speed, batchLabel))
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastNotifUpdateMs >= 500L) {
                                lastNotifUpdateMs = now
                                ExportForegroundService.updateProgressNotification(getApplication(), batchLabel, overallPct)
                            }
                        }
                    )

                    when (outcome) {
                        is FastRenderEngine.RenderOutcome.Success -> {
                            successCount++
                            lastUri = outcome.contentUri
                        }
                        is FastRenderEngine.RenderOutcome.Cancelled -> {
                            stopForegroundServiceSafe()
                            _uiState.update { it.copy(exportState = ExportState.Idle) }
                            return@launch
                        }
                        is FastRenderEngine.RenderOutcome.Failure -> {
                            stopForegroundServiceSafe()
                            _uiState.update {
                                it.copy(exportState = ExportState.Error("Failed on Episode $epNum (${item.displayName}): ${outcome.reason}"))
                            }
                            return@launch
                        }
                    }
                }

                stopForegroundServiceSafe()
                refreshRecentExports()
                val elapsed = (System.currentTimeMillis() - batchStart) / 1000.0
                _uiState.update {
                    it.copy(
                        batchQueue = emptyList(),
                        exportState = ExportState.Success(
                            outputPath = "$successCount/$total videos saved to Movies/SwiftCut/",
                            contentUri = lastUri,
                            elapsedSeconds = elapsed
                        )
                    )
                }
            } catch (ce: CancellationException) {
                stopForegroundServiceSafe()
                _uiState.update { it.copy(exportState = ExportState.Idle) }
                throw ce
            } catch (t: Throwable) {
                stopForegroundServiceSafe()
                _uiState.update {
                    it.copy(exportState = ExportState.Error("Batch error: ${t.javaClass.simpleName}: ${t.message}"))
                }
            }
        }
    }

    fun selectBgmAudio(uri: Uri) {
        viewModelScope.launch {
            pushUndoSnapshot()
            val name = queryDisplayName(uri)
            _uiState.update {
                it.copy(bgmClip = BgmClip(uri = uri, displayName = name, volume = it.bgmClip?.volume ?: 0.15f))
            }
        }
    }

    fun removeBgm() {
        pushUndoSnapshot()
        _uiState.update { it.copy(bgmClip = null) }
    }

    fun updateAudioStudio(mainVol: Float, fadeIn: Int, fadeOut: Int, bgmVol: Float) {
        pushUndoSnapshot()
        _uiState.update { state ->
            state.copy(
                audioClip = state.audioClip?.copy(
                    volume = mainVol.coerceIn(0.5f, 2.0f),
                    fadeInSec = fadeIn.coerceIn(0, 10),
                    fadeOutSec = fadeOut.coerceIn(0, 10)
                ),
                bgmClip = state.bgmClip?.copy(volume = bgmVol.coerceIn(0.05f, 0.50f))
            )
        }
    }

    fun addSticker(uri: Uri) {
        viewModelScope.launch {
            pushUndoSnapshot()
            val name = queryDisplayName(uri)
            val mime = getApplication<Application>().contentResolver.getType(uri) ?: ""
            val isGif = mime.contains("gif", ignoreCase = true) || name.endsWith(".gif", ignoreCase = true)
            val sticker = StickerOverlay(uri = uri, displayName = name, isAnimatedGif = isGif)
            _uiState.update {
                it.copy(stickers = it.stickers + sticker, selectedStickerId = sticker.id, selectedTextId = null)
            }
        }
    }


    fun centerSelectedLayer() {
        val s = _uiState.value
        if (s.selectedStickerId != null) {
            _uiState.update { st ->
                st.copy(stickers = st.stickers.map { if (it.id == s.selectedStickerId) it.copy(normalizedX = 0.5f, normalizedY = 0.5f) else it })
            }
        } else if (s.selectedTextId != null) {
            _uiState.update { st ->
                st.copy(textLayers = st.textLayers.map { if (it.id == s.selectedTextId) it.copy(normalizedX = 0.5f, normalizedY = 0.5f) else it })
            }
        }
    }

    fun deleteSelectedLayer() {
        val s = _uiState.value
        if (s.selectedStickerId != null) removeSticker(s.selectedStickerId)
        else if (s.selectedTextId != null) removeTextLayer(s.selectedTextId)
    }

    fun selectSticker(id: String?) {
        _uiState.update { it.copy(selectedStickerId = id, selectedTextId = if (id != null) null else it.selectedTextId) }
    }

    fun moveSticker(id: String, deltaXNorm: Float, deltaYNorm: Float) {
        _uiState.update { state ->
            state.copy(
                stickers = state.stickers.map { st ->
                    if (st.id == id) {
                        val nx = snapToCenter((st.normalizedX + deltaXNorm).coerceIn(0.08f, 0.92f))
                        val ny = snapToCenter((st.normalizedY + deltaYNorm).coerceIn(0.08f, 0.92f))
                        st.copy(normalizedX = nx, normalizedY = ny)
                    } else st
                }
            )
        }
    }

    fun updateStickerStyle(id: String, widthFraction: Float, opacity: Float) {
        _uiState.update { state ->
            state.copy(
                stickers = state.stickers.map { st ->
                    if (st.id == id) st.copy(widthFraction = widthFraction.coerceIn(0.10f, 0.75f), opacity = opacity.coerceIn(0.15f, 1.0f))
                    else st
                }
            )
        }
    }

    fun removeSticker(id: String) {
        pushUndoSnapshot()
        _uiState.update { state ->
            val remaining = state.stickers.filterNot { it.id == id }
            state.copy(
                stickers = remaining,
                selectedStickerId = if (state.selectedStickerId == id) remaining.lastOrNull()?.id else state.selectedStickerId
            )
        }
    }

    fun addOrUpdateTextLayer(
        id: String?,
        text: String,
        fontSizeSp: Int,
        colorHex: String,
        showPill: Boolean
    ) {
        pushUndoSnapshot()
        if (text.isBlank()) {
            if (id != null) removeTextLayer(id)
            return
        }
        _uiState.update { state ->
            val existing = state.textLayers.find { it.id == id }
            if (existing != null) {
                state.copy(
                    textLayers = state.textLayers.map {
                        if (it.id == id) it.copy(text = text, fontSizeSp = fontSizeSp, colorHex = colorHex, showBackgroundPill = showPill)
                        else it
                    },
                    selectedTextId = id
                )
            } else {
                val offsetY = if (state.textLayers.isEmpty()) 0.85f else 0.16f
                val created = TextOverlay(
                    text = text,
                    fontSizeSp = fontSizeSp,
                    colorHex = colorHex,
                    showBackgroundPill = showPill,
                    normalizedY = offsetY
                )
                state.copy(
                    textLayers = state.textLayers + created,
                    selectedTextId = created.id,
                    selectedStickerId = null
                )
            }
        }
    }

    fun importCustomFontForSelectedText(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val name = queryDisplayName(uri)
            val fontDir = File(getApplication<Application>().filesDir, "fonts").apply { mkdirs() }
            val safeName = name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dest = File(fontDir, safeName)
            runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
            }
            if (dest.exists()) {
                _uiState.update { state ->
                    val targetId = state.selectedTextId ?: state.textLayers.lastOrNull()?.id
                    state.copy(
                        textLayers = state.textLayers.map {
                            if (it.id == targetId) it.copy(customFontPath = dest.absolutePath, customFontName = name)
                            else it
                        },
                        statusToast = "Font loaded: $name"
                    )
                }
            }
        }
    }

    fun selectTextLayer(id: String?) {
        _uiState.update { it.copy(selectedTextId = id, selectedStickerId = if (id != null) null else it.selectedStickerId) }
    }

    fun moveTextLayer(id: String, deltaXNorm: Float, deltaYNorm: Float) {
        _uiState.update { state ->
            state.copy(
                textLayers = state.textLayers.map { t ->
                    if (t.id == id) {
                        val nx = snapToCenter((t.normalizedX + deltaXNorm).coerceIn(0.10f, 0.90f))
                        val ny = snapToCenter((t.normalizedY + deltaYNorm).coerceIn(0.08f, 0.92f))
                        t.copy(normalizedX = nx, normalizedY = ny)
                    } else t
                }
            )
        }
    }

    fun removeTextLayer(id: String) {
        pushUndoSnapshot()
        _uiState.update { state ->
            val rem = state.textLayers.filterNot { it.id == id }
            state.copy(
                textLayers = rem,
                selectedTextId = if (state.selectedTextId == id) rem.lastOrNull()?.id else state.selectedTextId
            )
        }
    }

    fun saveCurrentAsTemplate(templateName: String) {
        val s = _uiState.value
        val tpl = SavedTemplate(
            name = templateName.ifBlank { "Template ${s.savedTemplates.size + 1}" },
            visualUriString = s.visualClip?.uri?.toString(),
            visualName = s.visualClip?.displayName,
            visualTypeName = s.visualClip?.type?.name,
            bgmUriString = s.bgmClip?.uri?.toString(),
            bgmName = s.bgmClip?.displayName,
            bgmVolume = s.bgmClip?.volume ?: 0.15f,
            stickers = s.stickers.map {
                SavedSticker(it.id, it.uri.toString(), it.displayName, it.isAnimatedGif, it.normalizedX, it.normalizedY, it.widthFraction, it.opacity, it.rotationDeg)
            },
            textLayers = s.textLayers,
            aspectRatioName = s.exportSettings.aspectRatio.name,
            backgroundStyleName = s.exportSettings.backgroundStyle.name,
            colorFilterName = s.exportSettings.colorFilter.name,
            resolutionName = s.exportSettings.resolution.name,
            containerName = s.exportSettings.container.name,
            animatedNeonBar = s.exportSettings.animatedNeonBar,
            neonFrameBorder = s.exportSettings.neonFrameBorder
        )
        val updated = projectRepo.saveTemplate(tpl)
        _uiState.update { it.copy(savedTemplates = updated, statusToast = "Template '${tpl.name}' saved!") }
    }

    fun applyTemplate(tpl: SavedTemplate) {
        pushUndoSnapshot()
        _uiState.update { state ->
            val restoredVisual = if (!tpl.visualUriString.isNullOrBlank()) {
                VisualClip(
                    uri = Uri.parse(tpl.visualUriString),
                    displayName = tpl.visualName ?: "Cover",
                    type = runCatching { VisualType.valueOf(tpl.visualTypeName ?: "") }.getOrDefault(VisualType.STATIC_IMAGE)
                )
            } else state.visualClip

            val restoredBgm = if (!tpl.bgmUriString.isNullOrBlank()) {
                BgmClip(Uri.parse(tpl.bgmUriString), tpl.bgmName ?: "BGM", tpl.bgmVolume)
            } else null

            val restoredStickers = tpl.stickers.map {
                StickerOverlay(it.id, Uri.parse(it.uriString), it.displayName, it.isAnimatedGif, it.normalizedX, it.normalizedY, it.widthFraction, it.opacity, it.rotationDeg)
            }

            state.copy(
                visualClip = restoredVisual,
                bgmClip = restoredBgm,
                stickers = restoredStickers,
                textLayers = tpl.textLayers,
                selectedStickerId = null,
                selectedTextId = null,
                statusToast = "Loaded template '${tpl.name}'",
                exportSettings = state.exportSettings.copy(
                    aspectRatio = runCatching { AspectRatioPreset.valueOf(tpl.aspectRatioName) }.getOrDefault(AspectRatioPreset.LANDSCAPE_16_9),
                    backgroundStyle = runCatching { CanvasBackgroundStyle.valueOf(tpl.backgroundStyleName) }.getOrDefault(CanvasBackgroundStyle.BLUR),
                    colorFilter = runCatching { ColorFilterPreset.valueOf(tpl.colorFilterName) }.getOrDefault(ColorFilterPreset.NONE),
                    resolution = runCatching { ExportResolution.valueOf(tpl.resolutionName) }.getOrDefault(ExportResolution.FHD_1080),
                    container = runCatching { OutputContainer.valueOf(tpl.containerName) }.getOrDefault(OutputContainer.MP4),
                    animatedNeonBar = tpl.animatedNeonBar,
                    neonFrameBorder = tpl.neonFrameBorder
                )
            )
        }
    }

    fun deleteTemplate(id: String) {
        val updated = projectRepo.deleteTemplate(id)
        _uiState.update { it.copy(savedTemplates = updated) }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        _uiState.update { state ->
            val audio = state.audioClip
            val visual = state.visualClip
            if (audio != null) {
                val s = startMs.coerceIn(0L, (audio.durationMs - 1000L).coerceAtLeast(0L))
                val e = endMs.coerceIn((s + 1000L).coerceAtMost(audio.durationMs), audio.durationMs)
                state.copy(audioClip = audio.copy(trimStartMs = s, trimEndMs = e))
            } else if (visual != null && visual.type == VisualType.STANDARD_VIDEO) {
                val s = startMs.coerceIn(0L, (visual.durationMs - 1000L).coerceAtLeast(0L))
                val e = endMs.coerceIn((s + 1000L).coerceAtMost(visual.durationMs), visual.durationMs)
                state.copy(visualClip = visual.copy(trimStartMs = s, trimEndMs = e))
            } else state
        }
    }

    fun updatePlayhead(ms: Long) {
        _uiState.update { it.copy(playheadMs = ms.coerceIn(0L, it.totalDurationMs.coerceAtLeast(1L))) }
    }

    fun setPlaying(playing: Boolean) {
        _uiState.update { it.copy(isPlaying = playing) }
    }

    fun updateOutputFileName(name: String) {
        _uiState.update { it.copy(exportSettings = it.exportSettings.copy(outputFileName = name)) }
    }

    fun updateExportSettings(transform: (ExportSettings) -> ExportSettings) {
        pushUndoSnapshot()
        _uiState.update { it.copy(exportSettings = transform(it.exportSettings)) }
    }

    fun startExport() {
        val state = _uiState.value
        if (state.exportState is ExportState.Running) return

        exportJob = viewModelScope.launch {
            try {
                _uiState.update { it.copy(exportState = ExportState.Running("Starting fast export...", 0)) }
                startForegroundServiceSafe("Starting fast export...", 0)

                val outcome = renderEngine.exportProject(
                    visual = state.visualClip,
                    audio = state.audioClip,
                    bgm = state.bgmClip,
                    stickers = state.stickers,
                    textLayers = state.textLayers,
                    settings = state.exportSettings,
                    onProgress = { stage, pct, speed ->
                        _uiState.update { it.copy(exportState = ExportState.Running(stage, pct, speed)) }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifUpdateMs >= 500L || pct >= 97) {
                            lastNotifUpdateMs = now
                            ExportForegroundService.updateProgressNotification(getApplication(), stage, pct)
                        }
                    }
                )

                stopForegroundServiceSafe()
                refreshRecentExports()

                _uiState.update {
                    when (outcome) {
                        is FastRenderEngine.RenderOutcome.Success ->
                            it.copy(exportState = ExportState.Success(outcome.outputPath, outcome.contentUri, outcome.elapsedSec))
                        is FastRenderEngine.RenderOutcome.Failure ->
                            it.copy(exportState = ExportState.Error(outcome.reason))
                        FastRenderEngine.RenderOutcome.Cancelled ->
                            it.copy(exportState = ExportState.Idle)
                    }
                }
            } catch (ce: CancellationException) {
                stopForegroundServiceSafe()
                _uiState.update { it.copy(exportState = ExportState.Idle) }
                throw ce
            } catch (t: Throwable) {
                stopForegroundServiceSafe()
                _uiState.update {
                    it.copy(exportState = ExportState.Error("Export error: ${t.javaClass.simpleName}: ${t.message}"))
                }
            }
        }
    }

    fun cancelExport() {
        runCatching { renderEngine.cancelAll() }
        exportJob?.cancel()
        stopForegroundServiceSafe()
        _uiState.update { it.copy(exportState = ExportState.Idle) }
    }

    fun dismissExportResult() {
        _uiState.update { it.copy(exportState = ExportState.Idle) }
    }

    private fun snapToCenter(v: Float): Float = if (abs(v - 0.5f) < 0.025f) 0.5f else v

    private fun startForegroundServiceSafe(stage: String, progress: Int) {
        runCatching {
            val app = getApplication<Application>()
            val intent = Intent(app, ExportForegroundService::class.java).apply {
                putExtra(ExportForegroundService.EXTRA_STAGE, stage)
                putExtra(ExportForegroundService.EXTRA_PROGRESS, progress)
            }
            ContextCompat.startForegroundService(app, intent)
        }
    }

    private fun stopForegroundServiceSafe() {
        runCatching {
            val app = getApplication<Application>()
            app.stopService(Intent(app, ExportForegroundService::class.java))
        }
    }

    private suspend fun probeDurationMs(uri: Uri): Long = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(getApplication(), uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) { 0L } finally { runCatching { retriever.release() } }
    }

    private suspend fun queryDisplayName(uri: Uri): String = withContext(Dispatchers.IO) {
        var result = "Media"
        getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) result = cursor.getString(idx) ?: "Media"
        }
        result
    }
}
