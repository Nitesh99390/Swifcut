package com.swiftcut.editor.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.swiftcut.editor.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

class FastRenderEngine(private val context: Context) {

    private companion object {
        const val MB = 1024L * 1024L
        /** Headroom kept free on top of every size estimate. */
        const val SPACE_MARGIN_BYTES = 100L * MB
        /** AAC at 128 kbps, the bitrate every re-encode in this file uses. */
        const val AAC_128K_BYTES_PER_SEC = 16_000L
        /** 320 kbps: a safe upper bound when a provider doesn't report an audio file's size. */
        const val UNKNOWN_AUDIO_BYTES_PER_SEC = 40_000L
    }

    private val defaultLatinFontPath: String?
    private val defaultDevanagariFontPath: String?

    init {
        val fontDir = listOf("/system/fonts", "/system/font", "/product/fonts")
            .firstOrNull { File(it).isDirectory }
        if (fontDir != null) {
            runCatching { FFmpegKitConfig.setFontDirectory(context, fontDir, null) }
        }
        defaultLatinFontPath = findSystemFontFile(isDevanagari = false)
        defaultDevanagariFontPath = findSystemFontFile(isDevanagari = true)
    }

    sealed class RenderOutcome {
        data class Success(val outputPath: String, val contentUri: Uri?, val elapsedSec: Double) : RenderOutcome()
        data class Failure(val reason: String) : RenderOutcome()
        data object Cancelled : RenderOutcome()
    }

    suspend fun exportProject(
        visual: VisualClip?,
        audio: AudioClip?,
        bgm: BgmClip?,
        stickers: List<StickerOverlay>,
        textLayers: List<TextOverlay>,
        settings: ExportSettings,
        skipCleanup: Boolean = false,
        onProgress: (stage: String, percent: Int, speed: String) -> Unit
    ): RenderOutcome = withContext(Dispatchers.IO) {
        if (visual == null) {
            return@withContext RenderOutcome.Failure("Select an image or video first.")
        }

        if (!skipCleanup) cleanupOldCacheFiles()
        val freeMb = getAvailableCacheMb()
        if (freeMb in 0..150) {
            return@withContext RenderOutcome.Failure("Low storage: only ${freeMb}MB free. Free up space and retry.")
        }

        val startTime = System.currentTimeMillis()
        val safeName = settings.outputFileName.ifBlank { "SwiftCut_${System.currentTimeMillis()}" }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val fileName = "$safeName.${settings.container.ext}"

        val tempOutputFile = File(context.cacheDir, "swiftcut_export_$fileName")
        if (tempOutputFile.exists()) tempOutputFile.delete()

        val renderResult = when (visual.type) {
            VisualType.STATIC_IMAGE -> exportStaticImageWithBaseLoop(
                visual = visual,
                audio = audio,
                bgm = bgm,
                stickers = stickers,
                textLayers = textLayers,
                settings = settings,
                outputFile = tempOutputFile,
                onProgress = onProgress
            )

            VisualType.LOOP_VIDEO -> exportLoopVideoFast(
                visual = visual,
                audio = audio,
                bgm = bgm,
                stickers = stickers,
                textLayers = textLayers,
                settings = settings,
                outputFile = tempOutputFile,
                onProgress = onProgress
            )

            VisualType.STANDARD_VIDEO -> exportStandardVideoFast(
                visual = visual,
                audio = audio,
                settings = settings,
                outputFile = tempOutputFile,
                onProgress = onProgress
            )
        }

        if (renderResult !is RenderOutcome.Success) {
            tempOutputFile.delete()
            return@withContext renderResult
        }

        if (!tempOutputFile.exists() || tempOutputFile.length() == 0L) {
            return@withContext RenderOutcome.Failure("Export produced an empty file.")
        }

        onProgress("Saving to Movies/SwiftCut...", 97, "")
        val saved = saveToMediaStore(tempOutputFile, fileName, settings.container)
        tempOutputFile.delete()

        if (saved == null) {
            return@withContext RenderOutcome.Failure("Rendered OK, but failed to save to Gallery/Movies.")
        }

        RenderOutcome.Success(
            outputPath = saved.first,
            contentUri = saved.second,
            elapsedSec = (System.currentTimeMillis() - startTime) / 1000.0
        )
    }

