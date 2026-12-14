package com.swiftcut.editor.engine

import android.net.Uri
import com.swiftcut.editor.model.AspectRatioPreset
import com.swiftcut.editor.model.AudioClip
import com.swiftcut.editor.model.BgmClip
import com.swiftcut.editor.model.CanvasBackgroundStyle
import com.swiftcut.editor.model.ColorFilterPreset
import com.swiftcut.editor.model.ExportResolution
import com.swiftcut.editor.model.ExportSettings
import com.swiftcut.editor.model.OutputContainer
import com.swiftcut.editor.model.StickerOverlay
import com.swiftcut.editor.model.TextOverlay
import com.swiftcut.editor.model.VisualClip
import com.swiftcut.editor.model.VisualType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class FfmpegCommandsTest {

    // The builders never read a clip's Uri; the models just need one to be constructed.
    private val uri: Uri = mock(Uri::class.java)

    private val settings = ExportSettings(outputFileName = "test")

    private fun audio(
        mimeType: String = "audio/mp4",
        durationMs: Long = 3_600_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        volume: Float = 1.0f,
        fadeInSec: Int = 0,
        fadeOutSec: Int = 0
    ) = AudioClip(
        uri = uri,
        displayName = "book.m4a",
        mimeType = mimeType,
        durationMs = durationMs,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        volume = volume,
        fadeInSec = fadeInSec,
        fadeOutSec = fadeOutSec
    )

    private fun sticker(
        gif: Boolean = false,
        widthFraction: Float = 0.24f,
        opacity: Float = 1.0f,
        rotationDeg: Float = 0f
    ) = StickerOverlay(
        uri = uri,
        displayName = if (gif) "s.gif" else "s.png",
        isAnimatedGif = gif,
        widthFraction = widthFraction,
        opacity = opacity,
        rotationDeg = rotationDeg
    )

    /**
     * Checks that a filter graph is wired: every pad a chain reads was written by an earlier chain
     * (or is an input stream like `[0:v]`), no pad is written twice or left unused, and [outTag] is
     * the one pad left over for `-map`.
     */
    private fun assertGraphWired(fc: String, outTag: String) {
        val label = Regex("""\[[^\]]+]""")
        val streamInput = Regex("""\[\d+:[va](:\d+)?]""")
        val open = mutableSetOf<String>()
        fc.split(';').forEach { chain ->
            val inputs = label.findAll(Regex("""^(\[[^\]]+])*""").find(chain)!!.value).map { it.value }.toList()
            val outputs = label.findAll(Regex("""(\[[^\]]+])*$""").find(chain)!!.value).map { it.value }.toList()
            inputs.filterNot { streamInput.matches(it) }.forEach {
                assertTrue("$it is read before it is written in: $fc", open.remove(it))
            }
            outputs.forEach { assertTrue("$it is written twice in: $fc", open.add(it)) }
        }
        assertEquals("Unused or missing output pads in: $fc", setOf(outTag), open)
    }

    // --- helpers ---------------------------------------------------------------------------------

    @Test
    fun sanitizeFileName_keepsSafeCharsAndReplacesTheRest() {
        assertEquals("My_Book_-_Part_1.v2", FfmpegCommands.sanitizeFileName("My Book - Part 1.v2"))
        assertEquals("a_b_c_", FfmpegCommands.sanitizeFileName("a/b\\c\""))
        // Every UTF-16 char of non-Latin text becomes "_".
        assertEquals("Ep_1_" + "_".repeat("कहानी".length), FfmpegCommands.sanitizeFileName("Ep 1 कहानी"))
    }

    @Test
    fun progressPercent_isClampedBelow100() {
        assertEquals(0, FfmpegCommands.progressPercent(5_000L, 0L))
        assertEquals(50, FfmpegCommands.progressPercent(30_000L, 60_000L))
        assertEquals(99, FfmpegCommands.progressPercent(90_000L, 60_000L))
        assertEquals(0, FfmpegCommands.progressPercent(-1L, 60_000L))
        // 10 hours in ms * 100 must not overflow
        assertEquals(50, FfmpegCommands.progressPercent(18_000_000L, 36_000_000L))
    }

    @Test
    fun containsDevanagari_detectsHindi() {
        assertTrue(FfmpegCommands.containsDevanagari("अध्याय 1"))
        assertFalse(FfmpegCommands.containsDevanagari("Chapter 1"))
    }

    // --- visual filter graph ---------------------------------------------------------------------

    @Test
    fun filterGraph_blurCanvasOnly() {
        val (fc, out) = FfmpegCommands.visualFilterGraph(settings, emptyList(), emptyList(), 1, 10, true)
        assertEquals(
            "[0:v]format=yuv420p,split=2[bg][fg];" +
                "[bg]scale=1920:1080:force_original_aspect_ratio=increase,crop=1920:1080,boxblur=10:2[bgb];" +
                "[fg]scale=1920:1080:force_original_aspect_ratio=decrease[fgs];" +
                "[bgb][fgs]overlay=(W-w)/2:(H-h)/2[v0]",
            fc
        )
        assertEquals("[v0]", out)
        assertGraphWired(fc, out)
    }

    @Test
    fun filterGraph_blackBarsUsesTargetSize() {
        val portrait720 = settings.copy(
            backgroundStyle = CanvasBackgroundStyle.BLACK,
            aspectRatio = AspectRatioPreset.PORTRAIT_9_16,
            resolution = ExportResolution.HD_720
        )
        val (fc, out) = FfmpegCommands.visualFilterGraph(portrait720, emptyList(), emptyList(), 1, 10, true)
        assertEquals(
            "[0:v]format=yuv420p,scale=720:1280:force_original_aspect_ratio=decrease,pad=720:1280:(ow-iw)/2:(oh-ih)/2:black[v0]",
            fc
        )
        assertEquals("[v0]", out)
    }

    @Test
    fun filterGraph_cropFillSquare() {
        val square = settings.copy(backgroundStyle = CanvasBackgroundStyle.CROP_FILL, aspectRatio = AspectRatioPreset.SQUARE_1_1)
        val (fc, _) = FfmpegCommands.visualFilterGraph(square, emptyList(), emptyList(), 1, 10, true)
        assertEquals("[0:v]format=yuv420p,scale=1080:1080:force_original_aspect_ratio=increase,crop=1080:1080[v0]", fc)
    }

    @Test
    fun filterGraph_colorFilterIsChainedAfterCanvas() {
        val noir = settings.copy(backgroundStyle = CanvasBackgroundStyle.CROP_FILL, colorFilter = ColorFilterPreset.NOIR_BW)
        val (fc, out) = FfmpegCommands.visualFilterGraph(noir, emptyList(), emptyList(), 1, 10, true)
        assertTrue(fc.endsWith(";[v0]hue=s=0,eq=contrast=1.25[vcol]"))
        assertEquals("[vcol]", out)
        assertGraphWired(fc, out)
    }

    @Test
    fun filterGraph_stickersUseTheirInputIndexSizeOpacityAndRotation() {
        val stickers = listOf(
            sticker(),
            sticker(widthFraction = 0.0995f, opacity = 0.5f, rotationDeg = 90f),
            sticker(widthFraction = 0.001f)
        )
        val (fc, out) = FfmpegCommands.visualFilterGraph(settings, stickers, emptyList(), 1, 10, true)

        assertTrue(fc.contains("[1:v]scale=460:-2,format=rgba[st0];"))
        assertTrue(fc.contains("[v0][st0]overlay=x=(W*0.820-w/2):y=(H*0.180-h/2):shortest=1[vst0];"))
        // 1920 * 0.0995 = 191 -> rounded down to an even 190; opacity and 90 degrees applied
        assertTrue(
            fc.contains(
                "[2:v]scale=190:-2,format=rgba,colorchannelmixer=aa=0.50," +
                    "rotate=1.5708:c=none:ow=rotw(1.5708):oh=roth(1.5708)[st1];"
            )
        )
        // never narrower than 32 px
        assertTrue(fc.contains("[3:v]scale=32:-2,format=rgba[st2];"))
        assertEquals("[vst2]", out)
        assertGraphWired(fc, out)
    }

    @Test
    fun filterGraph_neonBarOnlyWhenEnabledAndIncluded() {
        val neon = settings.copy(animatedNeonBar = true)
        val (fc, out) = FfmpegCommands.visualFilterGraph(neon, emptyList(), emptyList(), 15, 6, true)
        assertTrue(fc.contains("color=c=0x22D3EE@0.85:s=536x8:r=15,format=rgba[nbar];"))
        assertTrue(fc.contains("[v0][nbar]overlay=x='(W-w)/2+(W*0.32)*sin(2*PI*t/6)':y=H-22:shortest=1[vbar]"))
        assertEquals("[vbar]", out)
        assertGraphWired(fc, out)

        val (excluded, excludedOut) = FfmpegCommands.visualFilterGraph(neon, emptyList(), emptyList(), 1, 1, false)
        assertFalse(excluded.contains("nbar"))
        assertEquals("[v0]", excludedOut)

        val (disabled, _) = FfmpegCommands.visualFilterGraph(settings, emptyList(), emptyList(), 15, 6, true)
        assertFalse(disabled.contains("nbar"))
    }

    @Test
    fun filterGraph_fullStackKeepsOrderAndEndsInYuv420p() {
        val everything = settings.copy(
            colorFilter = ColorFilterPreset.VIVID,
            animatedNeonBar = true,
            neonFrameBorder = true
        )
        val textFilters = listOf("drawtext=textfile='/c/t0.txt'", "drawtext=textfile='/c/t1.txt'")
        val (fc, out) = FfmpegCommands.visualFilterGraph(
            everything, listOf(sticker(), sticker(gif = true)), textFilters, 15, 6, true
        )

        val order = listOf("[v0]", "[vcol]", "[vst0]", "[vst1]", "[vbar]", "[vfrm]", "[vout]")
        val positions = order.map { fc.lastIndexOf(it) }
        assertEquals("Stages out of order in: $fc", positions.sorted(), positions)
        assertTrue(fc.endsWith("[vfrm]drawtext=textfile='/c/t0.txt',drawtext=textfile='/c/t1.txt',format=yuv420p[vout]"))
        assertTrue(fc.contains("[vbar]drawbox=x=12:y=12:w=iw-24:h=ih-24:color=0x22D3EE@0.75:t=5[vfrm];"))
        assertEquals("[vout]", out)
        assertGraphWired(fc, out)
    }

    // --- drawtext --------------------------------------------------------------------------------

    @Test
    fun drawtext_readsTextFromFileWithFontAndPill() {
        val filter = FfmpegCommands.drawtextFilter(
            TextOverlay(text = "Chapter 1: \"It's 100%\""),
            targetHeight = 1080,
            textFilePath = "/data/cache/swiftcut_txt_0.txt",
            fontPath = "/system/fonts/Roboto-Bold.ttf"
        )
        assertEquals(
            "drawtext=textfile='/data/cache/swiftcut_txt_0.txt':expansion=none" +
                ":fontfile='/system/fonts/Roboto-Bold.ttf':fontcolor=#FFFFFF:fontsize=46" +
                ":x=(w*0.500-text_w/2):y=(h*0.850-text_h/2):box=1:boxcolor=black@0.55:boxborderw=14",
            filter
        )
        // The text itself never reaches the command line.
        assertFalse(filter.contains("Chapter"))
    }

    @Test
    fun drawtext_scalesFontToOutputHeightWithMinimum() {
        val at720 = FfmpegCommands.drawtextFilter(TextOverlay(text = "x"), 720, "/c/t.txt", null)
        assertTrue(at720.contains(":fontsize=30:"))
        assertFalse(at720.contains("fontfile"))

        val tiny = FfmpegCommands.drawtextFilter(
            TextOverlay(text = "x", fontSizeSp = 10, showBackgroundPill = false), 720, "/c/t.txt", null
        )
        assertTrue(tiny.contains(":fontsize=16:"))
        assertFalse(tiny.contains("box="))
    }

    // --- Static Image base loop ------------------------------------------------------------------

    @Test
    fun baseLoopTiming_stillVsMotion() {
        assertEquals(FfmpegCommands.BaseLoopTiming(1, 10, false), FfmpegCommands.baseLoopTiming(listOf(sticker()), settings))
        assertEquals(FfmpegCommands.BaseLoopTiming(15, 6, true), FfmpegCommands.baseLoopTiming(listOf(sticker(gif = true)), settings))
        assertEquals(
            FfmpegCommands.BaseLoopTiming(15, 6, true),
            FfmpegCommands.baseLoopTiming(emptyList(), settings.copy(animatedNeonBar = true))
        )
    }

    @Test
    fun baseLoopCommand_stillImage() {
        val cmd = FfmpegCommands.stillImageBaseLoopCommand(
            imagePath = "/data/cache/swiftcut_cover_img.jpg",
            stickers = emptyList(),
            textFilters = emptyList(),
            settings = settings,
            timing = FfmpegCommands.baseLoopTiming(emptyList(), settings),
            outputPath = "/data/cache/swiftcut_base_loop.mp4"
        )
        val (fc, _) = FfmpegCommands.visualFilterGraph(settings, emptyList(), emptyList(), 1, 10, true)
        assertEquals(
            listOf(
                "-y", "-loop", "1", "-framerate", "1", "-i", "/data/cache/swiftcut_cover_img.jpg",
                "-t", "10", "-filter_complex", fc, "-map", "[v0]",
                "-c:v", "libx264", "-tune", "stillimage", "-preset", "ultrafast", "-r", "1", "-g", "2",
                "-pix_fmt", "yuv420p", "-an", "/data/cache/swiftcut_base_loop.mp4"
            ),
            ffmpegArgs(cmd)
        )
    }

    @Test
    fun baseLoopCommand_animatedStickersLoopAndSkipStillTune() {
        val stickers = listOf(sticker() to "/c/swiftcut_st_0.png", sticker(gif = true) to "/c/swiftcut_st_1.gif")
        val timing = FfmpegCommands.baseLoopTiming(stickers.map { it.first }, settings)
        val args = ffmpegArgs(
            FfmpegCommands.stillImageBaseLoopCommand("/c/img.jpg", stickers, emptyList(), settings, timing, "/c/out.mp4")
        )

        assertEquals(listOf("/c/img.jpg", "/c/swiftcut_st_0.png", "/c/swiftcut_st_1.gif"), args.valuesOf("-i"))
        // PNG sticker: -loop 1 -framerate 15 ; GIF sticker: -ignore_loop 0
        val pngIdx = args.indexOf("/c/swiftcut_st_0.png")
        assertEquals(listOf("-loop", "1", "-framerate", "15", "-i"), args.subList(pngIdx - 5, pngIdx))
        val gifIdx = args.indexOf("/c/swiftcut_st_1.gif")
        assertEquals(listOf("-ignore_loop", "0", "-i"), args.subList(gifIdx - 3, gifIdx))
        assertFalse(args.contains("-tune"))
        assertEquals("30", args.valueOf("-g"))
        assertEquals("6", args.valueOf("-t"))
        assertEquals("[vst1]", args.valueOf("-map"))
    }

    @Test
    fun pathsWithSpacesStayOneArgument() {
        val cmd = FfmpegCommands.stillImageBaseLoopCommand(
            "/storage/My Photos/cover art.jpg", emptyList(), emptyList(), settings,
            FfmpegCommands.baseLoopTiming(emptyList(), settings), "/c/out file.mp4"
        )
        val args = ffmpegArgs(cmd)
        assertEquals("/storage/My Photos/cover art.jpg", args.valueOf("-i"))
        assertEquals("/c/out file.mp4", args.last())
    }

    // --- Loop Video bake ---------------------------------------------------------------------------

    @Test
    fun loopNeedsBake_onlyWithEffects() {
        val plain = settings.copy(backgroundStyle = CanvasBackgroundStyle.BLACK)
        assertFalse(FfmpegCommands.loopNeedsBake(emptyList(), emptyList(), plain))
        assertFalse(FfmpegCommands.loopNeedsBake(emptyList(), listOf(TextOverlay(text = "  ")), plain))
        assertTrue(FfmpegCommands.loopNeedsBake(emptyList(), listOf(TextOverlay(text = "Hi")), plain))
        assertTrue(FfmpegCommands.loopNeedsBake(listOf(sticker()), emptyList(), plain))
        assertTrue(FfmpegCommands.loopNeedsBake(emptyList(), emptyList(), plain.copy(colorFilter = ColorFilterPreset.CINEMATIC)))
        assertTrue(FfmpegCommands.loopNeedsBake(emptyList(), emptyList(), plain.copy(neonFrameBorder = true)))
        assertTrue(FfmpegCommands.loopNeedsBake(emptyList(), emptyList(), plain.copy(animatedNeonBar = true)))
        // Blur is the default canvas and always needs a bake.
        assertTrue(FfmpegCommands.loopNeedsBake(emptyList(), emptyList(), settings))
    }

    @Test
    fun loopBakeDurationSec_isClamped() {
        assertEquals(2, FfmpegCommands.loopBakeDurationSec(500L))
        assertEquals(12, FfmpegCommands.loopBakeDurationSec(12_900L))
        assertEquals(60, FfmpegCommands.loopBakeDurationSec(600_000L))
    }

    @Test
    fun loopBakeCommand_usesHardwareEncoderAndLoopsStaticStickers() {
        val neon = settings.copy(animatedNeonBar = true)
        val stickers = listOf(sticker() to "/c/swiftcut_vst_0.png", sticker(gif = true) to "/c/swiftcut_vst_1.gif")
        val cmd = FfmpegCommands.loopBakeCommand("saf:7.mp4", stickers, emptyList(), neon, 12, "/c/prepared.mp4")
        val args = ffmpegArgs(cmd)

        assertEquals(listOf("saf:7.mp4", "/c/swiftcut_vst_0.png", "/c/swiftcut_vst_1.gif"), args.valuesOf("-i"))
        val pngIdx = args.indexOf("/c/swiftcut_vst_0.png")
        assertEquals(listOf("-loop", "1", "-framerate", "30", "-i"), args.subList(pngIdx - 5, pngIdx))
        assertEquals("h264_mediacodec", args.valueOf("-c:v"))
        assertEquals("4M", args.valueOf("-b:v"))
        val fc = args.valueOf("-filter_complex")!!
        assertTrue(fc.contains("s=536x8:r=30"))
        assertTrue(fc.contains("sin(2*PI*t/12)"))
        assertGraphWired(fc, args.valueOf("-map")!!)
        assertEquals("/c/prepared.mp4", args.last())
    }

    @Test
    fun softwareEncoderFallback_swapsHardwareEncoderForLibx264() {
        val hw = FfmpegCommands.loopBakeCommand("/c/in.mp4", emptyList(), emptyList(), settings, 10, "/c/out.mp4")
        val sw = FfmpegCommands.softwareEncoderFallback(hw)!!
        val args = ffmpegArgs(sw)
        assertEquals("libx264", args.valueOf("-c:v"))
        assertEquals("ultrafast", args.valueOf("-preset"))
        assertEquals("23", args.valueOf("-crf"))
        assertFalse(sw.contains("mediacodec"))
        assertFalse(args.contains("-b:v"))

        val alreadySoftware = FfmpegCommands.stillImageBaseLoopCommand(
            "/c/img.jpg", emptyList(), emptyList(), settings, FfmpegCommands.baseLoopTiming(emptyList(), settings), "/c/o.mp4"
        )
        assertNull(FfmpegCommands.softwareEncoderFallback(alreadySoftware))
    }

    // --- mux ---------------------------------------------------------------------------------------

    @Test
    fun audioCodecArg_copiesWhenContainerAllows() {
        assertEquals("-c:a copy", FfmpegCommands.audioCodecArg(audio("audio/mp4"), OutputContainer.MP4))
        assertEquals("-c:a copy", FfmpegCommands.audioCodecArg(audio("audio/x-m4a"), OutputContainer.MP4))
        assertEquals("-c:a copy", FfmpegCommands.audioCodecArg(audio("audio/AAC"), OutputContainer.MP4))
        assertEquals("-c:a aac -b:a 128k", FfmpegCommands.audioCodecArg(audio("audio/mpeg"), OutputContainer.MP4))
        assertEquals("-c:a copy", FfmpegCommands.audioCodecArg(audio("audio/mpeg"), OutputContainer.MKV))
    }

    @Test
    fun audioTrimArgs_onlyForTrimmedAudio() {
        assertEquals("", FfmpegCommands.audioTrimArgs(audio(durationMs = 60_000L)))
        assertEquals("-ss 5.000", FfmpegCommands.audioTrimArgs(audio(durationMs = 60_000L, trimStartMs = 5_000L)))
        assertEquals("-t 30.500", FfmpegCommands.audioTrimArgs(audio(durationMs = 60_000L, trimEndMs = 30_500L)))
        assertEquals(
            "-ss 5.000 -t 10.000",
            FfmpegCommands.audioTrimArgs(audio(durationMs = 60_000L, trimStartMs = 5_000L, trimEndMs = 15_000L))
        )
    }

    @Test
    fun needsAudioFx_volumeFadesOrMusic() {
        assertFalse(FfmpegCommands.needsAudioFx(audio(), null))
        assertFalse(FfmpegCommands.needsAudioFx(audio(volume = 1.04f), null))
        assertTrue(FfmpegCommands.needsAudioFx(audio(volume = 0.8f), null))
        assertTrue(FfmpegCommands.needsAudioFx(audio(fadeInSec = 2), null))
        assertTrue(FfmpegCommands.needsAudioFx(audio(fadeOutSec = 2), null))
        assertTrue(FfmpegCommands.needsAudioFx(audio(), BgmClip(uri, "music.mp3")))
    }

    @Test
    fun needsAudioReencode_whenEffectsOrContainerNeedIt() {
        assertFalse(FfmpegCommands.needsAudioReencode(audio("audio/mp4"), null, OutputContainer.MP4))
        assertTrue(FfmpegCommands.needsAudioReencode(audio("audio/mpeg"), null, OutputContainer.MP4))
        assertFalse(FfmpegCommands.needsAudioReencode(audio("audio/mpeg"), null, OutputContainer.MKV))
        assertTrue(FfmpegCommands.needsAudioReencode(audio("audio/mpeg", fadeInSec = 2), null, OutputContainer.MKV))
        assertTrue(FfmpegCommands.needsAudioReencode(audio("audio/mp4"), BgmClip(uri, "m.mp3"), OutputContainer.MP4))
    }

    @Test
    fun muxCopyCommand_streamCopiesBothAndEndsWithTheAudio() {
        val cmd = FfmpegCommands.muxCopyCommand(
            loopVideoPath = "/c/swiftcut_base_loop.mp4",
            audioPath = "saf:12.m4a",
            trimArgs = "",
            container = OutputContainer.MP4,
            outputPath = "/c/swiftcut_export_test.mp4"
        )
        assertEquals(
            listOf(
                "-y", "-stream_loop", "-1", "-i", "/c/swiftcut_base_loop.mp4", "-i", "saf:12.m4a",
                "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-c:a", "copy", "-shortest",
                "-movflags", "+faststart", "/c/swiftcut_export_test.mp4"
            ),
            ffmpegArgs(cmd)
        )
    }

    @Test
    fun muxCopyCommand_trimGoesBeforeTheAudioInput() {
        val trimmed = audio(durationMs = 60_000L, trimStartMs = 5_000L, trimEndMs = 15_000L)
        val args = ffmpegArgs(
            FfmpegCommands.muxCopyCommand("/c/loop.mp4", "/c/a.m4a", FfmpegCommands.audioTrimArgs(trimmed), OutputContainer.MP4, "/c/o.mp4")
        )
        val audioInputIdx = args.lastIndexOf("-i")
        assertEquals(listOf("-ss", "5.000", "-t", "10.000", "-i", "/c/a.m4a"), args.subList(audioInputIdx - 4, audioInputIdx + 2))
        // The looped video itself is never trimmed.
        assertEquals(listOf("-y", "-stream_loop", "-1", "-i", "/c/loop.mp4"), args.subList(0, 5))
    }

    @Test
    fun muxCopyCommand_mkvSkipsFaststart() {
        val args = ffmpegArgs(FfmpegCommands.muxCopyCommand("/c/loop.mp4", "/c/a.mp3", "", OutputContainer.MKV, "/c/o.mkv"))
        assertFalse(args.contains("-movflags"))
        assertEquals("copy", args.valueOf("-c:a"))
        assertEquals("/c/o.mkv", args.last())
    }

    @Test
    fun audioEncodeCommand_transcodesTrimmedAudioToAac() {
        val mp3 = audio(mimeType = "audio/mpeg", durationMs = 60_000L, trimStartMs = 5_000L, trimEndMs = 15_000L)
        assertEquals(
            listOf(
                "-y", "-ss", "5.000", "-t", "10.000", "-i", "saf:9.mp3", "-map", "0:a:0", "-af", "anull",
                "-c:a", "aac", "-b:a", "128k", "/c/swiftcut_audio_mix.m4a"
            ),
            ffmpegArgs(FfmpegCommands.audioEncodeCommand("saf:9.mp3", null, mp3, null, "/c/swiftcut_audio_mix.m4a"))
        )
    }

    @Test
    fun audioEncodeCommand_neverReadsVideo() {
        val args = ffmpegArgs(FfmpegCommands.audioEncodeCommand("/c/a.mp3", null, audio("audio/mpeg"), null, "/c/mix.m4a"))
        assertEquals(listOf("/c/a.mp3"), args.valuesOf("-i"))
        assertFalse(args.contains("-stream_loop"))
        assertFalse(args.any { it.contains(":v") })
    }

    @Test
    fun audioEncodeCommand_volumeAndFadesBecomeAudioFilter() {
        val a = audio(durationMs = 60_000L, volume = 0.5f, fadeInSec = 3, fadeOutSec = 5)
        val args = ffmpegArgs(FfmpegCommands.audioEncodeCommand("/c/a.m4a", null, a, null, "/c/mix.m4a"))
        assertEquals("volume=0.50,afade=t=in:st=0:d=3,afade=t=out:st=55.00:d=5", args.valueOf("-af"))
        assertEquals("aac", args.valueOf("-c:a"))
    }

    @Test
    fun audioEncodeCommand_fadeOutUsesTrimmedLength() {
        val a = audio(durationMs = 600_000L, trimStartMs = 60_000L, trimEndMs = 180_000L, fadeOutSec = 4)
        val args = ffmpegArgs(FfmpegCommands.audioEncodeCommand("/c/a.m4a", null, a, null, "/c/mix.m4a"))
        assertEquals("afade=t=out:st=116.00:d=4", args.valueOf("-af"))
    }

    @Test
    fun audioEncodeCommand_fadeOutSkippedWhenAudioTooShort() {
        val a = audio(durationMs = 5_000L, fadeOutSec = 5)
        val args = ffmpegArgs(FfmpegCommands.audioEncodeCommand("/c/a.m4a", null, a, null, "/c/mix.m4a"))
        assertEquals("anull", args.valueOf("-af"))
    }

    @Test
    fun audioEncodeCommand_backgroundMusicIsLoopedAndMixedWithoutHalvingVoice() {
        val bgm = BgmClip(uri, "music.mp3", volume = 0.15f)
        val args = ffmpegArgs(
            FfmpegCommands.audioEncodeCommand("/c/a.m4a", "/c/swiftcut_bgm_buf.mp3", audio(volume = 0.8f), bgm, "/c/mix.m4a")
        )
        assertEquals(listOf("/c/a.m4a", "/c/swiftcut_bgm_buf.mp3"), args.valuesOf("-i"))
        val bgmIdx = args.indexOf("/c/swiftcut_bgm_buf.mp3")
        assertEquals(listOf("-stream_loop", "-1", "-i"), args.subList(bgmIdx - 3, bgmIdx))
        val afc = args.valueOf("-filter_complex")!!
        assertEquals(
            "[0:a]volume=0.80[a1];[1:a]volume=0.15[a2];[a1][a2]amix=inputs=2:duration=first:dropout_transition=2:normalize=0[aout]",
            afc
        )
        assertGraphWired(afc, "[aout]")
        assertEquals(listOf("[aout]"), args.valuesOf("-map"))
        assertFalse(args.contains("-af"))
    }

    @Test
    fun audioEncodeCommand_musicWithoutReadablePathFallsBackToVoiceOnly() {
        val bgm = BgmClip(uri, "music.mp3")
        val args = ffmpegArgs(FfmpegCommands.audioEncodeCommand("/c/a.m4a", null, audio(), bgm, "/c/mix.m4a"))
        assertEquals(1, args.valuesOf("-i").size)
        assertEquals("anull", args.valueOf("-af"))
    }

    // --- Standard Video ----------------------------------------------------------------------------

    private val clip = VisualClip(
        uri = uri, displayName = "clip.mp4", type = VisualType.STANDARD_VIDEO,
        durationMs = 120_000L, trimStartMs = 1_500L, trimEndMs = 61_500L
    )

    @Test
    fun standardVideo_losslessTrimWithoutAudio() {
        val args = ffmpegArgs(FfmpegCommands.standardVideoCommand("saf:3.mp4", clip, null, null, OutputContainer.MP4, "/c/o.mp4"))
        assertEquals(
            listOf("-y", "-ss", "1.500", "-t", "60.000", "-i", "saf:3.mp4", "-c", "copy", "-movflags", "+faststart", "/c/o.mp4"),
            args
        )
    }

    @Test
    fun standardVideo_replacesAudioWithTrimmedTrack() {
        val a = audio(mimeType = "audio/mpeg", durationMs = 600_000L, trimStartMs = 1_500L, trimEndMs = 61_500L)
        val args = ffmpegArgs(FfmpegCommands.standardVideoCommand("saf:3.mp4", clip, a, "saf:4.mp3", OutputContainer.MP4, "/c/o.mp4"))
        assertEquals(listOf("saf:3.mp4", "saf:4.mp3"), args.valuesOf("-i"))
        assertEquals(listOf("-ss", "1.500", "-t", "60.000", "-i", "saf:4.mp3"), args.subList(7, 13))
        assertEquals(listOf("0:v:0", "1:a:0"), args.valuesOf("-map"))
        assertEquals("aac", args.valueOf("-c:a"))
        assertTrue(args.contains("-shortest"))
    }

    @Test
    fun standardVideo_veryShortTrimIsAtLeastHalfASecond() {
        val tiny = clip.copy(trimStartMs = 10_000L, trimEndMs = 10_100L)
        val args = ffmpegArgs(FfmpegCommands.standardVideoCommand("/c/v.mp4", tiny, null, null, OutputContainer.MKV, "/c/o.mkv"))
        assertEquals("0.500", args.valueOf("-t"))
        assertFalse(args.contains("-movflags"))
    }

    // --- Thumbnail ---------------------------------------------------------------------------------

    @Test
    fun thumbnail_singleFrameWithoutNeonBar() {
        val neon = settings.copy(animatedNeonBar = true)
        val stickers = listOf(sticker(gif = true) to "/c/swiftcut_tst_0.gif")
        val args = ffmpegArgs(
            FfmpegCommands.thumbnailCommand("/c/thumb_src.jpg", stickers, listOf("drawtext=textfile='/c/t.txt'"), neon, "/c/thumb.jpg")
        )
        assertEquals(listOf("/c/thumb_src.jpg", "/c/swiftcut_tst_0.gif"), args.valuesOf("-i"))
        assertFalse(args.contains("-loop"))
        val fc = args.valueOf("-filter_complex")!!
        assertFalse(fc.contains("nbar"))
        assertGraphWired(fc, "[vout]")
        assertEquals("1", args.valueOf("-frames:v"))
        assertEquals("2", args.valueOf("-q:v"))
        assertEquals("/c/thumb.jpg", args.last())
    }

    // --- Chapter Joiner ----------------------------------------------------------------------------

    @Test
    fun concatList_escapesSingleQuotes() {
        assertEquals(
            "file '/c/chapters_part_0.m4a'\nfile '/c/it'\\''s.mp3'\n",
            FfmpegCommands.concatListContent(listOf("/c/chapters_part_0.m4a", "/c/it's.mp3"))
        )
    }

    @Test
    fun chapterDemuxerJoin_streamCopiesFirstAudioStream() {
        assertEquals(
            listOf("-y", "-f", "concat", "-safe", "0", "-i", "/c/list.txt", "-map", "0:a:0", "-c:a", "copy", "/c/merged.m4a"),
            ffmpegArgs(FfmpegCommands.chapterConcatDemuxerCommand("/c/list.txt", "/c/merged.m4a"))
        )
    }

    @Test
    fun chapterFilterJoin_normalisesEveryChapterThenConcats() {
        val paths = listOf("/c/chapters_part_0.mp3", "/c/chapters_part_1.m4a", "/c/chapters_part_2.mp3")
        val args = ffmpegArgs(FfmpegCommands.chapterConcatFilterCommand(paths, "/c/chapters_merged_master.m4a"))

        assertEquals(paths, args.valuesOf("-i"))
        val fc = args.valueOf("-filter_complex")!!
        paths.indices.forEach { i ->
            assertTrue(fc.contains("[$i:a:0]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[c$i];"))
        }
        assertTrue(fc.endsWith("[c0][c1][c2]concat=n=3:v=0:a=1[aout]"))
        assertGraphWired(fc, "[aout]")
        assertEquals("[aout]", args.valueOf("-map"))
        assertEquals("aac", args.valueOf("-c:a"))
        assertEquals("/c/chapters_merged_master.m4a", args.last())
    }

    // ---------------------------------------------------------------------------------------------
    // Picture show and audio parts
    // ---------------------------------------------------------------------------------------------

    @Test
    fun pictureShowConcatList_listsWholeBlocksThenCutsTheRest() {
        val list = FfmpegCommands.pictureShowConcatList(
            entries = listOf("/c/a.mp4" to 450_000L, "/c/b.mp4" to 180_000L, "/c/a.mp4" to 600_000L),
            blockMs = 300_000L
        )
        assertEquals(
            "ffconcat version 1.0\n" +
                // 450 s = one 300 s block + 150 s of the next
                "file '/c/a.mp4'\n" +
                "file '/c/a.mp4'\noutpoint 150.000\n" +
                // 180 s is shorter than a block
                "file '/c/b.mp4'\noutpoint 180.000\n" +
                // the last picture gets 2 s more: 602 s = two blocks + 2 s
                "file '/c/a.mp4'\n" +
                "file '/c/a.mp4'\n" +
                "file '/c/a.mp4'\noutpoint 2.000\n",
            list
        )
    }

    @Test
    fun pictureShowConcatList_escapesQuotesInPaths() {
        val list = FfmpegCommands.pictureShowConcatList(listOf("/c/it's.mp4" to 10_000L), blockMs = 300_000L, tailMs = 0L)
        assertTrue(list.contains("file '/c/it'\\''s.mp4'"))
    }

    @Test
    fun loopBlockCommand_streamCopiesTheBaseClipNTimes() {
        val args = ffmpegArgs(FfmpegCommands.loopBlockCommand("/c/base.mp4", 10, "/c/block.mp4"))
        assertEquals("9", args.valueOf("-stream_loop"))
        assertEquals("copy", args.valueOf("-c:v"))
        assertEquals("/c/block.mp4", args.last())
    }

    @Test
    fun muxCopyCommand_canTakeAConcatListAsThePictureTrack() {
        val args = ffmpegArgs(
            FfmpegCommands.muxCopyCommand(
                loopVideoPath = "/c/list.txt",
                audioPath = "/c/joined.mka",
                trimArgs = "",
                container = OutputContainer.MKV,
                outputPath = "/c/o.mkv",
                videoInputArgs = "-f concat -safe 0 -i \"/c/list.txt\""
            )
        )
        assertEquals(listOf("-y", "-f", "concat", "-safe", "0", "-i", "/c/list.txt", "-i", "/c/joined.mka"), args.subList(0, 9))
        assertFalse(args.contains("-stream_loop"))
        assertTrue(args.contains("-shortest"))
    }

    @Test
    fun audioPartsConcatList_writesOnlyTheTrimPointsThatAreNeeded() {
        val whole = audio(durationMs = 60_000L)
        val head = audio(durationMs = 60_000L, trimEndMs = 20_500L)
        val tail = audio(durationMs = 60_000L, trimStartMs = 20_500L)
        val list = FfmpegCommands.audioPartsConcatList(listOf("/c/a.mp3" to head, "/c/b.mp3" to whole, "/c/a.mp3" to tail))
        assertEquals(
            "ffconcat version 1.0\n" +
                "file '/c/a.mp3'\noutpoint 20.500\n" +
                "file '/c/b.mp3'\n" +
                "file '/c/a.mp3'\ninpoint 20.500\n",
            list
        )
    }

    @Test
    fun audioPartsCopyJoinCommand_copiesTheAudio() {
        val args = ffmpegArgs(FfmpegCommands.audioPartsCopyJoinCommand("/c/parts.txt", "/c/joined.mka"))
        assertEquals("concat", args.valueOf("-f"))
        assertEquals("copy", args.valueOf("-c:a"))
        assertEquals("/c/joined.mka", args.last())
    }

    @Test
    fun audioPartsReencodeJoinCommand_trimsEachInputAndJoinsToAac() {
        val a = audio(durationMs = 60_000L, trimStartMs = 5_000L, trimEndMs = 15_000L)
        val b = audio(mimeType = "audio/mpeg", durationMs = 30_000L)
        val args = ffmpegArgs(FfmpegCommands.audioPartsReencodeJoinCommand(listOf("/c/a.m4a" to a, "/c/b.mp3" to b), "/c/j.mka"))
        assertEquals(listOf("-ss", "5.000", "-t", "10.000", "-i", "/c/a.m4a"), args.subList(1, 7))
        assertEquals(listOf("-ss", "0.000", "-t", "30.000", "-i", "/c/b.mp3"), args.subList(7, 13))
        assertTrue(args.valueOf("-filter_complex")!!.endsWith("[c0][c1]concat=n=2:v=0:a=1[aout]"))
        assertEquals("aac", args.valueOf("-c:a"))
    }
}
