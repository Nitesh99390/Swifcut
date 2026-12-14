package com.swiftcut.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.ui.components.PrimaryButton
import com.swiftcut.editor.ui.components.SecondaryButton
import com.swiftcut.editor.ui.theme.*

class CrashActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ERROR_LOG = "extra_error_log"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val log = intent.getStringExtra(EXTRA_ERROR_LOG) ?: "Unknown crash occurred."
        setContent {
            SwiftCutTheme {
                CrashScreen(
                    log = log,
                    onCopy = {
                        val cm = getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("SwiftCut Crash Log", log))
                        Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show()
                    },
                    onRestart = {
                        val restart = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        }
                        startActivity(restart)
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun CrashScreen(log: String, onCopy: () -> Unit, onRestart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Night)
            .systemBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SwiftCut stopped", style = SwiftType.Headline, color = Paper)
        Text(
            "Something went wrong and the app had to close. Copy the log below and send it with your bug report, then restart SwiftCut.",
            style = SwiftType.Body,
            color = Mist
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Dusk)
                .padding(12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(log, color = Paper, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            SecondaryButton(text = "Copy log", onClick = onCopy, modifier = Modifier.weight(1f))
            PrimaryButton(text = "Restart SwiftCut", onClick = onRestart, modifier = Modifier.weight(1f))
        }
    }
}
