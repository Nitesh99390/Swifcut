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

    fun selectVisualMedia(uri: Uri, type: VisualType) {
        viewModelScope.launch {
            val name = queryDisplayName(uri)
            val durationMs = if (type == VisualType.STATIC_IMAGE) {
                10_000L
            } else {
                probeDurationMs(uri).coerceAtLeast(1_000L)
            }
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
                    )
                )
            }
        }
    }

    fun setTextOverlay(text: String) {
        _uiState.update {
            it.copy(
                textOverlay = if (text.isBlank()) null else (it.textOverlay?.copy(text = text) ?: TextOverlay(text = text))
            )
        }
    }

    fun updateAudioTrim(startMs: Long, endMs: Long) {
        _uiState.update { state ->
            val audio = state.audioClip ?: return@update state
            state.copy(
                audioClip = audio.copy(
                    trimStartMs = startMs.coerceIn(0L, audio.durationMs - 500L),
                    trimEndMs = endMs.coerceIn(startMs + 500L, audio.durationMs)
                )
            )
        }
    }

    fun updatePlayhead(ms: Long) {
        _uiState.update { it.copy(playheadMs = ms.coerceIn(0L, it.totalDurationMs.coerceAtLeast(1L))) }
    }

    fun setPlaying(playing: Boolean) {
        _uiState.update { it.copy(isPlaying = playing) }
    }

    fun setZoom(zoom: Float) {
        _uiState.update { it.copy(zoomLevel = zoom.coerceIn(1f, 20f)) }
    }

    fun selectTool(tool: EditorTool) {
        _uiState.update { it.copy(activeTool = tool) }
    }

    fun updateExportSettings(transform: (ExportSettings) -> ExportSettings) {
        _uiState.update { it.copy(exportSettings = transform(it.exportSettings)) }
    }

    fun startExport() {
        val state = _uiState.value
        if (state.exportState is ExportState.Running) return

        exportJob = viewModelScope.launch {
            _uiState.update { it.copy(exportState = ExportState.Running("Starting fast export...", 0)) }
            updateForegroundNotification("Starting fast export...", 0)

            val outcome = renderEngine.exportProject(
                visual = state.visualClip,
                audio = state.audioClip,
                textOverlay = state.textOverlay,
                settings = state.exportSettings,
                onProgress = { stage, pct, speed ->
                    _uiState.update {
                        it.copy(exportState = ExportState.Running(stage, pct, speed))
                    }
                    updateForegroundNotification(stage, pct)
                }
            )

            stopForegroundService()

            _uiState.update {
                when (outcome) {
                    is FastRenderEngine.RenderOutcome.Success ->
                        it.copy(exportState = ExportState.Success(outcome.outputPath, outcome.elapsedSec))
                    is FastRenderEngine.RenderOutcome.Failure ->
                        it.copy(exportState = ExportState.Error(outcome.reason))
                    FastRenderEngine.RenderOutcome.Cancelled ->
                        it.copy(exportState = ExportState.Idle)
                }
            }
        }
    }

    fun cancelExport() {
        renderEngine.cancelAll()
        exportJob?.cancel()
        stopForegroundService()
        _uiState.update { it.copy(exportState = ExportState.Idle) }
    }

    fun dismissExportResult() {
        _uiState.update { it.copy(exportState = ExportState.Idle) }
    }

    private fun updateForegroundNotification(stage: String, progress: Int) {
        val app = getApplication<Application>()
        val intent = Intent(app, ExportForegroundService::class.java).apply {
            putExtra(ExportForegroundService.EXTRA_STAGE, stage)
            putExtra(ExportForegroundService.EXTRA_PROGRESS, progress)
        }
        ContextCompat.startForegroundService(app, intent)
    }

    private fun stopForegroundService() {
        val app = getApplication<Application>()
        app.stopService(Intent(app, ExportForegroundService::class.java))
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