    /**
     * Unified Canvas + Filter + Stickers/GIFs + Neon FX + Multi-Text filter_complex builder
     * shared by Static Image, Loop Video, and HD Thumbnail modes so preview matches export 1:1!
     */
    private fun buildUnifiedVisualFilterGraph(
        settings: ExportSettings,
        preparedStickers: List<Pair<StickerOverlay, String>>,
        textLayers: List<TextOverlay>,
        baseFps: Int,
        baseDurSec: Int,
        includeAnimatedNeonBar: Boolean
    ): Pair<String, String> {
        val w = settings.targetWidth
        val h = settings.targetHeight
        val fc = StringBuilder()

        if (settings.backgroundStyle == CanvasBackgroundStyle.BLUR) {
            fc.append("[0:v]format=yuv420p,split=2[bg][fg];")
            fc.append("[bg]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,boxblur=10:2[bgb];")
            fc.append("[fg]scale=$w:$h:force_original_aspect_ratio=decrease[fgs];")
            fc.append("[bgb][fgs]overlay=(W-w)/2:(H-h)/2[v0];")
        } else if (settings.backgroundStyle == CanvasBackgroundStyle.CROP_FILL) {
            fc.append("[0:v]format=yuv420p,scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h[v0];")
        } else {
            fc.append("[0:v]format=yuv420p,scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:black[v0];")
        }

        var currentTag = "[v0]"
        settings.colorFilter.ffmpegFilter?.let { cf ->
            fc.append("$currentTag$cf[vcol];")
            currentTag = "[vcol]"
        }

        preparedStickers.forEachIndexed { idx, (st, _) ->
            val inputIdx = idx + 1
            val targetStW = ((w * st.widthFraction).toInt().coerceAtLeast(32) / 2) * 2
            val alphaPart = if (st.opacity < 0.99f) {
                ",format=rgba,colorchannelmixer=aa=${String.format(Locale.US, "%.2f", st.opacity)}"
            } else ",format=rgba"
            val rotPart = if (abs(st.rotationDeg) > 1f) {
                val rad = String.format(Locale.US, "%.4f", Math.toRadians(st.rotationDeg.toDouble()))
                ",rotate=$rad:c=none:ow=rotw($rad):oh=roth($rad)"
            } else ""
            fc.append("[$inputIdx:v]scale=$targetStW:-2$alphaPart$rotPart[st$idx];")
            val xExpr = "(W*${String.format(Locale.US, "%.3f", st.normalizedX)}-w/2)"
            val yExpr = "(H*${String.format(Locale.US, "%.3f", st.normalizedY)}-h/2)"
            fc.append("$currentTag[st$idx]overlay=x=$xExpr:y=$yExpr:shortest=1[vst$idx];")
            currentTag = "[vst$idx]"
        }

        if (includeAnimatedNeonBar && settings.animatedNeonBar) {
            val barW = (((w * 0.28f).toInt().coerceAtLeast(120)) / 2) * 2
            fc.append("color=c=0x22D3EE@0.85:s=${barW}x8:r=$baseFps,format=rgba[nbar];")
            fc.append("$currentTag[nbar]overlay=x='(W-w)/2+(W*0.32)*sin(2*PI*t/$baseDurSec)':y=H-22:shortest=1[vbar];")
            currentTag = "[vbar]"
        }

        if (settings.neonFrameBorder) {
            fc.append("${currentTag}drawbox=x=12:y=12:w=iw-24:h=ih-24:color=0x22D3EE@0.75:t=5[vfrm];")
            currentTag = "[vfrm]"
        }

        val textFilters = textLayers.mapIndexedNotNull { idx, t -> buildDrawtextFilter(t, h, idx) }
        if (textFilters.isNotEmpty()) {
            fc.append("$currentTag${textFilters.joinToString(",")},format=yuv420p[vout]")
            currentTag = "[vout]"
        } else if (fc.endsWith(";")) {
            fc.deleteCharAt(fc.length - 1)
        }

        return Pair(fc.toString(), currentTag)
    }

    private suspend fun exportStaticImageWithBaseLoop(
        visual: VisualClip,
        audio: AudioClip?,
        bgm: BgmClip?,
        stickers: List<StickerOverlay>,
        textLayers: List<TextOverlay>,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        if (audio == null) {
            return RenderOutcome.Failure("Add an audio track to generate a long video from an image.")
        }

        val hasMotion = stickers.any { it.isAnimatedGif } || settings.animatedNeonBar
        val baseFps = if (hasMotion) 15 else 1
        val baseDurSec = if (hasMotion) 6 else 10

        onProgress(
            if (hasMotion) "Baking animated base loop (${baseFps}fps)..." else "Preparing 1-FPS base loop...",
            5,
            ""
        )

        val imagePath = normalizeImageToJpg(visual.uri, "swiftcut_cover_img.jpg")
            ?: return RenderOutcome.Failure("Could not decode image file. Try another image.")

        val preparedStickers = prepareStickersToCache(stickers, "swiftcut_st_")
        val baseClip = File(context.cacheDir, "swiftcut_base_loop.mp4")

        val inputs = StringBuilder("-loop 1 -framerate $baseFps -i \"$imagePath\" ")
        preparedStickers.forEach { (st, path) ->
            if (st.isAnimatedGif) inputs.append("-ignore_loop 0 -i \"$path\" ")
            else inputs.append("-loop 1 -framerate $baseFps -i \"$path\" ")
        }

        val (fc, outTag) = buildUnifiedVisualFilterGraph(
            settings = settings,
            preparedStickers = preparedStickers,
            textLayers = textLayers,
            baseFps = baseFps,
            baseDurSec = baseDurSec,
            includeAnimatedNeonBar = true
        )

        val tuneArg = if (hasMotion) "" else "-tune stillimage"
        val step1Cmd = "-y $inputs -t $baseDurSec " +
            "-filter_complex \"$fc\" -map \"$outTag\" " +
            "-c:v libx264 $tuneArg -preset ultrafast -r $baseFps -g ${baseFps * 2} -pix_fmt yuv420p -an \"${baseClip.absolutePath}\""

        val step1Res = runFfmpegWithFallback(step1Cmd, totalDurationMs = baseDurSec * 1000L) { pct, spd ->
            onProgress(
                if (hasMotion) "Baking animated base loop..." else "Encoding 1-FPS base loop...",
                5 + (pct * 0.20).toInt(),
                spd
            )
        }
        if (step1Res !is RenderOutcome.Success) return step1Res

        val res = muxVideoWithAudioStudio(
            loopVideoPath = baseClip.absolutePath,
            loopBytes = baseClip.length(),
            loopDurationMs = baseDurSec * 1000L,
            audio = audio,
            bgm = bgm,
            settings = settings,
            outputFile = outputFile,
            progressOffset = 25,
            progressSpan = 70,
            onProgress = onProgress
        )

        baseClip.delete()
        return res
    }

