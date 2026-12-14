package com.swiftcut.editor.engine

import com.swiftcut.editor.model.AudioClip
import com.swiftcut.editor.model.BgmClip
import com.swiftcut.editor.model.CanvasBackgroundStyle
import com.swiftcut.editor.model.ColorFilterPreset
import com.swiftcut.editor.model.ExportSettings
import com.swiftcut.editor.model.OutputContainer
import com.swiftcut.editor.model.StickerOverlay
import com.swiftcut.editor.model.TextOverlay
import com.swiftcut.editor.model.VisualClip
import java.util.Locale
import kotlin.math.abs

/**
 * Builds every FFmpeg command and filter graph that [FastRenderEngine] runs.
 *
 * Nothing here touches Android, the file system or FFmpegKit: the engine resolves paths (cache files,
 * `saf:` URLs, fonts) and passes them in, so these strings can be checked by plain JVM unit tests.
 * Commands are single strings because that is what `FFmpegKit.executeAsync` takes; it splits them on
 * spaces outside double or single quotes, which is why every path is wrapped in double quotes.
 */
internal object FfmpegCommands {

    private val UNSAFE_FILE_NAME_CHARS = Regex("[^a-zA-Z0-9._-]")

    /** Replaces anything other than letters, digits, `.`, `_` and `-` with `_`. */
    fun sanitizeFileName(name: String): String = name.replace(UNSAFE_FILE_NAME_CHARS, "_")

    /** Maps FFmpeg's elapsed output time to a 0..99 percent (100 is reported only on success). */
    fun progressPercent(timeMs: Long, totalDurationMs: Long): Int =
        if (totalDurationMs > 0L) ((timeMs * 100) / totalDurationMs).toInt().coerceIn(0, 99) else 0

    fun containsDevanagari(text: String): Boolean = text.any { ch -> ch in '\u0900'..'\u097F' }

    // ---------------------------------------------------------------------------------------------
    // Visual filter graph (shared by Static Image, Loop Video and Thumbnail so preview matches export)
    // ---------------------------------------------------------------------------------------------

