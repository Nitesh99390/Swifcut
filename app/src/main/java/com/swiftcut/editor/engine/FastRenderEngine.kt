package com.swiftcut.editor.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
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

class FastRenderEngine(private val context: Context) {

    sealed class RenderOutcome {
        data class Success(val outputPath: String, val contentUri: Uri?, val elapsedSec: Double) : RenderOutcome()
        data class Failure(val reason: String) : RenderOutcome()
        data object Cancelled : RenderOutcome()
    }

    suspend fun exportProject(
        visual: VisualClip?,
        audio: AudioClip?,
        textOverlay: TextOverlay?,
        settings: ExportSettings,
        onProgress: (stage: String, percent: Int, speed: String) -> Unit
    ): RenderOutcome = withContext(Dispatchers.IO) {
        if (visual == null) {
            return@withContext RenderOutcome.Failure("Select an image or video first.")
        }

        val startTime = System.currentTimeMillis()
        val safeName = settings.outputFileName.ifBlank { "SwiftCut_${System.currentTimeMillis()}" }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val fileName = "$safeName.${settings.container.ext}"

        val tempOutputFile = File(context.cacheDir, "export_$fileName")
        if (tempOutputFile.exists()) tempOutputFile.delete()

        val renderResult = when (visual.type) {
            VisualType.STATIC_IMAGE -> exportStaticImageFast(
                visual = visual,
                audio = audio,
                textOverlay = textOverlay,
                settings = settings,
                outputFile = tempOutputFile,
                onProgress = onProgress
            )

            VisualType.LOOP_VIDEO -> exportLoopVideoFast(
                visual = visual,
                audio = audio,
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

        onProgress("Saving to Movies/SwiftCut...", 98, "")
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

    private suspend fun exportStaticImageFast(
        visual: VisualClip,
        audio: AudioClip?,
        textOverlay: TextOverlay?,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        if (audio == null) {
            return RenderOutcome.Failure("Add an audio track to generate a long video from an image.")
        }

        onProgress("Preparing 1-FPS base clip...", 5, "")

        val imagePath = copySmallFileToCache(visual.uri, "cover_img.jpg")
            ?: return RenderOutcome.Failure("Could not read image file.")

        val baseClip = File(context.cacheDir, "swiftcut_base_10s.mp4")
        val w = settings.targetWidth
        val h = settings.targetHeight

        val drawtextFilter = buildDrawtextFilter(textOverlay)

        // Build canvas filter (Blur BG, Black Bars, or Crop Fill)
        val step1Cmd = if (settings.backgroundStyle == CanvasBackgroundStyle.BLUR) {
            val postText = if (drawtextFilter != null) ",$drawtextFilter" else ""
            val filterComplex = "[0:v]split=2[bg][fg];" +
                "[bg]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,boxblur=10:2[bgb];" +
                "[fg]scale=$w:$h:force_original_aspect_ratio=decrease[fgs];" +
                "[bgb][fgs]overlay=(W-w)/2:(H-h)/2$postText[vout]"
            "-y -loop 1 -framerate 1 -i \"$imagePath\" -t 10 " +
                "-filter_complex \"$filterComplex\" -map \"[vout]\" " +
                "-c:v libx264 -tune stillimage -preset ultrafast -r 1 -g 10 -pix_fmt yuv420p -an \"${baseClip.absolutePath}\""
        } else {
            val baseScale = if (settings.backgroundStyle == CanvasBackgroundStyle.CROP_FILL) {
                "scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h"
            } else {
                "scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:black"
            }
            val fullVf = if (drawtextFilter != null) "$baseScale,$drawtextFilter" else baseScale
            "-y -loop 1 -framerate 1 -i \"$imagePath\" -t 10 " +
                "-vf \"$fullVf\" -c:v libx264 -tune stillimage -preset ultrafast " +
                "-r 1 -g 10 -pix_fmt yuv420p -an \"${baseClip.absolutePath}\""
        }

        val step1Res = runFfmpegAsync(step1Cmd, totalDurationMs = 10_000L) { pct, spd ->
            onProgress("Encoding 10s base loop...", 5 + (pct * 0.15).toInt(), spd)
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
            onProgress("Instant Stream-Copy Muxing...", 20 + (pct * 0.75).toInt(), spd)
        }

        baseClip.delete()
        return step2Res
    }

    private suspend fun exportLoopVideoFast(
        visual: VisualClip,
        audio: AudioClip?,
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

        val drawtextFilter = buildDrawtextFilter(textOverlay)
        if (drawtextFilter != null) {
            onProgress("Baking overlay on short loop...", 10, "")
            val prepared = File(context.cacheDir, "swiftcut_prepared_loop.mp4")
            val bakeCmd = "-y -i \"$videoInput\" " +
                "-vf \"$drawtextFilter\" " +
                "-c:v h264_mediacodec -b:v 4M -pix_fmt yuv420p -an \"${prepared.absolutePath}\""

            val bakeRes = runFfmpegAsync(bakeCmd, totalDurationMs = visual.durationMs.coerceAtLeast(1000L)) { pct, spd ->
                onProgress("Baking overlay on short loop...", 10 + (pct * 0.25).toInt(), spd)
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
                                completedSession.failStackTrace ?: completedSession.output?.takeLast(400) ?: "FFmpeg failed ($rc)"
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