    private suspend fun exportLoopVideoFast(
        visual: VisualClip,
        audio: AudioClip?,
        bgm: BgmClip?,
        stickers: List<StickerOverlay>,
        textLayers: List<TextOverlay>,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        if (audio == null) {
            return RenderOutcome.Failure("Add an audio track to loop the video against.")
        }

        val videoInput = resolveDirectSafPath(visual.uri)
            ?: return RenderOutcome.Failure("Could not access loop video.")

        var loopSourcePath = videoInput
        var tempPreparedLoop: File? = null

        val activeTexts = textLayers.filter { it.text.isNotBlank() }
        val needsBake = stickers.isNotEmpty() ||
            activeTexts.isNotEmpty() ||
            settings.colorFilter != ColorFilterPreset.NONE ||
            settings.animatedNeonBar ||
            settings.neonFrameBorder ||
            settings.backgroundStyle == CanvasBackgroundStyle.BLUR

        if (needsBake) {
            onProgress("Baking effects onto short loop...", 10, "")
            val prepared = File(context.cacheDir, "swiftcut_prepared_loop.mp4")
            val preparedStickers = prepareStickersToCache(stickers, "swiftcut_vst_")
            val loopDurSec = ((visual.durationMs / 1000L).toInt()).coerceIn(2, 60)

            val inputs = StringBuilder("-i \"$videoInput\" ")
            preparedStickers.forEach { (st, path) ->
                if (st.isAnimatedGif) inputs.append("-ignore_loop 0 -i \"$path\" ")
                // FIX: Always add -loop 1 for static PNG stickers so overlay shortest=1 never truncates to 1 frame!
                else inputs.append("-loop 1 -framerate 30 -i \"$path\" ")
            }

            val (fc, outTag) = buildUnifiedVisualFilterGraph(
                settings = settings,
                preparedStickers = preparedStickers,
                textLayers = textLayers,
                baseFps = 30,
                baseDurSec = loopDurSec,
                includeAnimatedNeonBar = true
            )

            val bakeCmd = "-y $inputs -filter_complex \"$fc\" -map \"$outTag\" " +
                "-c:v h264_mediacodec -b:v 4M -pix_fmt yuv420p -an \"${prepared.absolutePath}\""

            val bakeRes = runFfmpegWithFallback(bakeCmd, totalDurationMs = visual.durationMs.coerceAtLeast(1000L)) { pct, spd ->
                onProgress("Baking effects onto short loop...", 10 + (pct * 0.25).toInt(), spd)
            }
            if (bakeRes !is RenderOutcome.Success) return bakeRes
            loopSourcePath = prepared.absolutePath
            tempPreparedLoop = prepared
        }

        val res = muxVideoWithAudioStudio(
            loopVideoPath = loopSourcePath,
            loopBytes = tempPreparedLoop?.length() ?: querySizeBytes(visual.uri),
            // The baked loop is a local file, so read its real length. The original can't be probed
            // here: its saf: URL can only be opened once, by the mux itself.
            loopDurationMs = tempPreparedLoop?.let { probeDurationMs(it.absolutePath) } ?: visual.durationMs,
            audio = audio,
            bgm = bgm,
            settings = settings,
            outputFile = outputFile,
            progressOffset = 35,
            progressSpan = 60,
            onProgress = onProgress
        )

        tempPreparedLoop?.delete()
        return res
    }

    /**
     * The muxed video is about (loop size x number of loops) + audio, and for a moment it exists twice
     * while it is copied into Movies/SwiftCut. A 10-hour export from a still image is several GB, so
     * check for that room before muxing rather than failing part-way with an FFmpeg disk error.
     */
    private fun checkSpaceForMux(
        loopBytes: Long,
        loopDurationMs: Long,
        audio: AudioClip,
        bgm: BgmClip?,
        container: OutputContainer
    ): RenderOutcome.Failure? {
        // 1000 ms is the editor's fallback when a video's length couldn't be read; estimating from it
        // would wildly overstate the size, so skip the check rather than block a working export.
        if (loopBytes <= 0L || loopDurationMs <= 1000L) return null
        val targetDurMs = (audio.trimEndMs - audio.trimStartMs).coerceAtLeast(1000L)
        val videoBytes = (loopBytes.toDouble() * targetDurMs / loopDurationMs).toLong()
        val reencodesAudio = needsAudioFx(audio, bgm) || resolveAudioCodecArg(audio, container) != "-c:a copy"
        val sourceAudioBytes = querySizeBytes(audio.uri)
        val audioBytes = if (!reencodesAudio && sourceAudioBytes > 0L && audio.durationMs > 0L) {
            (sourceAudioBytes.toDouble() * targetDurMs / audio.durationMs).toLong()
        } else {
            (targetDurMs / 1000L) * AAC_128K_BYTES_PER_SEC
        }
        return checkFreeSpace(2 * (videoBytes + audioBytes) + SPACE_MARGIN_BYTES, "save this video")
    }

    private fun needsAudioFx(audio: AudioClip, bgm: BgmClip?): Boolean =
        bgm != null || abs(audio.volume - 1.0f) > 0.05f || audio.fadeInSec > 0 || audio.fadeOutSec > 0