    /**
     * Canvas + colour filter + stickers/GIFs + neon FX + text as one `-filter_complex` graph.
     *
     * Input 0 is the image or video; sticker `i` must be input `i + 1`. [textFilters] are ready-made
     * `drawtext=...` filters (see [drawtextFilter]). Returns the graph and the label of its output pad.
     */
    fun visualFilterGraph(
        settings: ExportSettings,
        stickers: List<StickerOverlay>,
        textFilters: List<String>,
        baseFps: Int,
        baseDurSec: Int,
        includeAnimatedNeonBar: Boolean
    ): Pair<String, String> {
        val w = settings.targetWidth
        val h = settings.targetHeight
        val fc = StringBuilder()

        when (settings.backgroundStyle) {
            CanvasBackgroundStyle.BLUR -> {
                fc.append("[0:v]format=yuv420p,split=2[bg][fg];")
                fc.append("[bg]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,boxblur=10:2[bgb];")
                fc.append("[fg]scale=$w:$h:force_original_aspect_ratio=decrease[fgs];")
                fc.append("[bgb][fgs]overlay=(W-w)/2:(H-h)/2[v0];")
            }
            CanvasBackgroundStyle.CROP_FILL ->
                fc.append("[0:v]format=yuv420p,scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h[v0];")
            CanvasBackgroundStyle.BLACK ->
                fc.append("[0:v]format=yuv420p,scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:black[v0];")
        }

        var currentTag = "[v0]"
        settings.colorFilter.ffmpegFilter?.let { cf ->
            fc.append("$currentTag$cf[vcol];")
            currentTag = "[vcol]"
        }

        stickers.forEachIndexed { idx, st ->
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

        if (textFilters.isNotEmpty()) {
            fc.append("$currentTag${textFilters.joinToString(",")},format=yuv420p[vout]")
            currentTag = "[vout]"
        } else if (fc.endsWith(";")) {
            fc.deleteCharAt(fc.length - 1)
        }

        return Pair(fc.toString(), currentTag)
    }

    /**
     * One text layer as a `drawtext` filter. The text itself is read from [textFilePath] (UTF-8), so
     * quotes, `%`, `:`, brackets and Hindi/Devanagari never break FFmpeg's filter syntax.
     */
    fun drawtextFilter(textOverlay: TextOverlay, targetHeight: Int, textFilePath: String, fontPath: String?): String {
        val scaledFontPx = (textOverlay.fontSizeSp * (targetHeight / 1080f)).toInt().coerceAtLeast(16)
        val xExpr = "(w*${String.format(Locale.US, "%.3f", textOverlay.normalizedX)}-text_w/2)"
        val yExpr = "(h*${String.format(Locale.US, "%.3f", textOverlay.normalizedY)}-text_h/2)"
        val boxPart = if (textOverlay.showBackgroundPill) ":box=1:boxcolor=black@0.55:boxborderw=14" else ""
        val fontPart = if (fontPath != null) ":fontfile='$fontPath'" else ""
        return "drawtext=textfile='$textFilePath':expansion=none$fontPart:fontcolor=${textOverlay.colorHex}:" +
            "fontsize=$scaledFontPx:x=$xExpr:y=$yExpr$boxPart"
    }

    // ---------------------------------------------------------------------------------------------
    // Static Image mode: bake a short base loop
    // ---------------------------------------------------------------------------------------------

    /** Frame rate and length of the base loop baked from a still image. */
    data class BaseLoopTiming(val fps: Int, val durationSec: Int, val hasMotion: Boolean)

    /** 15 fps / 6 s when something moves (GIF stickers or the neon bar), otherwise 1 fps / 10 s. */
    fun baseLoopTiming(stickers: List<StickerOverlay>, settings: ExportSettings): BaseLoopTiming {
        val hasMotion = stickers.any { it.isAnimatedGif } || settings.animatedNeonBar
        return if (hasMotion) BaseLoopTiming(fps = 15, durationSec = 6, hasMotion = true)
        else BaseLoopTiming(fps = 1, durationSec = 10, hasMotion = false)
    }

    /** Encodes the image with all effects into a short H.264 loop that is later stream-copied. */
    fun stillImageBaseLoopCommand(
        imagePath: String,
        stickers: List<Pair<StickerOverlay, String>>,
        textFilters: List<String>,
        settings: ExportSettings,
        timing: BaseLoopTiming,
        outputPath: String
    ): String {
        val fps = timing.fps
        val inputs = StringBuilder("-loop 1 -framerate $fps -i \"$imagePath\" ")
        stickers.forEach { (st, path) ->
            if (st.isAnimatedGif) inputs.append("-ignore_loop 0 -i \"$path\" ")
            else inputs.append("-loop 1 -framerate $fps -i \"$path\" ")
        }
        val (fc, outTag) = visualFilterGraph(
            settings = settings,
            stickers = stickers.map { it.first },
            textFilters = textFilters,
            baseFps = fps,
            baseDurSec = timing.durationSec,
            includeAnimatedNeonBar = true
        )
        val tuneArg = if (timing.hasMotion) "" else "-tune stillimage"
        return "-y $inputs -t ${timing.durationSec} " +
            "-filter_complex \"$fc\" -map \"$outTag\" " +
            "-c:v libx264 $tuneArg -preset ultrafast -r $fps -g ${fps * 2} -pix_fmt yuv420p -an \"$outputPath\""
    }

    // ---------------------------------------------------------------------------------------------
    // Loop Video mode: bake effects onto the short loop only when there are any
    // ---------------------------------------------------------------------------------------------

    fun loopNeedsBake(stickers: List<StickerOverlay>, textLayers: List<TextOverlay>, settings: ExportSettings): Boolean =
        stickers.isNotEmpty() ||
            textLayers.any { it.text.isNotBlank() } ||
            settings.colorFilter != ColorFilterPreset.NONE ||
            settings.animatedNeonBar ||
            settings.neonFrameBorder ||
            settings.backgroundStyle == CanvasBackgroundStyle.BLUR

    /** Neon bar period for a baked loop: the loop's own length, kept within 2..60 s. */
    fun loopBakeDurationSec(loopDurationMs: Long): Int = ((loopDurationMs / 1000L).toInt()).coerceIn(2, 60)

    /** Bakes effects with the hardware encoder; [softwareEncoderFallback] retries it with libx264. */
    fun loopBakeCommand(
        videoInput: String,
        stickers: List<Pair<StickerOverlay, String>>,
        textFilters: List<String>,
        settings: ExportSettings,
        loopDurSec: Int,
        outputPath: String
    ): String {
        val inputs = StringBuilder("-i \"$videoInput\" ")
        stickers.forEach { (st, path) ->
            if (st.isAnimatedGif) inputs.append("-ignore_loop 0 -i \"$path\" ")
            // Static PNG stickers need -loop 1 so overlay shortest=1 never truncates the loop to 1 frame.
            else inputs.append("-loop 1 -framerate 30 -i \"$path\" ")
        }
        val (fc, outTag) = visualFilterGraph(
            settings = settings,
            stickers = stickers.map { it.first },
            textFilters = textFilters,
            baseFps = 30,
            baseDurSec = loopDurSec,
            includeAnimatedNeonBar = true
        )
        return "-y $inputs -filter_complex \"$fc\" -map \"$outTag\" " +
            "-c:v h264_mediacodec -b:v 4M -pix_fmt yuv420p -an \"$outputPath\""
    }

    /**
     * The same command with `h264_mediacodec` swapped for libx264, for devices whose hardware encoder
     * rejects the stream. Null when the command doesn't use the hardware encoder.
     */
    fun softwareEncoderFallback(command: String): String? {
        if (!command.contains("h264_mediacodec")) return null
        return command
            .replace("-c:v h264_mediacodec -b:v 4M", "-c:v libx264 -preset ultrafast -crf 23")
            .replace("h264_mediacodec", "libx264 -preset ultrafast")
    }

    // ---------------------------------------------------------------------------------------------
    // Mux: loop the video with -stream_loop -1 against the long audio, stream-copying both
    // ---------------------------------------------------------------------------------------------

    /** True when the narration's volume or fades change, or background music is mixed in. */
    fun needsAudioFx(audio: AudioClip, bgm: BgmClip?): Boolean =
        bgm != null || abs(audio.volume - 1.0f) > 0.05f || audio.fadeInSec > 0 || audio.fadeOutSec > 0

    /** Stream-copies audio that the container can hold as-is, otherwise encodes AAC at 128 kbps. */
    fun audioCodecArg(audio: AudioClip, container: OutputContainer): String {
        val mime = audio.mimeType.lowercase(Locale.US)
        val isMp4SafeAudio = mime.contains("mp4") || mime.contains("aac") || mime.contains("m4a")
        return when {
            container == OutputContainer.MKV -> "-c:a copy"
            isMp4SafeAudio -> "-c:a copy"
            else -> "-c:a aac -b:a 128k"
        }
    }

    /** Input options (`-ss` / `-t`) for the audio's trim range; empty when it isn't trimmed. */
    fun audioTrimArgs(audio: AudioClip): String {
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

    /** True when the audio can't be stream-copied into the output as-is. */
    fun needsAudioReencode(audio: AudioClip, bgm: BgmClip?, container: OutputContainer): Boolean =
        needsAudioFx(audio, bgm) || audioCodecArg(audio, container) != "-c:a copy"

    /**
     * Loops [loopVideoPath] for the length of [audioPath], stream-copying both. [trimArgs] are the
     * audio's input trim options ([audioTrimArgs]), or empty for an already trimmed file.
     *
     * Only use this with audio that is copied: when one stream is encoded while the looped video is
     * copied, `-shortest` lets the video run on (FFmpeg 8.0: a 30 min MP3 became a 33.7 min video).
     * Encode such audio with [audioEncodeCommand] first.
     */
    fun muxCopyCommand(
        loopVideoPath: String,
        audioPath: String,
        trimArgs: String,
        container: OutputContainer,
        outputPath: String,
        /** The picture track's input. By default [loopVideoPath] repeated for as long as the audio. */
        videoInputArgs: String = "-stream_loop -1 -i \"$loopVideoPath\""
    ): String {
        val movFlags = if (container == OutputContainer.MP4) "-movflags +faststart" else ""
        return "-y $videoInputArgs $trimArgs -i \"$audioPath\" " +
            "-map 0:v:0 -map 1:a:0 -c:v copy -c:a copy -shortest $movFlags \"$outputPath\""
    }

    /**
     * Encodes the (trimmed) narration to AAC, applying volume and fades and mixing in looped
     * background music from [bgmPath] when given. The result is muxed with [muxCopyCommand].
     */
    fun audioEncodeCommand(
        audioPath: String,
        bgmPath: String?,
        audio: AudioClip,
        bgm: BgmClip?,
        outputPath: String
    ): String {
        val targetDurSec = (audio.trimEndMs - audio.trimStartMs).coerceAtLeast(1000L) / 1000.0
        val trimArgs = audioTrimArgs(audio)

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

        return if (bgm != null && !bgmPath.isNullOrBlank()) {
            val bgmVol = String.format(Locale.US, "%.2f", bgm.volume)
            // normalize=0 stops amix from halving (-6 dB) the main audiobook voice.
            val afc = "[0:a]$mainFilter[a1];[1:a]volume=$bgmVol[a2];[a1][a2]amix=inputs=2:duration=first:dropout_transition=2:normalize=0[aout]"
            "-y $trimArgs -i \"$audioPath\" -stream_loop -1 -i \"$bgmPath\" " +
                "-filter_complex \"$afc\" -map \"[aout]\" -c:a aac -b:a 128k \"$outputPath\""
        } else {
            "-y $trimArgs -i \"$audioPath\" -map 0:a:0 -af \"$mainFilter\" -c:a aac -b:a 128k \"$outputPath\""
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Standard Video mode: lossless trim, optionally replacing the audio
    // ---------------------------------------------------------------------------------------------

    /**
     * Stream-copies the video's trim range. With [audio] and [audioInput], the video's own audio is
     * replaced by the (trimmed) track; the editor's trim handles move the audio trim in that case.
     */
    fun standardVideoCommand(
        videoInput: String,
        visual: VisualClip,
        audio: AudioClip?,
        audioInput: String?,
        container: OutputContainer,
        outputPath: String
    ): String {
        val startSec = String.format(Locale.US, "%.3f", visual.trimStartMs / 1000.0)
        val durSec = String.format(Locale.US, "%.3f", (visual.trimEndMs - visual.trimStartMs).coerceAtLeast(500L) / 1000.0)
        val movFlags = if (container == OutputContainer.MP4) "-movflags +faststart" else ""

        return if (audio != null && audioInput != null) {
            val audioCodecArg = audioCodecArg(audio, container)
            val audioTrimArgs = audioTrimArgs(audio)
            "-y -ss $startSec -t $durSec -i \"$videoInput\" $audioTrimArgs -i \"$audioInput\" " +
                "-map 0:v:0 -map 1:a:0 -c:v copy $audioCodecArg -shortest $movFlags \"$outputPath\""
        } else {
            "-y -ss $startSec -t $durSec -i \"$videoInput\" -c copy $movFlags \"$outputPath\""
        }
    }

    // ---------------------------------------------------------------------------------------------
    // HD thumbnail
    // ---------------------------------------------------------------------------------------------

    fun thumbnailCommand(
        imagePath: String,
        stickers: List<Pair<StickerOverlay, String>>,
        textFilters: List<String>,
        settings: ExportSettings,
        outputPath: String
    ): String {
        val inputs = StringBuilder("-i \"$imagePath\" ")
        stickers.forEach { (_, path) -> inputs.append("-i \"$path\" ") }
        val (fc, outTag) = visualFilterGraph(
            settings = settings,
            stickers = stickers.map { it.first },
            textFilters = textFilters,
            baseFps = 1,
            baseDurSec = 1,
            includeAnimatedNeonBar = false
        )
        return "-y $inputs -filter_complex \"$fc\" -map \"$outTag\" -frames:v 1 -q:v 2 \"$outputPath\""
    }

    // ---------------------------------------------------------------------------------------------
    // Picture show and audio parts
    // ---------------------------------------------------------------------------------------------

    private fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun quoteForConcat(path: String): String = "'${path.replace("'", "'\\''")}'"

    /**
     * Concat demuxer list for a picture show. Each entry is a picture's block file (its base clip
     * looped by stream copy to [blockMs]) and how long that picture is on screen. Whole blocks are
     * listed, then one more block cut with `outpoint` for the rest. The last picture gets [tailMs]
     * extra, so the video never ends before the audio; `-shortest` ends it with the audio.
     */
    fun pictureShowConcatList(entries: List<Pair<String, Long>>, blockMs: Long, tailMs: Long = 2_000L): String {
        val sb = StringBuilder("ffconcat version 1.0\n")
        entries.forEachIndexed { idx, (path, lengthMs) ->
            val wantMs = lengthMs + if (idx == entries.lastIndex) tailMs else 0L
            val line = "file ${quoteForConcat(path)}\n"
            repeat((wantMs / blockMs).toInt()) { sb.append(line) }
            val restMs = wantMs % blockMs
            if (restMs > 0L) sb.append(line).append("outpoint ").append(seconds(restMs)).append("\n")
        }
        return sb.toString()
    }

    /** Stretches a base clip to [loops] times its length by stream copy. */
    fun loopBlockCommand(basePath: String, loops: Int, outputPath: String): String =
        "-y -stream_loop ${loops - 1} -i \"$basePath\" -map 0:v:0 -c:v copy \"$outputPath\""

    /**
     * Concat demuxer list that plays each audio part's trimmed range of its file, in order.
     * `inpoint`/`outpoint` are left out where the part starts at the file's start or runs to its end.
     */
    fun audioPartsConcatList(parts: List<Pair<String, AudioClip>>): String {
        val sb = StringBuilder("ffconcat version 1.0\n")
        parts.forEach { (path, part) ->
            sb.append("file ").append(quoteForConcat(path)).append("\n")
            if (part.trimStartMs > 0L) sb.append("inpoint ").append(seconds(part.trimStartMs)).append("\n")
            if (part.trimEndMs < part.durationMs) sb.append("outpoint ").append(seconds(part.trimEndMs)).append("\n")
        }
        return sb.toString()
    }

    /** Joins audio parts of one format without re-encoding. Output is Matroska audio (.mka). */
    fun audioPartsCopyJoinCommand(listFilePath: String, outputPath: String): String =
        "-y -f concat -safe 0 -i \"$listFilePath\" -map 0:a:0 -c:a copy \"$outputPath\""

    /**
     * Joins audio parts of different formats: each part's range is read with input `-ss`/`-t`,
     * converted to 44.1 kHz stereo, and the joined track is encoded once to AAC.
     */
    fun audioPartsReencodeJoinCommand(parts: List<Pair<String, AudioClip>>, outputPath: String): String {
        val inputs = StringBuilder()
        val fc = StringBuilder()
        parts.forEachIndexed { i, (path, part) ->
            inputs.append("-ss ").append(seconds(part.trimStartMs))
                .append(" -t ").append(seconds((part.trimEndMs - part.trimStartMs).coerceAtLeast(0L)))
                .append(" -i \"").append(path).append("\" ")
            fc.append("[$i:a:0]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[c$i];")
        }
        parts.indices.forEach { fc.append("[c$it]") }
        fc.append("concat=n=${parts.size}:v=0:a=1[aout]")
        return "-y $inputs-filter_complex \"$fc\" -map \"[aout]\" -c:a aac -b:a 128k \"$outputPath\""
    }

    // ---------------------------------------------------------------------------------------------
    // Chapter Joiner
    // ---------------------------------------------------------------------------------------------

    /** Concat demuxer list: one `file '...'` line per chapter, with `'` escaped as `'\''`. */
    fun concatListContent(paths: List<String>): String =
        paths.joinToString("") { "file '${it.replace("'", "'\\''")}'\n" }

    /** Lossless join of chapters that share one AAC format (see FastRenderEngine.canJoinWithoutReencode). */
    fun chapterConcatDemuxerCommand(listFilePath: String, outputPath: String): String =
        "-y -f concat -safe 0 -i \"$listFilePath\" -map 0:a:0 -c:a copy \"$outputPath\""

    /**
     * Joins chapters with the concat filter. Each chapter's first audio stream (cover art is ignored)
     * is converted to 44.1 kHz stereo before joining, so mixed formats and sample rates work.
     */
    fun chapterConcatFilterCommand(paths: List<String>, outputPath: String): String {
        val inputs = paths.joinToString(" ") { "-i \"$it\"" }
        val fc = StringBuilder()
        paths.indices.forEach { i ->
            fc.append("[$i:a:0]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[c$i];")
        }
        paths.indices.forEach { i -> fc.append("[c$i]") }
        fc.append("concat=n=${paths.size}:v=0:a=1[aout]")
        return "-y $inputs -filter_complex \"$fc\" -map \"[aout]\" -c:a aac -b:a 128k \"$outputPath\""
    }
}
