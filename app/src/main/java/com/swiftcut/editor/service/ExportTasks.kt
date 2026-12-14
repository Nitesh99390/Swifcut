package com.swiftcut.editor.service

import android.net.Uri
import com.swiftcut.editor.engine.FastRenderEngine
import com.swiftcut.editor.model.AudioClip
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.model.ExportState

/** Callback a task uses to report where it is. */
typealias ExportProgress = (ExportState.Running) -> Unit

/**
 * One export job, run by [ExportForegroundService].
 *
 * [work] gets the shared render engine and a progress callback, and returns the state to show
 * when it ends: Success, Error, or Idle when it was cancelled. Tasks are built from a snapshot
 * of the editor, so they hold no reference to a screen or ViewModel and can outlive both.
 */
class ExportTask(
    val firstStage: String,
    val summary: String = "",
    val errorLabel: String = "Export error",
    val work: suspend (engine: FastRenderEngine, progress: ExportProgress) -> ExportState
)

object ExportTasks {

    /** The normal single export: the pictures (or one video) with every audio part, back to back. */
    fun single(state: EditorUiState): ExportTask {
        val visual = state.visualClip
        val audio = state.audioClip
        val audioParts = state.audioParts
        val pictures = state.pictureSpans
        val bgm = state.bgmClip
        val stickers = state.stickers
        val textLayers = state.textLayers
        val settings = state.exportSettings
        return ExportTask(firstStage = "Starting fast export...") { engine, progress ->
            engine.exportProject(
                visual = visual,
                audio = audio,
                bgm = bgm,
                stickers = stickers,
                textLayers = textLayers,
                settings = settings,
                pictures = pictures,
                audioParts = audioParts,
                onProgress = { stage, pct, speed -> progress(ExportState.Running(stage, pct, speed)) }
            ).toExportState()
        }
    }

    /** Batch Queue: one video per queued audio file, all with the same visual and overlays. */
    fun batch(state: EditorUiState): ExportTask {
        val visual = state.visualClip
        val bgm = state.bgmClip
        val stickers = state.stickers
        val textLayers = state.textLayers
        val settings = state.exportSettings
        val mainAudio = state.audioClip
        val queue = state.batchQueue
        val total = queue.size

        return ExportTask(
            firstStage = "Batch Queue (1/$total)...",
            summary = "Episode 1 / $total",
            errorLabel = "Batch error"
        ) task@{ engine, progress ->
            val batchStart = System.currentTimeMillis()
            var successCount = 0
            var lastUri: Uri? = null

            for ((idx, item) in queue.withIndex()) {
                val epNum = idx + 1
                val batchLabel = "Episode $epNum / $total • ${item.displayName}"
                val epAudio = AudioClip(
                    uri = item.uri,
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    durationMs = item.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = item.durationMs,
                    volume = mainAudio?.volume ?: 1.0f,
                    fadeInSec = mainAudio?.fadeInSec ?: 0,
                    fadeOutSec = mainAudio?.fadeOutSec ?: 0
                )
                val epSettings = settings.copy(
                    outputFileName = item.displayName.substringBeforeLast('.').ifBlank { "SwiftCut_Ep_$epNum" }
                )

                val outcome = engine.exportProject(
                    visual = visual,
                    audio = epAudio,
                    bgm = bgm,
                    stickers = stickers,
                    textLayers = textLayers,
                    settings = epSettings,
                    onProgress = { stage, pct, speed ->
                        val overallPct = (((idx * 100) + pct) / total).coerceIn(0, 99)
                        progress(ExportState.Running(stage, overallPct, speed, batchLabel))
                    }
                )

                when (outcome) {
                    is FastRenderEngine.RenderOutcome.Success -> {
                        successCount++
                        lastUri = outcome.contentUri
                    }
                    is FastRenderEngine.RenderOutcome.Cancelled -> return@task ExportState.Idle
                    is FastRenderEngine.RenderOutcome.Failure -> return@task ExportState.Error(
                        "Failed on Episode $epNum (${item.displayName}): ${outcome.reason}"
                    )
                }
            }

            ExportState.Success(
                outputPath = "$successCount/$total videos saved to Movies/SwiftCut/",
                contentUri = lastUri,
                elapsedSeconds = (System.currentTimeMillis() - batchStart) / 1000.0
            )
        }
    }

    /** Chapter Joiner: merge every queued chapter into one long video. */
    fun mergedChapters(state: EditorUiState): ExportTask {
        val visual = state.visualClip
        val bgm = state.bgmClip
        val stickers = state.stickers
        val textLayers = state.textLayers
        val settings = state.exportSettings
        val chapters = state.chapterQueue
        val summary = "Chapters Merge (${chapters.size})"

        return ExportTask(
            firstStage = "Joining chapters...",
            summary = "Merging ${chapters.size} chapters",
            errorLabel = "Merge error"
        ) { engine, progress ->
            engine.exportMergedChapters(
                visual = visual,
                chapters = chapters,
                bgm = bgm,
                stickers = stickers,
                textLayers = textLayers,
                settings = settings,
                onProgress = { stage, pct, speed -> progress(ExportState.Running(stage, pct, speed, summary)) }
            ).toExportState()
        }
    }
}

internal fun FastRenderEngine.RenderOutcome.toExportState(isImage: Boolean = false): ExportState = when (this) {
    is FastRenderEngine.RenderOutcome.Success -> ExportState.Success(outputPath, contentUri, elapsedSec, isImage)
    is FastRenderEngine.RenderOutcome.Failure -> ExportState.Error(reason)
    FastRenderEngine.RenderOutcome.Cancelled -> ExportState.Idle
}