    private suspend fun muxVideoWithAudioStudio(
        loopVideoPath: String,
        loopBytes: Long,
        loopDurationMs: Long,
        audio: AudioClip,
        bgm: BgmClip?,
        settings: ExportSettings,
        outputFile: File,
        progressOffset: Int,
        progressSpan: Int,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        checkSpaceForMux(loopBytes, loopDurationMs, audio, bgm, settings.container)?.let { return it }

        val safAudio = resolveDirectSafPath(audio.uri)
            ?: return RenderOutcome.Failure("Could not access audio file.")

        // Cache BGM locally (small music file) so -stream_loop -1 never fails on OEM saf: providers
        var cachedBgmPath: String? = null
        if (bgm != null) {
            val bgmExt = bgm.displayName.substringAfterLast('.', "mp3").take(5)
            cachedBgmPath = copyFileToCache(bgm.uri, "swiftcut_bgm_buf.$bgmExt")
                ?: resolveDirectSafPath(bgm.uri)
        }

        val primaryResult = executeMuxCommand(
            loopVideoPath = loopVideoPath,
            audioPath = safAudio,
            bgmPath = cachedBgmPath,
            audio = audio,
            bgm = bgm,
            settings = settings,
            outputFile = outputFile,
            progressOffset = progressOffset,
            progressSpan = progressSpan,
            onProgress = onProgress
        )

        val finalResult = if (primaryResult is RenderOutcome.Failure && safAudio.startsWith("saf:")) {
            onProgress("Retrying via local cache buffer...", progressOffset, "")
            val ext = audio.displayName.substringAfterLast('.', "m4a").take(5)
            val cachedAudio = copyFileToCache(audio.uri, "swiftcut_audio_buf.$ext")
            if (cachedAudio != null) {
                val retryRes = executeMuxCommand(
                    loopVideoPath = loopVideoPath,
                    audioPath = cachedAudio,
                    bgmPath = cachedBgmPath,
                    audio = audio,
                    bgm = bgm,
                    settings = settings,
                    outputFile = outputFile,
                    progressOffset = progressOffset,
                    progressSpan = progressSpan,
                    onProgress = onProgress
                )
                File(cachedAudio).delete()
                retryRes
            } else primaryResult
        } else primaryResult

        if (cachedBgmPath != null && !cachedBgmPath.startsWith("saf:")) {
            runCatching { File(cachedBgmPath).delete() }
        }
        return finalResult
    }

    private suspend fun executeMuxCommand(
        loopVideoPath: String,
        audioPath: String,
        bgmPath: String?,
        audio: AudioClip,
        bgm: BgmClip?,
        settings: ExportSettings,
        outputFile: File,
        progressOffset: Int,
        progressSpan: Int,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        val targetDurMs = (audio.trimEndMs - audio.trimStartMs).coerceAtLeast(1000L)
        val targetDurSec = targetDurMs / 1000.0
        val trimArgs = buildAudioTrimArgs(audio)
        val movFlags = if (settings.container == OutputContainer.MP4) "-movflags +faststart" else ""
        val needsAudioFx = needsAudioFx(audio, bgm)

        val cmd = if (!needsAudioFx) {
            val audioCodecArg = resolveAudioCodecArg(audio, settings.container)
            "-y -stream_loop -1 -i \"$loopVideoPath\" $trimArgs -i \"$audioPath\" " +
                "-map 0:v:0 -map 1:a:0 -c:v copy $audioCodecArg -shortest $movFlags \"${outputFile.absolutePath}\""
        } else {
            val mainChain = mutableListOf<String>()
            if (abs(audio.volume - 1.0f) > 0.05f) {
                mainChain.add("volume=${String.format(Locale.US, "%.2f", audio.volume)}")
            }
            if (audio.fadeInSec > 0) {
                mainChain.add("afade=t=in:st=0:d=${audio.fadeInSec}")
            }
            if (audio.fadeOutSec > 0 && targetDurSec > audio.fadeOutSec + 1.0) {
                val fadeOutStart = String.format(Locale.US, "%.2f", targetDurSec - audio.fadeOutSec)
                mainChain.add("afade=t=out:st=$fadeOutStart:d=${audio.fadeOutSec}")
            }
            val mainFilter = if (mainChain.isEmpty()) "anull" else mainChain.joinToString(",")

            if (bgm != null && !bgmPath.isNullOrBlank()) {
                val bgmVol = String.format(Locale.US, "%.2f", bgm.volume)
                // FIX: normalize=0 prevents amix from halving (-6dB) the main audiobook voice!
                val afc = "[1:a]$mainFilter[a1];[2:a]volume=$bgmVol[a2];[a1][a2]amix=inputs=2:duration=first:dropout_transition=2:normalize=0[aout]"
                "-y -stream_loop -1 -i \"$loopVideoPath\" $trimArgs -i \"$audioPath\" -stream_loop -1 -i \"$bgmPath\" " +
                    "-filter_complex \"$afc\" -map 0:v:0 -map \"[aout]\" -c:v copy -c:a aac -b:a 128k -shortest $movFlags \"${outputFile.absolutePath}\""
            } else {
                "-y -stream_loop -1 -i \"$loopVideoPath\" $trimArgs -i \"$audioPath\" " +
                    "-map 0:v:0 -map 1:a:0 -c:v copy -af \"$mainFilter\" -c:a aac -b:a 128k -shortest $movFlags \"${outputFile.absolutePath}\""
            }
        }

        val label = if (needsAudioFx) "Mixing Audio Studio + Stream-Copy Video..." else "Instant Stream-Copy Muxing..."
        return runFfmpegAsync(cmd, totalDurationMs = targetDurMs) { pct, spd ->
            onProgress(label, progressOffset + ((pct * progressSpan) / 100), spd)
        }
    }

