package com.swiftcut.editor.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.ExportState
import com.swiftcut.editor.model.VisualType
import com.swiftcut.editor.ui.theme.*
import java.util.Locale

@Composable
fun MediaSourcePickerDialog(
    onDismiss: () -> Unit,
    onPickType: (VisualType) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = EditorCard,
        title = { Text("Choose Visual Source", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { onPickType(VisualType.STATIC_IMAGE) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Static Image (10-Hr Instant Mode)")
                }
                Button(onClick = { onPickType(VisualType.LOOP_VIDEO) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Looping Video (10-Hr Instant)")
                }
                OutlinedButton(onClick = { onPickType(VisualType.STANDARD_VIDEO) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Standard Video (Lossless Cut)")
                }
            }
        },
        confirmButton = {}
    )
}

@Composable
fun ExportStatusDialogs(
    exportState: ExportState,
    context: Context,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    when (val exp = exportState) {
        is ExportState.Running -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = EditorCard,
                title = { Text(if (exp.batchSummary.isNotBlank()) "Processing..." else "Exporting...", color = TextPrimary) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (exp.batchSummary.isNotBlank()) {
                            Text(exp.batchSummary, color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(exp.stage, color = TextSecondary, fontSize = 13.sp)
                        LinearProgressIndicator(
                            progress = { exp.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = AccentCyan
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${exp.progressPercent}%", color = TextPrimary, fontWeight = FontWeight.Bold)
                            if (exp.speedLabel.isNotBlank()) {
                                Text("Speed: ${exp.speedLabel}", color = AccentCyan, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = onCancel) { Text("Cancel", color = Color.Red) } }
            )
        }
        is ExportState.Success -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = EditorCard,
                title = { Text("Export Complete!", color = AccentCyan, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Saved in ${String.format(Locale.US, "%.1f", exp.elapsedSeconds)} seconds! — ${exp.outputPath}",
                        color = TextPrimary,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Row {
                        if (exp.contentUri != null) {
                            TextButton(onClick = {
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = if (exp.isImage) "image/jpeg" else "video/*"
                                    putExtra(Intent.EXTRA_STREAM, exp.contentUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(Intent.createChooser(shareIntent, "Share")) }
                            }) { Text("Share", color = TrackAudioAmber) }
                            TextButton(onClick = {
                                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(exp.contentUri, if (exp.isImage) "image/jpeg" else "video/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(viewIntent) }
                            }) { Text(if (exp.isImage) "Open" else "Play", color = AccentCyan) }
                        }
                        TextButton(onClick = onDismiss) { Text("Done", color = TextPrimary) }
                    }
                }
            )
        }
        is ExportState.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = EditorCard,
                title = { Text("Export Failed", color = Color(0xFFFB7185)) },
                text = { Text(exp.message, color = TextPrimary, fontSize = 12.sp) },
                confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
            )
        }
        ExportState.Idle -> {}
    }
}
