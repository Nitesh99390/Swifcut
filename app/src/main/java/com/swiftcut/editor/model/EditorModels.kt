package com.swiftcut.editor.model

import android.net.Uri
import java.util.UUID

enum class VisualType(val badge: String) {
    STATIC_IMAGE("IMAGE"),
    LOOP_VIDEO("LOOP"),
    STANDARD_VIDEO("VIDEO")
}

enum class AspectRatioPreset(val label: String, val ratio: Float, val w1080: Int, val h1080: Int, val w720: Int, val h720: Int) {
    LANDSCAPE_16_9("16:9", 16f / 9f, 1920, 1080, 1280, 720),
    PORTRAIT_9_16("9:16", 9f / 16f, 1080, 1920, 720, 1280),
    SQUARE_1_1("1:1", 1f, 1080, 1080, 720, 720)
}

enum class CanvasBackgroundStyle(val label: String) {
    BLUR("Blur BG"),
    BLACK("Black Bars"),
    CROP_FILL("Crop Fill")
}

enum class ColorFilterPreset(val label: String, val ffmpegFilter: String?, val previewTintHex: String?) {
    NONE("Original", null, null),
    CINEMATIC("Cinematic", "eq=contrast=1.12:saturation=1.18:brightness=-0.03,vignette=PI/5", "#1A0F172A"),
    WARM_GOLD("Warm Gold", "eq=contrast=1.06:saturation=1.22:gamma_r=1.08:gamma_b=0.92", "#22F59E0B"),
    COOL_NIGHT("Cool Night", "eq=contrast=1.10:saturation=0.95:gamma_b=1.10:gamma_r=0.92", "#2238BDF8"),
    VIVID("Vivid Pop", "eq=contrast=1.15:saturation=1.35:brightness=0.02", "#14EC4899"),
    NOIR_BW("Noir B&W", "hue=s=0,eq=contrast=1.25", "#55111827")
}

data class VisualClip(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val type: VisualType,
    val durationMs: Long = 10_000L,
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
    val volume: Float = 1.0f,
    val fadeInSec: Int = 0,
    val fadeOutSec: Int = 0
)

data class BgmClip(
    val uri: Uri,
    val displayName: String,
    val volume: Float = 0.15f
)

data class StickerOverlay(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val isAnimatedGif: Boolean = false,
    val normalizedX: Float = 0.82f,
    val normalizedY: Float = 0.18f,
    val widthFraction: Float = 0.24f,
    val opacity: Float = 1.0f,
    val rotationDeg: Float = 0f
)

data class TextOverlay(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val fontSizeSp: Int = 46,
    val colorHex: String = "#FFFFFF",
    val showBackgroundPill: Boolean = true,
    val customFontPath: String? = null,
    val customFontName: String? = null,
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.85f
)

data class BatchAudioItem(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val durationMs: Long
)

data class ExportedVideoItem(
    val id: Long,
    val contentUri: Uri,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long
)

enum class OutputContainer(val ext: String, val label: String) {
    MP4("mp4", "MP4"),
    MKV("mkv", "MKV (Zero-Copy MP3/Opus)")
}

enum class ExportResolution(val label: String) {
    HD_720("720p"),
    FHD_1080("1080p")
}

data class ExportSettings(
    val outputFileName: String = "SwiftCut_${System.currentTimeMillis()}",
    val container: OutputContainer = OutputContainer.MP4,
    val resolution: ExportResolution = ExportResolution.FHD_1080,
    val aspectRatio: AspectRatioPreset = AspectRatioPreset.LANDSCAPE_16_9,
    val backgroundStyle: CanvasBackgroundStyle = CanvasBackgroundStyle.BLUR,
    val colorFilter: ColorFilterPreset = ColorFilterPreset.NONE,
    val animatedNeonBar: Boolean = false,
    val neonFrameBorder: Boolean = false
) {
    val targetWidth: Int
        get() = if (resolution == ExportResolution.FHD_1080) aspectRatio.w1080 else aspectRatio.w720

    val targetHeight: Int
        get() = if (resolution == ExportResolution.FHD_1080) aspectRatio.h1080 else aspectRatio.h720
}

data class SavedTemplate(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val savedAtMs: Long = System.currentTimeMillis(),
    val visualUriString: String? = null,
    val visualName: String? = null,
    val visualTypeName: String? = null,
    val bgmUriString: String? = null,
    val bgmName: String? = null,
    val bgmVolume: Float = 0.15f,
    val stickers: List<SavedSticker> = emptyList(),
    val textLayers: List<TextOverlay> = emptyList(),
    val aspectRatioName: String = AspectRatioPreset.LANDSCAPE_16_9.name,
    val backgroundStyleName: String = CanvasBackgroundStyle.BLUR.name,
    val colorFilterName: String = ColorFilterPreset.NONE.name,
    val resolutionName: String = ExportResolution.FHD_1080.name,
    val containerName: String = OutputContainer.MP4.name,
    val animatedNeonBar: Boolean = false,
    val neonFrameBorder: Boolean = false
)

data class SavedSticker(
    val id: String,
    val uriString: String,
    val displayName: String,
    val isAnimatedGif: Boolean,
    val normalizedX: Float,
    val normalizedY: Float,
    val widthFraction: Float,
    val opacity: Float,
    val rotationDeg: Float = 0f
)

sealed class ExportState {
    data object Idle : ExportState()
    data class Running(
        val stage: String,
        val progressPercent: Int,
        val speedLabel: String = "",
        val batchSummary: String = "",
        /** Wall-clock start of the whole export, for "Time spent". 0 when unknown. */
        val startedAtMs: Long = 0L
    ) : ExportState()
    data class Success(
        val outputPath: String,
        val contentUri: Uri?,
        val elapsedSeconds: Double,
        val isImage: Boolean = false
    ) : ExportState()
    data class Error(val message: String) : ExportState()
}

data class EditorUiState(
    val visualClip: VisualClip? = null,
    val audioClip: AudioClip? = null,
    val bgmClip: BgmClip? = null,
    val stickers: List<StickerOverlay> = emptyList(),
    val selectedStickerId: String? = null,
    val textLayers: List<TextOverlay> = emptyList(),
    val selectedTextId: String? = null,
    val batchQueue: List<BatchAudioItem> = emptyList(),
    val chapterQueue: List<BatchAudioItem> = emptyList(),
    val recentExports: List<ExportedVideoItem> = emptyList(),
    val savedTemplates: List<SavedTemplate> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val statusToast: String? = null,
    val playheadMs: Long = 0L,
    val isPlaying: Boolean = false,
    val exportSettings: ExportSettings = ExportSettings(),
    val exportState: ExportState = ExportState.Idle
) {
    val hasAnimatedVisuals: Boolean
        get() = stickers.any { it.isAnimatedGif } || exportSettings.animatedNeonBar

    val needsAudioProcessing: Boolean
        get() {
            val a = audioClip ?: return false
            return bgmClip != null ||
                kotlin.math.abs(a.volume - 1.0f) > 0.05f ||
                a.fadeInSec > 0 ||
                a.fadeOutSec > 0
        }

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
