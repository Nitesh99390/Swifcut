package com.swiftcut.editor.ui.components

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.ExportState
import com.swiftcut.editor.model.VisualType
import com.swiftcut.editor.ui.theme.*
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MediaSourcePickerDialog(
    onDismiss: () -> Unit,
    onPickType: (VisualType) -> Unit,
    onPickAudio: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Dusk,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Add media", style = SwiftType.Title.copy(fontSize = 20.sp), color = Paper) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SourceOption(
                    icon = Icons.Outlined.Image,
                    title = "Pictures",
                    body = "One or more pictures. They go in at the playhead, and you choose how long each one shows. The fastest export.",
                    onClick = { onPickType(VisualType.STATIC_IMAGE) }
                )
                SourceOption(
                    icon = Icons.Outlined.MusicNote,
                    title = "Audio",
                    body = "One or more audio files. They play one after another, after any audio already added.",
                    onClick = onPickAudio
                )
                SourceOption(
                    icon = Icons.Outlined.Repeat,
                    title = "Looping clip",
                    body = "A short clip that repeats for as long as the audio runs.",
                    onClick = { onPickType(VisualType.LOOP_VIDEO) }
                )
                SourceOption(
                    icon = Icons.Outlined.Movie,
                    title = "Full video",
                    body = "Cut a video without re-encoding it. Overlays, text and filters are skipped.",
                    onClick = { onPickType(VisualType.STANDARD_VIDEO) }
                )
            }
        },
        confirmButton = {},
        dismissButton = { QuietButton(text = "Cancel", onClick = onDismiss) }
    )
}

@Composable
private fun SourceOption(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = SwiftType.BodyStrong, color = Paper)
            Text(body, style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist)
        }
    }
}

/**
 * Export progress and result. Running and Success take the whole screen (the record ring);
 * an error stays a small dialog. Shown from the app root, so it also appears on Home.
 */
@Composable
fun ExportStatusDialogs(
    exportState: ExportState,
    context: Context,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val fullScreen = exportState is ExportState.Running || exportState is ExportState.Success
    // Keep the last full-screen state on screen while the overlay fades out.
    val lastFullScreen = remember { mutableStateOf<ExportState?>(null) }
    if (fullScreen) SideEffect { lastFullScreen.value = exportState }
    val shown = if (fullScreen) exportState else lastFullScreen.value

    AnimatedVisibility(visible = fullScreen, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Night)
                // Taps must not reach the editor underneath.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .systemBarsPadding()
        ) {
            when (val exp = shown) {
                is ExportState.Running -> {
                    BackHandler {}
                    ExportingScreen(exp, onCancel)
                }
                is ExportState.Success -> {
                    BackHandler(onBack = onDismiss)
                    ExportDoneScreen(exp, context, onDismiss)
                }
                else -> {}
            }
        }
    }

    if (exportState is ExportState.Error) {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Dusk,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Export failed", style = SwiftType.Title.copy(fontSize = 20.sp), color = Paper) },
            text = {
                Text(
                    exportState.message,
                    style = SwiftType.BodySmall,
                    color = Mist,
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                )
            },
            confirmButton = { QuietButton(text = "OK", onClick = onDismiss, color = Marigold) }
        )
    }
}

@Composable
private fun ExportingScreen(exp: ExportState.Running, onCancel: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val elapsedMs = if (exp.startedAtMs > 0L) (now - exp.startedAtMs).coerceAtLeast(0L) else 0L
    val pct = exp.progressPercent.coerceIn(0, 100)
    val timeLeft = if (pct in 3..99 && elapsedMs >= 3_000L) {
        formatClock(elapsedMs * (100 - pct) / pct)
    } else if (pct >= 100) {
        "0:00"
    } else {
        "Estimating"
    }

    FullScreenColumn {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Exporting", style = SwiftType.Headline, color = Paper)
            if (exp.batchSummary.isNotBlank()) {
                Text(
                    exp.batchSummary,
                    style = SwiftType.Body,
                    color = Mist,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        GrooveRing(
            progress = pct / 100f,
            done = false,
            modifier = Modifier
                .size(280.dp)
                .semantics { contentDescription = "$pct percent done" }
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("$pct%", style = SwiftType.BigNumber, color = Paper)
                speedText(exp.speedLabel)?.let {
                    Text(it, style = SwiftType.BodyStrong.copy(fontSize = 15.sp, fontFeatureSettings = "tnum"), color = Marigold)
                }
            }
        }

        Text(
            exp.stage.trimEnd('.'),
            style = SwiftType.BodyStrong.copy(fontSize = 18.sp, lineHeight = 24.sp),
            color = Paper,
            textAlign = TextAlign.Center
        )

        FactsCard(
            facts = listOf(
                "Time spent" to (if (exp.startedAtMs > 0L) formatClock(elapsedMs) else "Just started"),
                "Time left" to timeLeft
            )
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.NotificationsNone, contentDescription = null, tint = Mist, modifier = Modifier.size(20.dp))
            Text(
                "You can close SwiftCut. The export keeps running and you get a notification when it is done.",
                style = SwiftType.BodySmall,
                color = Mist
            )
        }

        Spacer(Modifier.weight(1f))
        DangerOutlineButton(text = "Cancel export", onClick = onCancel, modifier = Modifier.fillMaxWidth())
    }
}

/** Fills the screen so the last button sits at the bottom, and scrolls on short screens. */
@Composable
private fun FullScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            content = content
        )
    }
}

/** "212× real time" from the engine's "212.3x"; null while there is no speed yet. */
private fun speedText(label: String): String? {
    if (label.isBlank()) return null
    val n = label.trim().removeSuffix("x").toDoubleOrNull() ?: return label
    return if (n >= 10) "${n.roundToInt()}× real time" else String.format(Locale.US, "%.1f× real time", n)
}

@Composable
private fun ExportDoneScreen(exp: ExportState.Success, context: Context, onDismiss: () -> Unit) {
    val isFolder = exp.outputPath.endsWith("/") || !exp.outputPath.contains('/')
    val title = when {
        exp.isImage -> "Picture saved"
        exp.outputPath.endsWith("/") -> "Videos saved"
        else -> "Video saved"
    }
    val mime = if (exp.isImage) "image/jpeg" else "video/*"

    FullScreenColumn {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = SwiftType.Headline, color = Paper)
            Text(exp.outputPath, style = SwiftType.Body, color = Mist, textAlign = TextAlign.Center)
        }

        GrooveRing(progress = 1f, done = true, modifier = Modifier.size(280.dp)) {
            Icon(Icons.Default.Check, contentDescription = null, tint = Ink, modifier = Modifier.size(88.dp))
        }

        FactsCard(
            facts = buildList {
                add("Export took" to formatTook(exp.elapsedSeconds))
                if (!isFolder) add("Folder" to exp.outputPath.substringBeforeLast('/'))
            }
        )

        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (exp.contentUri != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    PrimaryButton(
                        text = if (exp.isImage) "Open" else "Play",
                        icon = Icons.Default.PlayArrow.takeIf { !exp.isImage },
                        onClick = {
                            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(exp.contentUri, mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(viewIntent) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryButton(
                        text = "Share",
                        icon = Icons.Default.Share,
                        onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = mime
                                putExtra(Intent.EXTRA_STREAM, exp.contentUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(Intent.createChooser(shareIntent, "Share")) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                QuietButton(text = "Done", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
            } else {
                PrimaryButton(text = "Done", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
