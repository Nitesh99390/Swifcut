package com.swiftcut.editor.model

import android.net.Uri
import java.util.UUID

enum class VisualType {
    STATIC_IMAGE,
    LOOP_VIDEO,
    STANDARD_VIDEO
}

data class VisualClip(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val type: VisualType,
    val durationMs: Long = 10_000L, // Default 10s for images
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs
)

data class AudioClip(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val mimeType: String = "audio/mp4",
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs,
    val volume: Float = 1.0f
)

data class TextOverlay(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val fontSizeSp: Int = 42,
    val colorHex: String = "#FFFFFF",
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.85f
)

enum class OutputContainer(val ext: String, val label: String) {
    MP4("mp4", "MP4 (Universal / YouTube)"),
    MKV("mkv", "MKV (Instant Copy for MP3/Opus + YouTube)")
}

enum class ExportResolution(val width: Int, val height: Int, val label: String) {
    HD_720(1280, 720, "720p HD"),
    FHD_1080(1920, 1080, "1080p Full HD")
}

data class ExportSettings(
    val outputFileName: String = "SwiftCut_${System.currentTimeMillis()}",
    val container: OutputContainer = OutputContainer.MP4,
    val resolution: ExportResolution = ExportResolution.FHD_1080,
    val instantStreamCopy: Boolean = true
)

sealed class ExportState {
    data object Idle : ExportState()
    data class Running(
        val stage: String,
        val progressPercent: Int,
        val speedLabel: String = ""
    ) : ExportState()
    data class Success(val outputPath: String, val elapsedSeconds: Double) : ExportState()
    data class Error(val message: String) : ExportState()
}

data class EditorUiState(
    val visualClip: VisualClip? = null,
    val audioClip: AudioClip? = null,
    val textOverlay: TextOverlay? = null,
    val playheadMs: Long = 0L,
    val isPlaying: Boolean = false,
    val zoomLevel: Float = 1.0f, // 1.0 = fits full timeline cleanly
    val activeTool: EditorTool = EditorTool.MEDIA,
    val exportSettings: ExportSettings = ExportSettings(),
    val exportState: ExportState = ExportState.Idle
) {
    /**
     * Effective timeline duration in ms.
     * Supports 10-hour+ audio tracks seamlessly without expanding memory.
     */
    val totalDurationMs: Long
        get() {
            val audioDur = audioClip?.let { (it.trimEndMs - it.trimStartMs).coerceAtLeast(0L) } ?: 0L
            val visualDur = visualClip?.let { (it.trimEndMs - it.trimStartMs).coerceAtLeast(0L) } ?: 0L
            return when (visualClip?.type) {
                VisualType.STATIC_IMAGE, VisualType.LOOP_VIDEO ->
                    if (audioDur > 0L) audioDur else visualDur.coerceAtLeast(10_000L)
                VisualType.STANDARD_VIDEO -> maxOf(visualDur, audioDur)
                null -> audioDur
            }
        }
}

enum class EditorTool(val label: String) {
    MEDIA("Media"),
    AUDIO("Audio"),
    TEXT("Text"),
    TRIM("Trim"),
    EXPORT("Export")
}