    private suspend fun exportStandardVideoFast(
        visual: VisualClip,
        audio: AudioClip?,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        val videoInput = resolveDirectSafPath(visual.uri)
            ?: return RenderOutcome.Failure("Could not access video file.")

        val startSec = String.format(Locale.US, "%.3f", visual.trimStartMs / 1000.0)
        val durSec = String.format(Locale.US, "%.3f", (visual.trimEndMs - visual.trimStartMs).coerceAtLeast(500L) / 1000.0)
        val movFlags = if (settings.container == OutputContainer.MP4) "-movflags +faststart" else ""

        val cmd = if (audio != null) {
            val audioInput = resolveDirectSafPath(audio.uri)
                ?: return RenderOutcome.Failure("Could not access audio file.")
            val audioCodecArg = resolveAudioCodecArg(audio, settings.container)
            // With an audio track loaded, the editor's trim handles trim the audio (see
            // EditorViewModel.updateTrimRange), so that trim has to be applied here too.
            val audioTrimArgs = buildAudioTrimArgs(audio)
            "-y -ss $startSec -t $durSec -i \"$videoInput\" $audioTrimArgs -i \"$audioInput\" " +
                "-map 0:v:0 -map 1:a:0 -c:v copy $audioCodecArg -shortest $movFlags \"${outputFile.absolutePath}\""
        } else {
            "-y -ss $startSec -t $durSec -i \"$videoInput\" -c copy $movFlags \"${outputFile.absolutePath}\""
        }

        return runFfmpegAsync(cmd, totalDurationMs = (visual.trimEndMs - visual.trimStartMs).coerceAtLeast(1000L)) { pct, spd ->
            onProgress("Lossless Stream Copy...", (pct * 0.95).toInt(), spd)
        }
    }

    suspend fun exportThumbnail(
        visual: VisualClip?,
        stickers: List<StickerOverlay>,
        textLayers: List<TextOverlay>,
        settings: ExportSettings
    ): RenderOutcome = withContext(Dispatchers.IO) {
        if (visual == null) return@withContext RenderOutcome.Failure("Add a cover image first.")
        val startTime = System.currentTimeMillis()
        val imagePath = normalizeImageToJpg(visual.uri, "swiftcut_thumb_src.jpg")
            ?: return@withContext RenderOutcome.Failure("Could not decode image.")

        val preparedStickers = prepareStickersToCache(stickers, "swiftcut_tst_")
        val inputs = StringBuilder("-i \"$imagePath\" ")
        preparedStickers.forEach { (_, path) -> inputs.append("-i \"$path\" ") }

        val (fc, outTag) = buildUnifiedVisualFilterGraph(
            settings = settings,
            preparedStickers = preparedStickers,
            textLayers = textLayers,
            baseFps = 1,
            baseDurSec = 1,
            includeAnimatedNeonBar = false
        )

        val safeName = settings.outputFileName.ifBlank { "SwiftCut_Thumb_${System.currentTimeMillis()}" }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_") + "_thumb.jpg"
        val tempThumb = File(context.cacheDir, "swiftcut_thumb_out.jpg")
        if (tempThumb.exists()) tempThumb.delete()

        val cmd = "-y $inputs -filter_complex \"$fc\" -map \"$outTag\" -frames:v 1 -q:v 2 \"${tempThumb.absolutePath}\""
        val res = runFfmpegAsync(cmd, totalDurationMs = 1000L) { _, _ -> }
        if (res !is RenderOutcome.Success || !tempThumb.exists()) {
            return@withContext if (res is RenderOutcome.Failure) res else RenderOutcome.Failure("Thumbnail export failed.")
        }

        val saved = saveImageToMediaStore(tempThumb, safeName)
        tempThumb.delete()
        if (saved == null) return@withContext RenderOutcome.Failure("Could not save thumbnail to Pictures/SwiftCut.")
        RenderOutcome.Success(saved.first, saved.second, (System.currentTimeMillis() - startTime) / 1000.0)
    }

