package com.swiftcut.editor.engine

import android.content.ContentValues
import android.content.Context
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
import java.util.Locale
import kotlin.coroutines.resume

/**
 * SwiftCut Pro Base-Loop Baking Engine:
 * - Animated GIFs, PNG Stickers, Blur BG, Color Filters, and Text are baked ONCE into a short
 *   6-10s Base Loop (~1-5s total), then stream-copied (`-stream_loop -1 -c:v copy -c:a copy`)
 *   against 10+ hours of audio in seconds!
 * - Includes pre-export cache cleanup, free-space guard, and automatic hardware->software fallback.
 */
class FastRenderEngine(private val context: Context) {

    sealed class RenderOutcome {
        data class Success(val outputPath: String, val contentUri: Uri?, val elapsedSec: Double) : RenderOutcome()
        data class Failure(val reason: String) : RenderOutcome()
        data object Cancelled : RenderOutcome()
    }

    suspend fun exportProject(
        visual: VisualClip?,
        audio: AudioClip?,
        stickers: List<StickerOverlay>,
        textOverlay: TextOverlay?,
        settings: ExportSettings,
        onProgress: (stage: String, percent: Int, speed: String) -> Unit
    ): RenderOutcome = withContext(Dispatchers.IO) {
        if (visual == null) {
            return@withContext RenderOutcome.Failure("Select an image or video first.")
        }

        cleanupOldCacheFiles()
        val freeMb = getAvailableCacheMb()
        if (freeMb in 1..150) {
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
                stickers = stickers,
                textOverlay = textOverlay,
                settings = settings,
                outputFile = tempOutputFile,
                onProgress = onProgress
            )

            VisualType.LOOP_VIDEO -> exportLoopVideoFast(
                visual = visual,
                audio = audio,
                stickers = stickers,
                textOverlay = textOverlay,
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

    private suspend fun exportStaticImageWithBaseLoop(
        visual: VisualClip,
        audio: AudioClip?,
        stickers: List<StickerOverlay>,
        textOverlay: TextOverlay?,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        if (audio == null) {
            return RenderOutcome.Failure("Add an audio track to generate a long video from an image.")
        }

        val hasGif = stickers.any { it.isAnimatedGif }
        val baseFps = if (hasGif) 15 else 1
        val baseDurSec = if (hasGif) 6 else 10

        onProgress(
            if (hasGif) "Baking animated GIF base loop (${baseFps}fps)..." else "Preparing 1-FPS base loop...",
            5,
            ""
        )

        val imagePath = copySmallFileToCache(visual.uri, "swiftcut_cover_img.jpg")
            ?: return RenderOutcome.Failure("Could not read image file.")

        // Copy stickers/GIFs to cache so FFmpeg image2/gif demuxers read them reliably
        val preparedStickers = stickers.mapIndexedNotNull { idx, st ->
            val ext = if (st.isAnimatedGif) "gif" else "png"
            val path = copySmallFileToCache(st.uri, "swiftcut_st_${idx}.$ext")
            if (path != null) Pair(st, path) else null
        }

        val baseClip = File(context.cacheDir, "swiftcut_base_loop.mp4")
        val w = settings.targetWidth
        val h = settings.targetHeight

        val inputs = StringBuilder()
        inputs.append("-loop 1 -framerate $baseFps -i \"$imagePath\" ")
        preparedStickers.forEach { (st, path) ->
            if (st.isAnimatedGif) {
                inputs.append("-ignore_loop 0 -i \"$path\" ")
            } else {
                inputs.append("-loop 1 -framerate $baseFps -i \"$path\" ")
            }
        }

        // Build unified filter_complex: Canvas -> Color Filter -> Stickers/GIFs -> Text
        val fc = StringBuilder()
        if (settings.backgroundStyle == CanvasBackgroundStyle.BLUR) {
            fc.append("[0:v]split=2[bg][fg];")
            fc.append("[bg]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,boxblur=10:2[bgb];")
            fc.append("[fg]scale=$w:$h:force_original_aspect_ratio=decrease[fgs];")
            fc.append("[bgb][fgs]overlay=(W-w)/2:(H-h)/2[v0];")
        } else if (settings.backgroundStyle == CanvasBackgroundStyle.CROP_FILL) {
            fc.append("[0:v]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h[v0];")
        } else {
            fc.append("[0:v]scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:black[v0];")
        }

        var currentTag = "[v0]"
        val colorFilter = settings.colorFilter.ffmpegFilter
        if (colorFilter != null) {
            fc.append("$currentTag$colorFilter[vcol];")
            currentTag = "[vcol]"
        }

        preparedStickers.forEachIndexed { idx, (st, _) ->
            val inputIdx = idx + 1
            val targetStW = (w * st.widthFraction).toInt().coerceAtLeast(32)
            val stTag = "[st$idx]"
            val nextTag = "[vst$idx]"
            val alphaPart = if (st.opacity < 0.99f) {
                ",format=rgba,colorchannelmixer=aa=${String.format(Locale.US, "%.2f", st.opacity)}"
            } else {
                ",format=rgba"
            }
            fc.append("[$inputIdx:v]scale=$targetStW:-1$alphaPart$stTag;")
            val xExpr = "(W*${String.format(Locale.US, "%.3f", st.normalizedX)}-w/2)"
            val yExpr = "(H*${String.format(Locale.US, "%.3f", st.normalizedY)}-h/2)"
            fc.append("$currentTag${stTag}overlay=x=$xExpr:y=$yExpr:shortest=1$nextTag;")
            currentTag = nextTag
        }

        val drawtext = buildDrawtextFilter(textOverlay)
        if (drawtext != null) {
            fc.append("$currentTag$drawtext[vout]")
            currentTag = "[vout]"
        } else {
            // Trim trailing semicolon
            if (fc.endsWith(";")) fc.deleteCharAt(fc.length - 1)
        }

        val tuneArg = if (hasGif) "" else "-tune stillimage"
        val step1Cmd = "-y $inputs -t $baseDurSec " +
            "-filter_complex \"$fc\" -map \"$currentTag\" " +
            "-c:v libx264 $tuneArg -preset ultrafast -r $baseFps -g ${baseFps * 2} -pix_fmt yuv420p -an \"${baseClip.absolutePath}\""

        val step1Res = runFfmpegWithFallback(step1Cmd, totalDurationMs = baseDurSec * 1000L) { pct, spd ->
            onProgress(
                if (hasGif) "Baking GIF & Stickers loop..." else "Encoding 1-FPS base loop...",
                5 + (pct * 0.20).toInt(),
                spd
            )
        }
        if (step1Res !is RenderOutcome.Success) return step1Res

        val audioInput = resolveDirectSafPath(audio.uri)
            ?: return RenderOutcome.Failure("Could not access audio file via SAF.")

        val targetDurMs = (audio.trimEndMs - audio.trimStartMs).coerceAtLeast(1000L)
        val audioCodecArg = resolveAudioCodecArg(audio, settings.container)
        val trimArgs = buildAudioTrimArgs(audio)
        val movFlags = if (settings.container == OutputContainer.MP4) "-movflags +faststart" else ""

        val step2Cmd = "-y -stream_loop -1 -i \"${baseClip.absolutePath}\" " +
            "$trimArgs -i \"$audioInput\" " +
            "-map 0:v:0 -map 1:a:0 -c:v copy $audioCodecArg -shortest $movFlags \"${outputFile.absolutePath}\""

        val step2Res = runFfmpegAsync(step2Cmd, totalDurationMs = targetDurMs) { pct, spd ->
            onProgress("Instant Stream-Copy Muxing...", 25 + (pct * 0.70).toInt(), spd)
        }

        baseClip.delete()
        return step2Res
    }

    private suspend fun exportLoopVideoFast(
        visual: VisualClip,
        audio: AudioClip?,
        stickers: List<StickerOverlay>,
        textOverlay: TextOverlay?,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        if (audio == null) {
            return RenderOutcome.Failure("Add an audio track to loop the video against.")
        }

        val videoInput = resolveDirectSafPath(visual.uri)
            ?: return RenderOutcome.Failure("Could not access loop video.")
        val audioInput = resolveDirectSafPath(audio.uri)
            ?: return RenderOutcome.Failure("Could not access audio file.")

        var loopSourcePath = videoInput
        var tempPreparedLoop: File? = null

        val needsBake = stickers.isNotEmpty() ||
            (textOverlay != null && textOverlay.text.isNotBlank()) ||
            settings.colorFilter != ColorFilterPreset.NONE

        if (needsBake) {
            onProgress("Baking effects onto short loop...", 10, "")
            val prepared = File(context.cacheDir, "swiftcut_prepared_loop.mp4")
            val preparedStickers = stickers.mapIndexedNotNull { idx, st ->
                val ext = if (st.isAnimatedGif) "gif" else "png"
                val path = copySmallFileToCache(st.uri, "swiftcut_vst_${idx}.$ext")
                if (path != null) Pair(st, path) else null
            }

            val inputs = StringBuilder("-i \"$videoInput\" ")
            preparedStickers.forEach { (st, path) ->
                if (st.isAnimatedGif) inputs.append("-ignore_loop 0 -i \"$path\" ")
                else inputs.append("-i \"$path\" ")
            }

            val fc = StringBuilder()
            var currentTag = "[0:v]"
            val colorFilter = settings.colorFilter.ffmpegFilter
            if (colorFilter != null) {
                fc.append("$currentTag$colorFilter[vcol];")
                currentTag = "[vcol]"
            }

            preparedStickers.forEachIndexed { idx, (st, _) ->
                val inputIdx = idx + 1
                val stTag = "[st$idx]"
                val nextTag = "[vst$idx]"
                val alphaPart = if (st.opacity < 0.99f) {
                    "format=rgba,colorchannelmixer=aa=${String.format(Locale.US, "%.2f", st.opacity)}"
                } else {
                    "format=rgba"
                }
                fc.append("[$inputIdx:v]scale=iw*${String.format(Locale.US, "%.2f", st.widthFraction * 2f)}:-1,$alphaPart$stTag;")
                val xExpr = "(W*${String.format(Locale.US, "%.3f", st.normalizedX)}-w/2)"
                val yExpr = "(H*${String.format(Locale.US, "%.3f", st.normalizedY)}-h/2)"
                fc.append("$currentTag${stTag}overlay=x=$xExpr:y=$yExpr:shortest=1$nextTag;")
                currentTag = nextTag
            }

            val drawtext = buildDrawtextFilter(textOverlay)
            if (drawtext != null) {
                fc.append("$currentTag$drawtext[vout]")
                currentTag = "[vout]"
            } else if (fc.endsWith(";")) {
                fc.deleteCharAt(fc.length - 1)
            }

            val bakeCmd = "-y $inputs -filter_complex \"$fc\" -map \"$currentTag\" " +
                "-c:v h264_mediacodec -b:v 4M -pix_fmt yuv420p -an \"${prepared.absolutePath}\""

            val bakeRes = runFfmpegWithFallback(bakeCmd, totalDurationMs = visual.durationMs.coerceAtLeast(1000L)) { pct, spd ->
                onProgress("Baking effects onto short loop...", 10 + (pct * 0.25).toInt(), spd)
            }
            if (bakeRes !is RenderOutcome.Success) return bakeRes
            loopSourcePath = prepared.absolutePath
            tempPreparedLoop = prepared
        }

        val targetDurMs = (audio.trimEndMs - audio.trimStartMs).coerceAtLeast(1000L)
        val audioCodecArg = resolveAudioCodecArg(audio, settings.container)
        val trimArgs = buildAudioTrimArgs(audio)
        val movFlags = if (settings.container == OutputContainer.MP4) "-movflags +faststart" else ""

        val muxCmd = "-y -stream_loop -1 -i \"$loopSourcePath\" " +
            "$trimArgs -i \"$audioInput\" " +
            "-map 0:v:0 -map 1:a:0 -c:v copy $audioCodecArg -shortest $movFlags \"${outputFile.absolutePath}\""

        val res = runFfmpegAsync(muxCmd, totalDurationMs = targetDurMs) { pct, spd ->
            onProgress("Instant Stream-Copy Loop Muxing...", 35 + (pct * 0.60).toInt(), spd)
        }

        tempPreparedLoop?.delete()
        return res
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
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null

                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 1024 * 256)
                    }
                } ?: return null

                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Pair("Movies/SwiftCut/$fileName", uri)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "SwiftCut"
                ).apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Pair(dest.absolutePath, Uri.fromFile(dest))
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun cleanupOldCacheFiles() {
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("swiftcut_")) {
                    file.delete()
                }
            }
        }
    }

    private fun getAvailableCacheMb(): Long {
        return try {
            val stat = StatFs(context.cacheDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Exception) {
            -1L
        }
    }

    private fun buildDrawtextFilter(textOverlay: TextOverlay?): String? {
        if (textOverlay == null || textOverlay.text.isBlank()) return null
        val escaped = escapeDrawtext(textOverlay.text)
        val xExpr = "(w*${String.format(Locale.US, "%.3f", textOverlay.normalizedX)}-text_w/2)"
        val yExpr = "(h*${String.format(Locale.US, "%.3f", textOverlay.normalizedY)}-text_h/2)"
        val boxPart = if (textOverlay.showBackgroundPill) ":box=1:boxcolor=black@0.55:boxborderw=14" else ""
        return "drawtext=text='$escaped':fontcolor=${textOverlay.colorHex}:fontsize=${textOverlay.fontSizeSp}:x=$xExpr:y=$yExpr$boxPart"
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
        } catch (e: Exception) {
            null
        }
    }

    private fun copySmallFileToCache(uri: Uri, targetName: String): String? {
        return try {
            val out = File(context.cacheDir, targetName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
            out.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    private fun escapeDrawtext(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace(":", "\\:")
            .replace("'", "\\'")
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
                val pct = if (totalDurationMs > 0L) {
                    ((timeMs * 100) / totalDurationMs).toInt().coerceIn(0, 99)
                } else 0
                val speed = if (stats.speed > 0f) String.format(Locale.US, "%.1fx", stats.speed) else ""
                onProgress(pct, speed)
            }
        )

        cont.invokeOnCancellation {
            FFmpegKit.cancel(session.sessionId)
        }
    }

    fun cancelAll() {
        FFmpegKit.cancel()
    }
}
