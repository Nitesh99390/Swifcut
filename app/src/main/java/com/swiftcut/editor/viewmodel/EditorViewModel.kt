package com.swiftcut.editor.viewmodel

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.swiftcut.editor.data.ExportsRepository
import com.swiftcut.editor.data.ProjectRepository
import com.swiftcut.editor.data.SettingsRepository
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.model.*
import com.swiftcut.editor.service.ExportController
import com.swiftcut.editor.service.ExportTask
import com.swiftcut.editor.service.ExportTasks
import com.swiftcut.editor.service.toExportState
import kotlinx.coroutines.Dispatchers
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
        val bgmClip: BgmClip?,
        val visualClip: VisualClip?,
        val extraImages: List<VisualClip>,
        val audioClip: AudioClip?,
        val extraAudio: List<AudioClip>
    )

    private fun EditorUiState.snapshot() =
        UndoSnapshot(stickers, textLayers, exportSettings, bgmClip, visualClip, extraImages, audioClip, extraAudio)

    private fun EditorUiState.restore(snap: UndoSnapshot) = copy(
        stickers = snap.stickers,
        textLayers = snap.textLayers,
        exportSettings = snap.exportSettings,
        bgmClip = snap.bgmClip,
        visualClip = snap.visualClip,
        extraImages = snap.extraImages,
        audioClip = snap.audioClip,
        extraAudio = snap.extraAudio
    )

    private val projectRepo = ProjectRepository(application)
    private val exportsRepo = ExportsRepository(application)
    private val settingsRepo = SettingsRepository(application)

    private val _uiState = MutableStateFlow(EditorUiState(savedTemplates = projectRepo.loadTemplates()))
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    /** Set when the running export is a Batch Queue, so the queue is cleared once it succeeds. */
    private var clearBatchAfterExport = false

    init {
        refreshRecentExports()
        // Exports run in ExportForegroundService and can outlive this ViewModel; mirror their state here.
        viewModelScope.launch {
            var previous: ExportState? = null
            ExportController.state.collect { exportState ->
                _uiState.update { it.copy(exportState = exportState) }
                if (previous is ExportState.Running && exportState !is ExportState.Running) {
                    refreshRecentExports()
                    if (exportState is ExportState.Success && clearBatchAfterExport) {
                        _uiState.update { it.copy(batchQueue = emptyList()) }
                    }
                    clearBatchAfterExport = false
                }
                previous = exportState
            }
        }
        viewModelScope.launch {
            val (res, cont) = settingsRepo.loadDefaults()
            _uiState.update {
                it.copy(exportSettings = it.exportSettings.copy(resolution = res, container = cont))
            }
        }
    }

    private val undoStack = ArrayDeque<UndoSnapshot>()
    private val redoStack = ArrayDeque<UndoSnapshot>()

    private fun pushUndoSnapshot() {
        undoStack.addLast(_uiState.value.snapshot())
        if (undoStack.size > 25) undoStack.removeFirst()
        redoStack.clear()
        syncUndoFlags()
    }

    private fun syncUndoFlags() {
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(_uiState.value.snapshot())
        val prev = undoStack.removeLast()
        _uiState.update {
            it.restore(prev).copy(
                playheadMs = it.playheadMs.coerceAtMost(it.restore(prev).totalDurationMs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(_uiState.value.snapshot())
        val next = redoStack.removeLast()
        _uiState.update {
            it.restore(next).copy(
                playheadMs = it.playheadMs.coerceAtMost(it.restore(next).totalDurationMs),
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
                            widthFraction = (st.widthFraction * zoomFactor).coerceIn(0.05f, 0.95f),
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
        launchExport(ExportTasks.mergedChapters(_uiState.value))
    }

    fun exportThumbnailSnapshot() {
        val state = _uiState.value
        if (state.exportState is ExportState.Running) return
        viewModelScope.launch {
            ExportController.showResult(ExportState.Running("Rendering HD Thumbnail...", 50))
            val outcome = ExportController.engine(getApplication()).exportThumbnail(
                visual = state.visualClip,
                stickers = state.stickers,
                textLayers = state.textLayers,
                settings = state.exportSettings
            )
            ExportController.showResult(outcome.toExportState(isImage = true))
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
                extraImages = emptyList(),
                audioClip = null,
                extraAudio = emptyList(),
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
            pushUndoSnapshot()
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
                    extraImages = emptyList(),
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
            pushUndoSnapshot()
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
                    extraAudio = emptyList(),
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
            ExportController.showResult(ExportState.Error("Select a cover Image or Loop Video first for Batch Export."))
            return
        }
        if (state.batchQueue.isEmpty()) {
            ExportController.showResult(ExportState.Error("Add at least 1 audio file to the Batch Queue."))
            return
        }
        launchExport(ExportTasks.batch(state), clearBatchOnSuccess = true)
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
                    if (st.id == id) st.copy(widthFraction = widthFraction.coerceIn(0.05f, 0.95f), opacity = opacity.coerceIn(0.15f, 1.0f))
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
                extraImages = if (restoredVisual !== state.visualClip) emptyList() else state.extraImages,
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

    // ---- Pictures and audio parts on the timeline ----

    private fun EditorUiState.withPictures(list: List<VisualClip>): EditorUiState =
        if (list.isEmpty()) copy(visualClip = null, extraImages = emptyList())
        else copy(visualClip = list.first(), extraImages = list.drop(1))

    /** Volume and fades live on the first part, so they move with it when the first part changes. */
    private fun EditorUiState.withAudioParts(list: List<AudioClip>): EditorUiState {
        if (list.isEmpty()) return copy(audioClip = null, extraAudio = emptyList())
        val studio = audioClip
        val first = list.first()
        val head = if (studio != null && first.id != studio.id) {
            first.copy(volume = studio.volume, fadeInSec = studio.fadeInSec, fadeOutSec = studio.fadeOutSec)
        } else first
        return copy(audioClip = head, extraAudio = list.drop(1))
    }

    /** Saves the current state for Undo before a drag (resize, move) changes it many times. */
    fun beginEditGesture() = pushUndoSnapshot()

    /**
     * Adds pictures at the playhead. The picture under the playhead is cut there and the new
     * pictures share the rest of its time. Near a picture's edge (under a second) nothing is cut:
     * the picture and the new ones share its time equally. A video project becomes a picture project.
     */
    fun addPictures(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val added = uris.map { uri ->
                VisualClip(uri = uri, displayName = queryDisplayName(uri), type = VisualType.STATIC_IMAGE)
            }
            pushUndoSnapshot()
            _uiState.update { st ->
                val current = st.pictures
                val minMs = EditorUiState.MIN_PICTURE_MS
                if (current.isEmpty()) {
                    val total = if (st.audioDurationMs > 0L) st.audioDurationMs else 10_000L * added.size
                    val each = (total / added.size).coerceAtLeast(minMs)
                    st.withPictures(added.map { it.copy(durationMs = each, trimEndMs = each) }).copy(
                        playheadMs = 0L,
                        statusToast = if (added.size == 1) "Picture added" else "${added.size} pictures added"
                    )
                } else {
                    val spans = st.pictureSpans
                    val ph = st.playheadMs
                    val idx = spans.indexOfFirst { ph in it }.takeIf { it >= 0 } ?: spans.lastIndex
                    val target = spans[idx]
                    val canCut = ph - target.startMs >= minMs && target.endMs - ph >= minMs
                    val list = current.toMutableList()
                    if (canCut) {
                        list[idx] = target.item.copy(durationMs = ph - target.startMs)
                        val share = ((target.endMs - ph) / added.size).coerceAtLeast(minMs)
                        list.addAll(idx + 1, added.map { it.copy(durationMs = share) })
                    } else {
                        val share = (target.lengthMs / (added.size + 1)).coerceAtLeast(minMs)
                        list[idx] = target.item.copy(durationMs = share)
                        list.addAll(idx + 1, added.map { it.copy(durationMs = share) })
                    }
                    val startsAt = if (canCut) ph else target.startMs + (target.lengthMs / (added.size + 1))
                    st.withPictures(list).copy(
                        statusToast = (if (added.size == 1) "Picture added at " else "${added.size} pictures added from ") +
                            formatTimecode(startsAt)
                    )
                }
            }
        }
    }

    fun replacePicture(id: String, uri: Uri) {
        viewModelScope.launch {
            val name = queryDisplayName(uri)
            pushUndoSnapshot()
            _uiState.update { st ->
                st.withPictures(st.pictures.map { if (it.id == id) it.copy(uri = uri, displayName = name) else it })
            }
        }
    }

    /** Sets how long a picture stays on screen. Pictures after it move along. */
    fun setPictureDuration(id: String, durationMs: Long) {
        _uiState.update { st ->
            val ms = durationMs.coerceAtLeast(EditorUiState.MIN_PICTURE_MS)
            st.withPictures(st.pictures.map { if (it.id == id) it.copy(durationMs = ms) else it })
        }
    }

    /** Removes a picture. The picture before it takes over its time. */
    fun deletePicture(id: String) {
        pushUndoSnapshot()
        _uiState.update { st ->
            val list = st.pictures.toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return@update st
            val removed = list.removeAt(idx)
            if (idx > 0) {
                val prev = list[idx - 1]
                list[idx - 1] = prev.copy(durationMs = prev.durationMs + removed.durationMs)
            }
            st.withPictures(list).copy(statusToast = "Picture removed")
        }
    }

    /** Adds audio files after the last part. The first audio of a project also names the export. */
    fun addAudioParts(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val added = uris.map { uri ->
                val dur = probeDurationMs(uri).coerceAtLeast(1_000L)
                AudioClip(
                    uri = uri,
                    displayName = queryDisplayName(uri),
                    mimeType = resolver.getType(uri) ?: "audio/mpeg",
                    durationMs = dur,
                    trimStartMs = 0L,
                    trimEndMs = dur
                )
            }
            pushUndoSnapshot()
            _uiState.update { st ->
                val wasEmpty = st.audioParts.isEmpty()
                val next = st.withAudioParts(st.audioParts + added)
                if (wasEmpty) {
                    next.copy(
                        exportSettings = next.exportSettings.copy(
                            outputFileName = added.first().displayName.substringBeforeLast('.').ifBlank { "SwiftCut_Export" }
                        ),
                        statusToast = if (added.size == 1) null else "${added.size} audio files added"
                    )
                } else {
                    next.copy(statusToast = if (added.size == 1) "Audio added at the end" else "${added.size} audio files added at the end")
                }
            }
        }
    }

    fun replaceAudioPart(id: String, uri: Uri) {
        viewModelScope.launch {
            val dur = probeDurationMs(uri).coerceAtLeast(1_000L)
            val replacement = AudioClip(
                uri = uri,
                displayName = queryDisplayName(uri),
                mimeType = getApplication<Application>().contentResolver.getType(uri) ?: "audio/mpeg",
                durationMs = dur,
                trimStartMs = 0L,
                trimEndMs = dur
            )
            pushUndoSnapshot()
            _uiState.update { st ->
                st.withAudioParts(st.audioParts.map { if (it.id == id) replacement else it })
            }
        }
    }

    /** Cuts the audio part under [atMs] in two. Returns false when [atMs] is too close to a part's edge. */
    fun splitAudioAt(atMs: Long): Boolean {
        val st = _uiState.value
        val span = st.audioSpans.firstOrNull { atMs in it } ?: return false
        if (atMs - span.startMs < 500L || span.endMs - atMs < 500L) {
            _uiState.update { it.copy(statusToast = "Move the playhead a little away from the edge to cut") }
            return false
        }
        val part = span.item
        val cutInFile = part.trimStartMs + (atMs - span.startMs)
        val left = part.copy(trimEndMs = cutInFile)
        val right = part.copy(id = java.util.UUID.randomUUID().toString(), trimStartMs = cutInFile, volume = 1f, fadeInSec = 0, fadeOutSec = 0)
        pushUndoSnapshot()
        _uiState.update { s ->
            val list = s.audioParts.flatMap { if (it.id == part.id) listOf(left, right) else listOf(it) }
            s.withAudioParts(list).copy(statusToast = "Cut at ${formatTimecode(atMs)}")
        }
        return true
    }

    fun deleteAudioPart(id: String) {
        pushUndoSnapshot()
        _uiState.update { st ->
            val next = st.withAudioParts(st.audioParts.filterNot { it.id == id })
            next.copy(
                playheadMs = st.playheadMs.coerceAtMost(next.totalDurationMs),
                statusToast = "Audio part removed"
            )
        }
    }

    /** Removes the video (or all pictures) from the project. */
    fun removeVisual() {
        pushUndoSnapshot()
        _uiState.update { st ->
            val next = st.copy(visualClip = null, extraImages = emptyList())
            next.copy(playheadMs = st.playheadMs.coerceAtMost(next.totalDurationMs), statusToast = "Removed")
        }
    }

    fun resizeTextLayer(id: String, fontSizeSp: Int) {
        _uiState.update { st ->
            st.copy(textLayers = st.textLayers.map { if (it.id == id) it.copy(fontSizeSp = fontSizeSp.coerceIn(12, 240)) else it })
        }
    }

    /** Plays only [startMs]..[endMs] of one audio part's file. */
    fun trimAudioPart(id: String, startMs: Long, endMs: Long) {
        pushUndoSnapshot()
        _uiState.update { st ->
            val list = st.audioParts.map { part ->
                if (part.id != id) part
                else {
                    val s = startMs.coerceIn(0L, (part.durationMs - 1000L).coerceAtLeast(0L))
                    val e = endMs.coerceIn((s + 1000L).coerceAtMost(part.durationMs), part.durationMs)
                    part.copy(trimStartMs = s, trimEndMs = e)
                }
            }
            val next = st.withAudioParts(list)
            next.copy(playheadMs = st.playheadMs.coerceAtMost(next.totalDurationMs))
        }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        _uiState.update { state ->
            val audio = state.audioClip
            val visual = state.visualClip
            if (visual != null && visual.type == VisualType.STANDARD_VIDEO) {
                val s = startMs.coerceIn(0L, (visual.durationMs - 1000L).coerceAtLeast(0L))
                val e = endMs.coerceIn((s + 1000L).coerceAtMost(visual.durationMs), visual.durationMs)
                state.copy(visualClip = visual.copy(trimStartMs = s, trimEndMs = e))
            } else if (audio != null) {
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
        launchExport(ExportTasks.single(_uiState.value))
    }

    /** Hands [task] to the export service, which keeps running if the app is closed. */
    private fun launchExport(task: ExportTask, clearBatchOnSuccess: Boolean = false) {
        when (ExportController.start(getApplication(), task)) {
            // The task only finishes after the service picks it up, so setting this now is in time.
            ExportController.StartResult.STARTED -> clearBatchAfterExport = clearBatchOnSuccess
            ExportController.StartResult.BUSY ->
                _uiState.update { it.copy(statusToast = "An export is still running or stopping. Try again in a moment.") }
            // The controller has already put the error on screen.
            ExportController.StartResult.FAILED -> Unit
        }
    }

    fun cancelExport() {
        ExportController.cancel()
    }

    fun dismissExportResult() {
        ExportController.dismissResult()
    }

    private fun snapToCenter(v: Float): Float = if (abs(v - 0.5f) < 0.025f) 0.5f else v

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