    /**
     * Multi-Chapter Audio Joiner -> Single 10-Hour Video.
     *
     * Chapters are copied to the cache, then joined one of two ways:
     * - Lossless: when every chapter is AAC in the same container with the same profile, sample rate
     *   and channels (checked with FFprobe), the concat demuxer stream-copies them.
     * - Re-encode: otherwise (MP3 + M4A, 44.1 kHz + 48 kHz, mono + stereo...) the concat *filter*
     *   decodes each chapter with its own decoder, converts all of them to one format and encodes a
     *   single AAC track. The concat demuxer can't be used here: it decodes every chapter with the
     *   first chapter's decoder, so FFmpeg "succeeds" while later chapters are dropped or turned to noise.
     *
     * Temp files use a `chapters_` prefix so the `swiftcut_` cleanup in [exportProject] (called with
     * `skipCleanup = true`) never deletes the merged track before it is muxed. They are always removed
     * when this returns, and leftovers from a run that was killed are removed at the next start.
     */
    suspend fun exportMergedChapters(
        visual: VisualClip?,
        chapters: List<BatchAudioItem>,
        bgm: BgmClip?,
        stickers: List<StickerOverlay>,
        textLayers: List<TextOverlay>,
        settings: ExportSettings,
        onProgress: (stage: String, percent: Int, speed: String) -> Unit
    ): RenderOutcome = withContext(Dispatchers.IO) {
        if (visual == null) return@withContext RenderOutcome.Failure("Select a cover Image or Loop Video first.")
        if (chapters.isEmpty()) return@withContext RenderOutcome.Failure("Add at least 1 audio chapter.")

        cleanupOldCacheFiles()
        cleanupChapterCacheFiles()

        val totalDurMs = chapters.sumOf { it.durationMs }.coerceAtLeast(1000L)

        // The chapter copies and the merged track sit in the cache together, so check room for both first.
        val chapterBytes = chapters.sumOf { ch ->
            querySizeBytes(ch.uri).takeIf { it > 0L } ?: ((ch.durationMs / 1000L) * UNKNOWN_AUDIO_BYTES_PER_SEC)
        }
        val mergedBytesEstimate = maxOf(chapterBytes, (totalDurMs / 1000L) * AAC_128K_BYTES_PER_SEC)
        checkFreeSpace(chapterBytes + mergedBytesEstimate + SPACE_MARGIN_BYTES, "join these chapters")
            ?.let { return@withContext it }

        val listFile = File(context.cacheDir, "chapters_concat_list.txt")
        val mergedAudio = File(context.cacheDir, "chapters_merged_master.m4a")
        val tempPaths = mutableListOf<String>()

        try {
            chapters.forEachIndexed { idx, ch ->
                ensureActive()
                onProgress("Reading chapter ${idx + 1} / ${chapters.size}...", 1 + (idx * 8) / chapters.size, "")
                val ext = ch.displayName.substringAfterLast('.', "m4a")
                    .filter { it.isLetterOrDigit() }.take(5).ifBlank { "m4a" }
                val copied = copyFileToCache(ch.uri, "chapters_part_${idx}.$ext")
                    ?: return@withContext RenderOutcome.Failure("Could not read chapter: ${ch.displayName}")
                tempPaths.add(copied)
            }

            ensureActive()
            onProgress("Checking chapter formats...", 9, "")
            var concatRes: RenderOutcome = RenderOutcome.Failure("Chapters need re-encoding.")
            if (canJoinWithoutReencode(tempPaths)) {
                listFile.writeText(tempPaths.joinToString("") { "file '${it.replace("'", "'\\''")}'\n" })
                concatRes = runFfmpegAsync(
                    "-y -f concat -safe 0 -i \"${listFile.absolutePath}\" -map 0:a:0 -c:a copy \"${mergedAudio.absolutePath}\"",
                    totalDurationMs = totalDurMs
                ) { pct, spd -> onProgress("Joining chapters (lossless)...", 10 + (pct * 0.20).toInt(), spd) }
            }
            if (concatRes is RenderOutcome.Cancelled) return@withContext concatRes

            if (concatRes !is RenderOutcome.Success) {
                concatRes = runFfmpegAsync(
                    buildChapterConcatFilterCommand(tempPaths, mergedAudio),
                    totalDurationMs = totalDurMs
                ) { pct, spd -> onProgress("Joining chapters (AAC)...", 10 + (pct * 0.20).toInt(), spd) }
            }

            // Free the chapter copies before the long export starts.
            tempPaths.forEach { runCatching { File(it).delete() } }
            listFile.delete()
            if (concatRes !is RenderOutcome.Success) return@withContext concatRes
            if (!mergedAudio.exists() || mergedAudio.length() == 0L) {
                return@withContext RenderOutcome.Failure("Joining chapters produced an empty audio file.")
            }

            // Use the real length of the joined track; per-chapter durations can be missing or rounded.
            val mergedDurMs = probeDurationMs(mergedAudio.absolutePath) ?: totalDurMs
            val mergedAudioClip = AudioClip(
                uri = Uri.fromFile(mergedAudio),
                displayName = "${settings.outputFileName}.m4a",
                mimeType = "audio/mp4",
                durationMs = mergedDurMs,
                trimStartMs = 0L,
                trimEndMs = mergedDurMs
            )

            exportProject(
                visual = visual,
                audio = mergedAudioClip,
                bgm = bgm,
                stickers = stickers,
                textLayers = textLayers,
                settings = settings,
                skipCleanup = true,
                onProgress = { stage, pct, spd ->
                    onProgress(stage, 30 + (pct * 0.70).toInt(), spd)
                }
            )
        } finally {
            tempPaths.forEach { runCatching { File(it).delete() } }
            listFile.delete()
            mergedAudio.delete()
        }
    }

    /**
     * True only when every file is AAC in the same container with the same profile, sample rate and
     * channels. Anything else must be re-encoded: stream-copying mismatched AAC "succeeds" but the
     * later chapters play at the wrong speed or as noise.
     */
    private fun canJoinWithoutReencode(paths: List<String>): Boolean {
        var firstSignature: String? = null
        for (path in paths) {
            val info = runCatching { FFprobeKit.getMediaInformation(path)?.mediaInformation }.getOrNull()
                ?: return false
            val audio = info.streams?.firstOrNull { it.type == "audio" } ?: return false
            if (!audio.codec.equals("aac", ignoreCase = true)) return false
            val signature = listOf(
                info.format,
                audio.getStringProperty("profile"),
                audio.sampleRate,
                audio.channelLayout,
                audio.getNumberProperty("channels")
            ).joinToString("|")
            if (firstSignature == null) firstSignature = signature
            else if (signature != firstSignature) return false
        }
        return true
    }

    /**
     * Joins chapters with the concat filter. Each chapter's first audio stream (cover art is ignored)
     * is converted to 44.1 kHz stereo before joining, so mixed formats and sample rates work.
     */
    private fun buildChapterConcatFilterCommand(paths: List<String>, output: File): String {
        val inputs = paths.joinToString(" ") { "-i \"$it\"" }
        val fc = StringBuilder()
        paths.indices.forEach { i ->
            fc.append("[$i:a:0]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[c$i];")
        }
        paths.indices.forEach { i -> fc.append("[c$i]") }
        fc.append("concat=n=${paths.size}:v=0:a=1[aout]")
        return "-y $inputs -filter_complex \"$fc\" -map \"[aout]\" -c:a aac -b:a 128k \"${output.absolutePath}\""
    }

    private fun probeDurationMs(path: String): Long? {
        val seconds = runCatching {
            FFprobeKit.getMediaInformation(path)?.mediaInformation?.duration?.toDoubleOrNull()
        }.getOrNull() ?: return null
        return (seconds * 1000.0).toLong().takeIf { it > 0L }
    }

    private fun prepareStickersToCache(stickers: List<StickerOverlay>, prefix: String): List<Pair<StickerOverlay, String>> {
        return stickers.mapIndexedNotNull { idx, st ->
            val path = if (st.isAnimatedGif) {
                copyFileToCache(st.uri, "${prefix}${idx}.gif")
            } else {
                normalizeStickerToPng(st.uri, "${prefix}${idx}.png")
                    ?: copyFileToCache(st.uri, "${prefix}${idx}.png")
            }
            if (path != null) Pair(st, path) else null
        }
    }

