package com.swiftcut.editor.viewmodel

import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.swiftcut.editor.engine.FastRenderEngine
import com.swiftcut.editor.model.*
import com.swiftcut.editor.service.ExportForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val renderEngine = FastRenderEngine(application)
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var exportJob: Job? = null
    private var lastNotifUpdateMs: Long = 0L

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

    fun addSticker(uri: Uri) {
        viewModelScope.launch {
            val name = queryDisplayName(uri)
            val mime = getApplication<Application>().contentResolver.getType(uri) ?: ""
            val isGif = mime.contains("gif", ignoreCase = true) || name.endsWith(".gif", ignoreCase = true)
            val sticker = StickerOverlay(
                uri = uri,
                displayName = name,
                isAnimatedGif = isGif
            )
            _uiState.update {
                it.copy(
                    stickers = it.stickers + sticker,
                    selectedStickerId = sticker.id
                )
            }
        }
    }

    fun selectSticker(id: String?) {
        _uiState.update { it.copy(selectedStickerId = id) }
    }

    fun moveSticker(id: String, deltaXNorm: Float, deltaYNorm: Float) {
        _uiState.update { state ->
            state.copy(
                stickers = state.stickers.map { st ->
                    if (st.id == id) {
                        st.copy(
                            normalizedX = (st.normalizedX + deltaXNorm).coerceIn(0.08f, 0.92f),
                            normalizedY = (st.normalizedY + deltaYNorm).coerceIn(0.08f, 0.92f)
                        )
                    } else st
                }
            )
        }
    }

    fun updateStickerStyle(id: String, widthFraction: Float, opacity: Float) {
        _uiState.update { state ->
            state.copy(
                stickers = state.stickers.map { st ->
                    if (st.id == id) {
                        st.copy(
                            widthFraction = widthFraction.coerceIn(0.10f, 0.75f),
                            opacity = opacity.coerceIn(0.15f, 1.0f)
                        )
                    } else st
                }
            )
        }
    }

    fun removeSticker(id: String) {
        _uiState.update { state ->
            val remaining = state.stickers.filterNot { it.id == id }
            state.copy(
                stickers = remaining,
                selectedStickerId = if (state.selectedStickerId == id) remaining.lastOrNull()?.id else state.selectedStickerId
            )
        }
    }

    fun updateTextOverlay(
        text: String,
        fontSizeSp: Int = _uiState.value.textOverlay?.fontSizeSp ?: 46,
        colorHex: String = _uiState.value.textOverlay?.colorHex ?: "#FFFFFF",
        showPill: Boolean = _uiState.value.textOverlay?.showBackgroundPill ?: true
    ) {
        _uiState.update {
            if (text.isBlank()) {
                it.copy(textOverlay = null)
            } else {
                val cur = it.textOverlay
                it.copy(
                    textOverlay = TextOverlay(
                        text = text,
                        fontSizeSp = fontSizeSp,
                        colorHex = colorHex,
                        showBackgroundPill = showPill,
                        normalizedX = cur?.normalizedX ?: 0.5f,
                        normalizedY = cur?.normalizedY ?: 0.85f
                    )
                )
            }
        }
    }

    fun moveTextOverlay(deltaXNorm: Float, deltaYNorm: Float) {
        _uiState.update { state ->
            val cur = state.textOverlay ?: return@update state
            state.copy(
                textOverlay = cur.copy(
                    normalizedX = (cur.normalizedX + deltaXNorm).coerceIn(0.12f, 0.88f),
                    normalizedY = (cur.normalizedY + deltaYNorm).coerceIn(0.10f, 0.90f)
                )
            )
        }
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
            } else {
                state
            }
        }
    }

    fun updatePlayhead(ms: Long) {
        _uiState.update { it.copy(playheadMs = ms.coerceIn(0L, it.totalDurationMs.coerceAtLeast(1L))) }
    }

    fun setPlaying(playing: Boolean) {
        _uiState.update { it.copy(isPlaying = playing) }
    }

    fun updateExportSettings(transform: (ExportSettings) -> ExportSettings) {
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
                    stickers = state.stickers,
                    textOverlay = state.textOverlay,
                    settings = state.exportSettings,
                    onProgress = { stage, pct, speed ->
                        _uiState.update {
                            it.copy(exportState = ExportState.Running(stage, pct, speed))
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifUpdateMs >= 500L || pct >= 97) {
                            lastNotifUpdateMs = now
                            ExportForegroundService.updateProgressNotification(getApplication(), stage, pct)
                        }
                    }
                )

                stopForegroundServiceSafe()

                _uiState.update {
                    when (outcome) {
                        is FastRenderEngine.RenderOutcome.Success ->
                            it.copy(
                                exportState = ExportState.Success(
                                    outputPath = outcome.outputPath,
                                    contentUri = outcome.contentUri,
                                    elapsedSeconds = outcome.elapsedSec
                                )
                            )
                        is FastRenderEngine.RenderOutcome.Failure ->
                            it.copy(exportState = ExportState.Error(outcome.reason))
                        FastRenderEngine.RenderOutcome.Cancelled ->
                            it.copy(exportState = ExportState.Idle)
                    }
                }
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
        } catch (e: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private suspend fun queryDisplayName(uri: Uri): String = withContext(Dispatchers.IO) {
        var result = "Media"
        getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                result = cursor.getString(idx) ?: "Media"
            }
        }
        result
    }
}
