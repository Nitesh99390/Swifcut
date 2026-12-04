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
                        Toast.makeText(this, "Crash log copied!", Toast.LENGTH_SHORT).show()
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
            .background(AmoledBlack)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SwiftCut Crash Guard", color = Color(0xFFFB7185), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("App safely caught an unexpected error. Copy this log to fix it:", color = TextSecondary, fontSize = 13.sp)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(EditorCard)
                .padding(12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(log, color = TextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                Text("Copy Log")
            }
            Button(
                onClick = onRestart,
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
                modifier = Modifier.weight(1f)
            ) {
                Text("Restart App", fontWeight = FontWeight.Bold)
            }
        }
    }
}