    private suspend fun runFfmpegWithFallback(
        command: String,
        totalDurationMs: Long,
        onProgress: (Int, String) -> Unit
    ): RenderOutcome {
        val primary = runFfmpegAsync(command, totalDurationMs, onProgress)
        if (primary is RenderOutcome.Failure && command.contains("h264_mediacodec")) {
            val swCmd = command
                .replace("-c:v h264_mediacodec -b:v 4M", "-c:v libx264 -preset ultrafast -crf 23")
                .replace("h264_mediacodec", "libx264 -preset ultrafast")
            return runFfmpegAsync(swCmd, totalDurationMs, onProgress)
        }
        return primary
    }

    private fun findSystemFontFile(isDevanagari: Boolean): String? {
        val preferred = if (isDevanagari) {
            listOf(
                "/system/fonts/NotoSansDevanagari-Bold.ttf",
                "/system/fonts/NotoSansDevanagari-Regular.ttf",
                "/system/fonts/NotoSansDevanagariUI-Bold.ttf",
                "/system/fonts/NotoSansDevanagariUI-Regular.ttf",
                "/system/fonts/NotoSansDevanagari-VF.ttf"
            )
        } else {
            listOf(
                "/system/fonts/Roboto-Bold.ttf",
                "/system/fonts/Roboto-Regular.ttf",
                "/system/fonts/NotoSans-Bold.ttf",
                "/system/fonts/NotoSans-Regular.ttf",
                "/system/fonts/DroidSans-Bold.ttf",
                "/system/fonts/DroidSans.ttf",
                "/product/fonts/Roboto-Regular.ttf"
            )
        }
        preferred.firstOrNull { File(it).exists() }?.let { return it }
        if (isDevanagari) return null
        return File("/system/fonts").listFiles()
            ?.firstOrNull { it.isFile && it.name.endsWith(".ttf", ignoreCase = true) }
            ?.absolutePath
    }

    private fun containsDevanagari(text: String): Boolean {
        return text.any { ch -> ch in '\u0900'..'\u097F' }
    }

