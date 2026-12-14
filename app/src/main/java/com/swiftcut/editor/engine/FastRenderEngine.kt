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
        /** Every picture with its place on the timeline. More than one turns on the picture show. */
        pictures: List<TimeSpan<VisualClip>> = emptyList(),
        /** Every audio part in play order. More than one are joined into one track first. */
        audioParts: List<AudioClip> = emptyList(),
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

        if (audioParts.size > 1) {
            val joinedFile = File(context.cacheDir, "swiftcut_parts_joined.mka")
            try {
                val joined = joinAudioParts(audioParts, joinedFile) { stage, pct, spd ->
                    onProgress(stage, (pct * 15) / 100, spd)
                }
                if (joined !is AudioJoin.Done) return@withContext (joined as AudioJoin.Stopped).outcome
                val first = audioParts.first()
                val joinedClip = first.copy(
                    uri = Uri.fromFile(joinedFile),
                    displayName = "${settings.outputFileName}.mka",
                    mimeType = joined.mimeType,
                    durationMs = joined.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = joined.durationMs
                )
                return@withContext exportProject(
                    visual = visual,
                    audio = joinedClip,
                    bgm = bgm,
                    stickers = stickers,
                    textLayers = textLayers,
                    settings = settings,
                    skipCleanup = true,
                    pictures = pictures,
                    audioParts = emptyList(),
                    onProgress = { stage, pct, spd -> onProgress(stage, 15 + (pct * 85) / 100, spd) }
                )
            } finally {
                joinedFile.delete()
            }
        }

        val startTime = System.currentTimeMillis()
        val safeName = FfmpegCommands.sanitizeFileName(
            settings.outputFileName.ifBlank { "SwiftCut_${System.currentTimeMillis()}" }
        )
        val fileName = "$safeName.${settings.container.ext}"

        val tempOutputFile = File(context.cacheDir, "swiftcut_export_$fileName")
        if (tempOutputFile.exists()) tempOutputFile.delete()

        val shownPictures = pictures.filter { it.lengthMs > 0L }
        val renderResult = when (visual.type) {
            VisualType.STATIC_IMAGE -> if (shownPictures.size > 1) {
                exportPictureShow(
                    pictures = shownPictures,
                    audio = audio,
                    bgm = bgm,
                    stickers = stickers,
                    textLayers = textLayers,
                    settings = settings,
                    outputFile = tempOutputFile,
                    onProgress = onProgress
                )
            } else exportStaticImageWithBaseLoop(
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
        // A 10-hour video is several GB, so the copy takes a while: move from 97 to 99 % as it goes.
        val saved = saveToMediaStore(tempOutputFile, fileName, settings.container) { fraction ->
            onProgress("Saving to Movies/SwiftCut...", 97 + (fraction * 2.99f).toInt(), "")
        }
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

    /** Writes each non-blank text layer to a UTF-8 file and returns its `drawtext` filter. */
    private fun buildTextFilters(textLayers: List<TextOverlay>, targetHeight: Int): List<String> =
        textLayers.mapIndexedNotNull { idx, t -> buildDrawtextFilter(t, targetHeight, idx) }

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

        val timing = FfmpegCommands.baseLoopTiming(stickers, settings)
        val hasMotion = timing.hasMotion
        val baseDurSec = timing.durationSec

        onProgress(
            if (hasMotion) "Baking animated base loop (${timing.fps}fps)..." else "Preparing 1-FPS base loop...",
            5,
            ""
        )

        val imagePath = normalizeImageToJpg(visual.uri, "swiftcut_cover_img.jpg")
            ?: return RenderOutcome.Failure("Could not decode image file. Try another image.")

        val preparedStickers = prepareStickersToCache(stickers, "swiftcut_st_")
        val baseClip = File(context.cacheDir, "swiftcut_base_loop.mp4")

        val step1Cmd = FfmpegCommands.stillImageBaseLoopCommand(
            imagePath = imagePath,
            stickers = preparedStickers,
            textFilters = buildTextFilters(textLayers, settings.targetHeight),
            settings = settings,
            timing = timing,
            outputPath = baseClip.absolutePath
        )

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

    /**
     * Several pictures, each on screen for its own time. Every picture is encoded once, as a short
     * clip with the same settings as the single-picture base loop, and stretched to a longer block by
     * stream copy. The concat demuxer then lays the blocks end to end (cutting the last block of each
     * picture with `outpoint`) and the result is muxed with the audio, all without re-encoding video.
     * A 10-hour show is about 120 list entries for still pictures.
     */
    private suspend fun exportPictureShow(
        pictures: List<TimeSpan<VisualClip>>,
        audio: AudioClip?,
        bgm: BgmClip?,
        stickers: List<StickerOverlay>,
        textLayers: List<TextOverlay>,
        settings: ExportSettings,
        outputFile: File,
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        if (audio == null) {
            return RenderOutcome.Failure("Add an audio track to make a video from pictures.")
        }

        // Same frame rate as the single-picture base loop; still pictures get a longer base clip
        // so a 10-hour show needs fewer list entries.
        val loopTiming = FfmpegCommands.baseLoopTiming(stickers, settings)
        val timing = if (loopTiming.hasMotion) loopTiming else loopTiming.copy(durationSec = 30)
        val baseDurSec = timing.durationSec
        // Each base clip is looped this many times (stream copy) into one block, to keep the list short.
        val blockLoops = 10
        val blockSec = baseDurSec * blockLoops

        val preparedStickers = prepareStickersToCache(stickers, "swiftcut_st_")
        val textFilters = buildTextFilters(textLayers, settings.targetHeight)

        // One block per distinct picture file, so a picture used twice is encoded once.
        val distinct = pictures.map { it.item.uri }.distinct()
        val blockFor = HashMap<Uri, File>()
        var totalBlockBytes = 0L
        for ((i, uri) in distinct.withIndex()) {
            val stage = "Drawing picture ${i + 1} of ${distinct.size}"
            onProgress(stage, 2 + (i * 20) / distinct.size, "")
            val imagePath = normalizeImageToJpg(uri, "swiftcut_slide_$i.jpg")
                ?: return RenderOutcome.Failure("Could not read picture ${i + 1}. Try another image.")
            val baseClip = File(context.cacheDir, "swiftcut_slide_base_$i.mp4")
            val cmd = FfmpegCommands.stillImageBaseLoopCommand(
                imagePath = imagePath,
                stickers = preparedStickers,
                textFilters = textFilters,
                settings = settings,
                timing = timing,
                outputPath = baseClip.absolutePath
            )
            val res = runFfmpegWithFallback(cmd, totalDurationMs = baseDurSec * 1000L) { _, _ -> }
            File(imagePath).delete()
            if (res !is RenderOutcome.Success) return res

            val block = File(context.cacheDir, "swiftcut_slide_block_$i.mp4")
            val loopRes = runFfmpegAsync(
                FfmpegCommands.loopBlockCommand(baseClip.absolutePath, blockLoops, block.absolutePath),
                totalDurationMs = blockSec * 1000L
            ) { _, _ -> }
            baseClip.delete()
            if (loopRes !is RenderOutcome.Success) return loopRes
            blockFor[uri] = block
            totalBlockBytes += block.length()
        }

        val blockMs = blockSec * 1000L
        val listFile = File(context.cacheDir, "swiftcut_slides_list.txt")
        listFile.writeText(
            FfmpegCommands.pictureShowConcatList(
                entries = pictures.map { blockFor.getValue(it.item.uri).absolutePath to it.lengthMs },
                blockMs = blockMs
            )
        )

        val res = muxVideoWithAudioStudio(
            loopVideoPath = listFile.absolutePath,
            loopBytes = totalBlockBytes / distinct.size.coerceAtLeast(1),
            loopDurationMs = blockMs,
            audio = audio,
            bgm = bgm,
            settings = settings,
            outputFile = outputFile,
            progressOffset = 25,
            progressSpan = 70,
            videoInputArgs = "-f concat -safe 0 -i \"${listFile.absolutePath}\"",
            onProgress = onProgress
        )

        listFile.delete()
        blockFor.values.forEach { it.delete() }
        return res
    }

    private sealed class AudioJoin {
        data class Done(val mimeType: String, val durationMs: Long) : AudioJoin()
        data class Stopped(val outcome: RenderOutcome) : AudioJoin()
    }

    /**
     * Joins audio parts (each a trimmed range of a file) into [output], a Matroska audio file.
     * - Same format for every part (always true when the parts are cuts of one file): the concat
     *   demuxer stream-copies each range with inpoint/outpoint. A 10-hour file joins in seconds.
     * - Mixed formats: each range is decoded, converted to 44.1 kHz stereo and encoded once to AAC.
     */
    private suspend fun joinAudioParts(
        parts: List<AudioClip>,
        output: File,
        onProgress: (String, Int, String) -> Unit
    ): AudioJoin {
        val totalMs = parts.sumOf { it.playLengthMs }.coerceAtLeast(1000L)
        val distinct = parts.map { it.uri }.distinct()
        val sourceBytes = distinct.sumOf { uri ->
            querySizeBytes(uri).takeIf { it > 0L }
                ?: ((parts.first { it.uri == uri }.durationMs / 1000L) * UNKNOWN_AUDIO_BYTES_PER_SEC)
        }
        checkFreeSpace(sourceBytes * 2 + SPACE_MARGIN_BYTES, "join the audio")?.let { return AudioJoin.Stopped(it) }

        val localPath = HashMap<Uri, String>()
        val copies = mutableListOf<String>()
        try {
            for ((i, uri) in distinct.withIndex()) {
                onProgress("Reading audio ${i + 1} of ${distinct.size}", (i * 40) / distinct.size, "")
                if (uri.scheme == "file" && uri.path != null) {
                    localPath[uri] = uri.path!!
                    continue
                }
                val name = parts.first { it.uri == uri }.displayName
                val ext = name.substringAfterLast('.', "m4a").filter { it.isLetterOrDigit() }.take(5).ifBlank { "m4a" }
                val copied = copyFileToCache(uri, "swiftcut_part_src_$i.$ext")
                    ?: return AudioJoin.Stopped(RenderOutcome.Failure("Could not read audio: $name"))
                localPath[uri] = copied
                copies.add(copied)
            }

            val paths = parts.map { localPath.getValue(it.uri) }
            val sameFormat = distinct.size == 1 || haveSameAudioFormat(distinct.map { localPath.getValue(it) })
            var res: RenderOutcome = RenderOutcome.Failure("Audio needs re-encoding.")
            var mime = parts.first().mimeType
            if (sameFormat) {
                val listFile = File(context.cacheDir, "swiftcut_parts_list.txt")
                listFile.writeText(FfmpegCommands.audioPartsConcatList(paths.zip(parts)))
                res = runFfmpegAsync(
                    FfmpegCommands.audioPartsCopyJoinCommand(listFile.absolutePath, output.absolutePath),
                    totalDurationMs = totalMs
                ) { pct, spd -> onProgress("Joining audio (no re-encode)", 40 + (pct * 60) / 100, spd) }
                listFile.delete()
            }
            if (res is RenderOutcome.Cancelled) return AudioJoin.Stopped(res)
            if (res !is RenderOutcome.Success) {
                res = runFfmpegAsync(
                    FfmpegCommands.audioPartsReencodeJoinCommand(paths.zip(parts), output.absolutePath),
                    totalDurationMs = totalMs
                ) { pct, spd -> onProgress("Joining audio (AAC)", 40 + (pct * 60) / 100, spd) }
                mime = "audio/mp4"
            }
            if (res !is RenderOutcome.Success) return AudioJoin.Stopped(res)
            if (!output.exists() || output.length() == 0L) {
                return AudioJoin.Stopped(RenderOutcome.Failure("Joining the audio produced an empty file."))
            }
            val durMs = probeDurationMs(output.absolutePath) ?: totalMs
            return AudioJoin.Done(mimeType = mime, durationMs = durMs)
        } finally {
            copies.forEach { runCatching { File(it).delete() } }
        }
    }

    /** True when every file's first audio stream has the same codec, profile, sample rate and channels. */
    private fun haveSameAudioFormat(paths: List<String>): Boolean {
        var firstSignature: String? = null
        for (path in paths) {
            val info = runCatching { FFprobeKit.getMediaInformation(path)?.mediaInformation }.getOrNull()
                ?: return false
            val audio = info.streams?.firstOrNull { it.type == "audio" } ?: return false
            val signature = listOf(
                audio.codec,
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

        if (FfmpegCommands.loopNeedsBake(stickers, textLayers, settings)) {
            onProgress("Baking effects onto short loop...", 10, "")
            val prepared = File(context.cacheDir, "swiftcut_prepared_loop.mp4")
            val preparedStickers = prepareStickersToCache(stickers, "swiftcut_vst_")

            val bakeCmd = FfmpegCommands.loopBakeCommand(
                videoInput = videoInput,
                stickers = preparedStickers,
                textFilters = buildTextFilters(textLayers, settings.targetHeight),
                settings = settings,
                loopDurSec = FfmpegCommands.loopBakeDurationSec(visual.durationMs),
                outputPath = prepared.absolutePath
            )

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
     * When the audio is re-encoded, the encoded AAC also sits in the cache during the mux; the
     * peak (video + 2 x audio) is still below the 2 x (video + audio) checked here.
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
        val reencodesAudio = FfmpegCommands.needsAudioReencode(audio, bgm, container)
        val sourceAudioBytes = querySizeBytes(audio.uri)
        val audioBytes = if (!reencodesAudio && sourceAudioBytes > 0L && audio.durationMs > 0L) {
            (sourceAudioBytes.toDouble() * targetDurMs / audio.durationMs).toLong()
        } else {
            (targetDurMs / 1000L) * AAC_128K_BYTES_PER_SEC
        }
        return checkFreeSpace(2 * (videoBytes + audioBytes) + SPACE_MARGIN_BYTES, "save this video")
    }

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
        /** FFmpeg input for the picture track. By default [loopVideoPath] repeated for as long as the audio. */
        videoInputArgs: String = "-stream_loop -1 -i \"$loopVideoPath\"",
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
            videoInputArgs = videoInputArgs,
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
                    videoInputArgs = videoInputArgs,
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
        videoInputArgs: String = "-stream_loop -1 -i \"$loopVideoPath\"",
        onProgress: (String, Int, String) -> Unit
    ): RenderOutcome {
        val targetDurMs = (audio.trimEndMs - audio.trimStartMs).coerceAtLeast(1000L)

        if (!FfmpegCommands.needsAudioReencode(audio, bgm, settings.container)) {
            val cmd = FfmpegCommands.muxCopyCommand(
                loopVideoPath = loopVideoPath,
                audioPath = audioPath,
                trimArgs = FfmpegCommands.audioTrimArgs(audio),
                container = settings.container,
                outputPath = outputFile.absolutePath,
                videoInputArgs = videoInputArgs
            )
            return runFfmpegAsync(cmd, totalDurationMs = targetDurMs) { pct, spd ->
                onProgress("Instant Stream-Copy Muxing...", progressOffset + ((pct * progressSpan) / 100), spd)
            }
        }

        // Encoding the audio in the same command as the endlessly looped, stream-copied video makes
        // FFmpeg's -shortest overshoot: the video runs on, frozen and silent, after the audio ends
        // (FFmpeg 8.0: a 30 min MP3 gave a 33.7 min video). So encode the audio to AAC first, then
        // mux both by stream copy, which ends exactly with the audio.
        val encodedAudio = File(context.cacheDir, "swiftcut_audio_mix.m4a")
        try {
            val encodeSpan = progressSpan * 85 / 100
            val encodeLabel = if (FfmpegCommands.needsAudioFx(audio, bgm)) "Mixing Audio Studio..." else "Encoding audio to AAC..."
            val encodeRes = runFfmpegAsync(
                FfmpegCommands.audioEncodeCommand(
                    audioPath = audioPath,
                    bgmPath = bgmPath,
                    audio = audio,
                    bgm = bgm,
                    outputPath = encodedAudio.absolutePath
                ),
                totalDurationMs = targetDurMs
            ) { pct, spd ->
                onProgress(encodeLabel, progressOffset + ((pct * encodeSpan) / 100), spd)
            }
            if (encodeRes !is RenderOutcome.Success) return encodeRes

            val muxCmd = FfmpegCommands.muxCopyCommand(
                loopVideoPath = loopVideoPath,
                audioPath = encodedAudio.absolutePath,
                trimArgs = "",
                container = settings.container,
                outputPath = outputFile.absolutePath,
                videoInputArgs = videoInputArgs
            )
            return runFfmpegAsync(muxCmd, totalDurationMs = targetDurMs) { pct, spd ->
                onProgress(
                    "Stream-Copy Muxing...",
                    progressOffset + encodeSpan + ((pct * (progressSpan - encodeSpan)) / 100),
                    spd
                )
            }
        } finally {
            encodedAudio.delete()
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

        // The video's own Trim sets visual.trimStartMs/trimEndMs; an audio track keeps its own trim
        // (the audio part's Trim), and several parts arrive here already joined into one.
        val audioInput = audio?.let {
            resolveDirectSafPath(it.uri) ?: return RenderOutcome.Failure("Could not access audio file.")
        }
        val cmd = FfmpegCommands.standardVideoCommand(
            videoInput = videoInput,
            visual = visual,
            audio = audio,
            audioInput = audioInput,
            container = settings.container,
            outputPath = outputFile.absolutePath
        )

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

        val safeName = FfmpegCommands.sanitizeFileName(
            settings.outputFileName.ifBlank { "SwiftCut_Thumb_${System.currentTimeMillis()}" }
        ) + "_thumb.jpg"
        val tempThumb = File(context.cacheDir, "swiftcut_thumb_out.jpg")
        if (tempThumb.exists()) tempThumb.delete()

        val cmd = FfmpegCommands.thumbnailCommand(
            imagePath = imagePath,
            stickers = preparedStickers,
            textFilters = buildTextFilters(textLayers, settings.targetHeight),
            settings = settings,
            outputPath = tempThumb.absolutePath
        )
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
                listFile.writeText(FfmpegCommands.concatListContent(tempPaths))
                concatRes = runFfmpegAsync(
                    FfmpegCommands.chapterConcatDemuxerCommand(listFile.absolutePath, mergedAudio.absolutePath),
                    totalDurationMs = totalDurMs
                ) { pct, spd -> onProgress("Joining chapters (lossless)...", 10 + (pct * 0.20).toInt(), spd) }
            }
            if (concatRes is RenderOutcome.Cancelled) return@withContext concatRes

            if (concatRes !is RenderOutcome.Success) {
                concatRes = runFfmpegAsync(
                    FfmpegCommands.chapterConcatFilterCommand(tempPaths, mergedAudio.absolutePath),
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
        if (primary is RenderOutcome.Failure) {
            FfmpegCommands.softwareEncoderFallback(command)?.let { swCmd ->
                return runFfmpegAsync(swCmd, totalDurationMs, onProgress)
            }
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

    /** Copies [input] to [out], reporting the share copied (0..1) at most about every 1 %. */
    private fun copyWithProgress(input: java.io.InputStream, out: java.io.OutputStream, totalBytes: Long, onFraction: (Float) -> Unit) {
        val buffer = ByteArray(1024 * 256)
        var copied = 0L
        var lastReported = -1
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            copied += n
            if (totalBytes > 0L) {
                val pct = ((copied * 100) / totalBytes).toInt()
                if (pct != lastReported) {
                    lastReported = pct
                    onFraction((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
                }
            }
        }
    }

    private fun saveToMediaStore(
        sourceFile: File,
        fileName: String,
        container: OutputContainer,
        onFraction: (Float) -> Unit = {}
    ): Pair<String, Uri?>? {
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
                    FileInputStream(sourceFile).use { input -> copyWithProgress(input, out, sourceFile.length(), onFraction) }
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
                FileInputStream(sourceFile).use { input ->
                    FileOutputStream(dest).use { out -> copyWithProgress(input, out, sourceFile.length(), onFraction) }
                }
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

    /**
     * Deletes the temp files of an export that was cancelled or failed. Still-frame renders
     * (`swiftcut_thumb_*`, `swiftcut_tst_*`) can run at the same time, so their files are kept.
     */
    fun discardTempFiles() {
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                val name = file.name
                if (name.startsWith("swiftcut_") && !name.startsWith("swiftcut_thumb_") && !name.startsWith("swiftcut_tst_")) {
                    file.delete()
                }
            }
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
            FfmpegCommands.containsDevanagari(textOverlay.text) && defaultDevanagariFontPath != null -> defaultDevanagariFontPath
            defaultLatinFontPath != null -> defaultLatinFontPath
            else -> null
        }
        // Write text to a UTF-8 textfile so quotes, %, :, brackets and Hindi/Devanagari never break FFmpeg syntax
        val textFile = File(context.cacheDir, "swiftcut_txt_${index}.txt")
        textFile.writeText(textOverlay.text, Charsets.UTF_8)
        return FfmpegCommands.drawtextFilter(textOverlay, targetHeight, textFile.absolutePath, fontPath)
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
                val pct = FfmpegCommands.progressPercent(stats.time.toLong(), totalDurationMs)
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
