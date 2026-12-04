package com.swiftcut.editor.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class ExportForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        const val CHANNEL_ID = "swiftcut_export_channel"
        const val NOTIFICATION_ID = 1001
        const val EXTRA_STAGE = "extra_stage"
        const val EXTRA_PROGRESS = "extra_progress"

        fun updateProgressNotification(context: Context, stage: String, progress: Int) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                ensureChannel(nm)
                nm.notify(NOTIFICATION_ID, buildNotification(context, stage, progress))
            }
        }

        private fun ensureChannel(nm: NotificationManager) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "Video Export",
                        NotificationManager.IMPORTANCE_LOW
                    )
                    nm.createNotificationChannel(channel)
                }
            }
        }

        fun buildNotification(context: Context, stage: String, progress: Int): Notification {
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("SwiftCut Fast Export")
                .setContentText("$stage ($progress%)")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
                .setOngoing(true)
                .setSilent(true)
                .build()
        }
    }

    override fun onCreate() {
        super.onCreate()
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm != null) ensureChannel(nm)
        }
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SwiftCut::ExportWakeLock")?.apply {
                setReferenceCounted(false)
                acquire(30 * 60 * 1000L) // Max 30 min safety timeout
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val stage = intent?.getStringExtra(EXTRA_STAGE) ?: "Exporting video..."
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, 0) ?: 0
        val notification = buildNotification(this, stage, progress)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