    private fun normalizeImageToJpg(uri: Uri, targetName: String): String? {
        return try {
            val bitmap = decodeBitmapSafe(uri, maxDim = 2160) ?: return copyFileToCache(uri, targetName)
            val out = File(context.cacheDir, targetName)
            FileOutputStream(out).use { fos -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos) }
            bitmap.recycle()
            out.absolutePath
        } catch (_: Throwable) {
            copyFileToCache(uri, targetName)
        }
    }

    private fun normalizeStickerToPng(uri: Uri, targetName: String): String? {
        return try {
            val bitmap = decodeBitmapSafe(uri, maxDim = 1080) ?: return null
            val out = File(context.cacheDir, targetName)
            FileOutputStream(out).use { fos -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos) }
            bitmap.recycle()
            out.absolutePath
        } catch (_: Throwable) { null }
    }

    private fun decodeBitmapSafe(uri: Uri, maxDim: Int): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                if (w > maxDim || h > maxDim) {
                    val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
                    decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                }
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }
    }

    private fun saveToMediaStore(sourceFile: File, fileName: String, container: OutputContainer): Pair<String, Uri?>? {
        val mimeType = if (container == OutputContainer.MKV) "video/x-matroska" else "video/mp4"
        var pendingUri: Uri? = null
        var legacyDest: File? = null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SwiftCut")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                pendingUri = uri
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out, bufferSize = 1024 * 256) }
                } ?: throw java.io.IOException("Could not open $uri for writing")
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                pendingUri = null
                Pair("Movies/SwiftCut/$fileName", uri)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "SwiftCut").apply { mkdirs() }
                val dest = File(dir, fileName)
                legacyDest = dest
                sourceFile.copyTo(dest, overwrite = true)
                legacyDest = null
                Pair(dest.absolutePath, Uri.fromFile(dest))
            }
        } catch (_: Exception) {
            // Don't leave a half-written, hidden "pending" video behind in Movies/SwiftCut.
            pendingUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            legacyDest?.let { runCatching { it.delete() } }
            null
        }
    }

    private fun saveImageToMediaStore(sourceFile: File, fileName: String): Pair<String, Uri?>? {
        var pendingUri: Uri? = null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SwiftCut")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                pendingUri = uri
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                } ?: throw java.io.IOException("Could not open $uri for writing")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                pendingUri = null
                Pair("Pictures/SwiftCut/$fileName", uri)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SwiftCut").apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Pair(dest.absolutePath, Uri.fromFile(dest))
            }
        } catch (_: Exception) {
            pendingUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            null
        }
    }

    private fun cleanupOldCacheFiles() {
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("swiftcut_")) file.delete()
            }
        }
    }

    /** Removes Chapter Joiner temp files left behind when the app was killed mid-join. */
    private fun cleanupChapterCacheFiles() {
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("chapters_")) file.delete()
            }
        }
    }

    private fun getAvailableCacheBytes(): Long {
        return try {
            StatFs(context.cacheDir.absolutePath).availableBytes
        } catch (_: Exception) { -1L }
    }

    private fun getAvailableCacheMb(): Long {
        val bytes = getAvailableCacheBytes()
        return if (bytes < 0L) -1L else bytes / MB
    }

    /** Returns a Failure with a readable message when there is less free storage than [requiredBytes]. */
    private fun checkFreeSpace(requiredBytes: Long, action: String): RenderOutcome.Failure? {
        val freeBytes = getAvailableCacheBytes()
        if (freeBytes < 0L || freeBytes >= requiredBytes) return null
        return RenderOutcome.Failure(
            "Not enough storage to $action: needs about ${formatSize(requiredBytes)}, " +
                "only ${formatSize(freeBytes)} free. Free up space and retry."
        )
    }

    private fun formatSize(bytes: Long): String {
        return if (bytes >= 1024L * MB) String.format(Locale.US, "%.1f GB", bytes / (1024.0 * MB))
        else "${bytes / MB} MB"
    }

    /** Size of the file behind [uri] in bytes, or -1 when the provider doesn't say. */
    private fun querySizeBytes(uri: Uri): Long {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it) }?.takeIf { it.exists() }?.length() ?: -1L
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun buildDrawtextFilter(textOverlay: TextOverlay, targetHeight: Int, index: Int): String? {
        if (textOverlay.text.isBlank()) return null
        val fontPath = when {
            !textOverlay.customFontPath.isNullOrBlank() && File(textOverlay.customFontPath).exists() -> textOverlay.customFontPath
            containsDevanagari(textOverlay.text) && defaultDevanagariFontPath != null -> defaultDevanagariFontPath
            defaultLatinFontPath != null -> defaultLatinFontPath
            else -> null
        }
        val scaledFontPx = (textOverlay.fontSizeSp * (targetHeight / 1080f)).toInt().coerceAtLeast(16)
        // Write text to UTF-8 textfile so quotes, %, :, brackets, and Hindi/Devanagari NEVER break FFmpeg syntax
        val textFile = File(context.cacheDir, "swiftcut_txt_${index}.txt")
        textFile.writeText(textOverlay.text, Charsets.UTF_8)
        val xExpr = "(w*${String.format(Locale.US, "%.3f", textOverlay.normalizedX)}-text_w/2)"
        val yExpr = "(h*${String.format(Locale.US, "%.3f", textOverlay.normalizedY)}-text_h/2)"
        val boxPart = if (textOverlay.showBackgroundPill) ":box=1:boxcolor=black@0.55:boxborderw=14" else ""
        val fontPart = if (fontPath != null) ":fontfile='$fontPath'" else ""
        return "drawtext=textfile='${textFile.absolutePath}':expansion=none$fontPart:fontcolor=${textOverlay.colorHex}:fontsize=$scaledFontPx:x=$xExpr:y=$yExpr$boxPart"
    }

    private fun resolveAudioCodecArg(audio: AudioClip, container: OutputContainer): String {
        val mime = audio.mimeType.lowercase(Locale.US)
        val isMp4SafeAudio = mime.contains("mp4") || mime.contains("aac") || mime.contains("m4a")
        return when {
            container == OutputContainer.MKV -> "-c:a copy"
            isMp4SafeAudio -> "-c:a copy"
            else -> "-c:a aac -b:a 128k"
        }
    }

    private fun buildAudioTrimArgs(audio: AudioClip): String {
        val sb = StringBuilder()
        if (audio.trimStartMs > 0L) {
            sb.append("-ss ").append(String.format(Locale.US, "%.3f", audio.trimStartMs / 1000.0)).append(" ")
        }
        if (audio.trimEndMs > audio.trimStartMs && audio.trimEndMs < audio.durationMs) {
            val dur = (audio.trimEndMs - audio.trimStartMs) / 1000.0
            sb.append("-t ").append(String.format(Locale.US, "%.3f", dur))
        }
        return sb.toString().trim()
    }

    private fun resolveDirectSafPath(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        return try {
            FFmpegKitConfig.getSafParameterForRead(context, uri)
        } catch (_: Exception) { null }
    }

    /**
     * Copies [uri] into the cache. Returns null (and leaves no partial file) when the source can't be
     * opened or the copy fails, e.g. on a full disk, so callers never get a path to a missing,
     * truncated or stale file.
     */
    private fun copyFileToCache(uri: Uri, targetName: String): String? {
        val out = File(context.cacheDir, targetName)
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: run {
                out.delete()
                return null
            }
            input.use { src -> out.outputStream().use { src.copyTo(it, bufferSize = 1024 * 256) } }
            out.absolutePath
        } catch (_: Exception) {
            out.delete()
            null
        }
    }

    private fun escapeDrawtext(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace(":", "\\:")
            .replace("'", "\\'")
            .replace("\"", "\\\"")
            .replace("%", "%%")
    }

    private suspend fun runFfmpegAsync(
        command: String,
        totalDurationMs: Long,
        onProgress: (Int, String) -> Unit
    ): RenderOutcome = suspendCancellableCoroutine { cont ->
        val session = FFmpegKit.executeAsync(
            command,
            { completedSession ->
                val rc = completedSession.returnCode
                if (cont.isActive) {
                    when {
                        ReturnCode.isSuccess(rc) -> cont.resume(RenderOutcome.Success("", null, 0.0))
                        ReturnCode.isCancel(rc) -> cont.resume(RenderOutcome.Cancelled)
                        else -> cont.resume(
                            RenderOutcome.Failure(
                                completedSession.failStackTrace ?: completedSession.output?.takeLast(450) ?: "FFmpeg failed ($rc)"
                            )
                        )
                    }
                }
            },
            { },
            { stats ->
                val timeMs = stats.time.toLong()
                val pct = if (totalDurationMs > 0L) ((timeMs * 100) / totalDurationMs).toInt().coerceIn(0, 99) else 0
                val speed = if (stats.speed > 0f) String.format(Locale.US, "%.1fx", stats.speed) else ""
                onProgress(pct, speed)
            }
        )
        cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
    }

    fun cancelAll() {
        FFmpegKit.cancel()
    }
}
