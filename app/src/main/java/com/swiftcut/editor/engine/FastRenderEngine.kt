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
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.swiftcut.editor.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

class FastRenderEngine(private val context: Context) {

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

    private suspend fun muxVideoWithAudioStudio(
        loopVideoPath: String,
        audio: AudioClip,
        bgm: BgmClip?,
        settings: ExportSettings,
        outputFile: File,
        progressOffset: Int,
        progressSpan: Int,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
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
        val needsAudioFx = bgm != null || abs(audio.volume - 1.0f) > 0.05f || audio.fadeInSec > 0 || audio.fadeOutSec > 0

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
            "-y -ss $startSec -t $durSec -i \"$videoInput\" -i \"$audioInput\" " +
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
     * Multi-Chapter Audio Joiner -> Single 10-Hour Video!
     * FIX: Uses non-`swiftcut_` prefix + `skipCleanup = true` so merged audio is NEVER deleted before muxing!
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
        onProgress("Joining ${chapters.size} audio chapters...", 5, "")

        val listFile = File(context.cacheDir, "chapters_concat_list.txt")
        val tempPaths = mutableListOf<String>()
        val listContent = StringBuilder()

        chapters.forEachIndexed { idx, ch ->
            val ext = ch.displayName.substringAfterLast('.', "m4a").take(5)
            val copied = copyFileToCache(ch.uri, "chapters_part_${idx}.$ext")
                ?: return@withContext RenderOutcome.Failure("Could not read chapter: ${ch.displayName}")
            tempPaths.add(copied)
            listContent.append("file '${copied.replace("'", "'\\''")}'\n")
        }
        listFile.writeText(listContent.toString())

        val totalDurMs = chapters.sumOf { it.durationMs }.coerceAtLeast(1000L)
        val allAacOrM4a = chapters.all {
            val m = it.mimeType.lowercase(Locale.US)
            m.contains("mp4") || m.contains("aac") || m.contains("m4a") || it.displayName.endsWith(".m4a", true)
        }
        val mergedAudio = File(context.cacheDir, "chapters_merged_master.m4a")
        if (mergedAudio.exists()) mergedAudio.delete()

        // Use lossless -c copy ONLY when all inputs are AAC/M4A (prevents MP3-in-MP4 issues); otherwise fast AAC concat
        var concatRes: RenderOutcome = if (allAacOrM4a) {
            runFfmpegAsync(
                "-y -f concat -safe 0 -i \"${listFile.absolutePath}\" -c copy \"${mergedAudio.absolutePath}\"",
                totalDurationMs = totalDurMs
            ) { pct, spd -> onProgress("Joining chapters (lossless)...", 5 + (pct * 0.25).toInt(), spd) }
        } else {
            RenderOutcome.Failure("transcode_needed")
        }

        if (concatRes !is RenderOutcome.Success) {
            concatRes = runFfmpegAsync(
                "-y -f concat -safe 0 -i \"${listFile.absolutePath}\" -c:a aac -b:a 128k \"${mergedAudio.absolutePath}\"",
                totalDurationMs = totalDurMs
            ) { pct, spd -> onProgress("Joining chapters (AAC)...", 5 + (pct * 0.25).toInt(), spd) }
        }

        tempPaths.forEach { runCatching { File(it).delete() } }
        listFile.delete()
        if (concatRes !is RenderOutcome.Success) return@withContext concatRes

        val mergedAudioClip = AudioClip(
            uri = Uri.fromFile(mergedAudio),
            displayName = "${settings.outputFileName}.m4a",
            mimeType = "audio/mp4",
            durationMs = totalDurMs,
            trimStartMs = 0L,
            trimEndMs = totalDurMs
        )

        val finalRes = exportProject(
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
        mergedAudio.delete()
        finalRes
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
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out, bufferSize = 1024 * 256) }
                } ?: return null
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Pair("Movies/SwiftCut/$fileName", uri)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "SwiftCut").apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Pair(dest.absolutePath, Uri.fromFile(dest))
            }
        } catch (_: Exception) { null }
    }

    private fun saveImageToMediaStore(sourceFile: File, fileName: String): Pair<String, Uri?>? {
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
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                } ?: return null
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Pair("Pictures/SwiftCut/$fileName", uri)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SwiftCut").apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Pair(dest.absolutePath, Uri.fromFile(dest))
            }
        } catch (_: Exception) { null }
    }

    private fun cleanupOldCacheFiles() {
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("swiftcut_")) file.delete()
            }
        }
    }

    private fun getAvailableCacheMb(): Long {
        return try {
            val stat = StatFs(context.cacheDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Exception) { -1L }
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

    private fun copyFileToCache(uri: Uri, targetName: String): String? {
        return try {
            val out = File(context.cacheDir, targetName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it, bufferSize = 1024 * 256) }
            }
            out.absolutePath
        } catch (_: Exception) { null }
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
