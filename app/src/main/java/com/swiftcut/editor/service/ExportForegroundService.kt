package com.swiftcut.editor.service

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.swiftcut.editor.MainActivity
import com.swiftcut.editor.R
import com.swiftcut.editor.model.ExportState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs exports. The work lives here, not in the editor's ViewModel, so closing the editor or
 * swiping SwiftCut out of Recents no longer cancels a long render.
 *
 * Start it through [ExportController.start]. It runs one [ExportTask] at a time and stops
 * itself when the task ends.
 */
class ExportForegroundService : Service() {

    companion object {
        private const val TAG = "SwiftCutExport"
        private const val PROGRESS_CHANNEL_ID = "swiftcut_export_channel"
        private const val RESULT_CHANNEL_ID = "swiftcut_export_result_channel"
        internal const val PROGRESS_NOTIFICATION_ID = 1001
        private const val RESULT_NOTIFICATION_ID = 1002
        private const val ACTION_START = "com.swiftcut.editor.action.START_EXPORT"
        private const val ACTION_CANCEL = "com.swiftcut.editor.action.CANCEL_EXPORT"
        private const val NOTIFY_INTERVAL_MS = 500L

        // Safety net only: the lock is released as soon as the export ends. Long enough for a
        // multi-episode batch on Android 14 and older, which have no foreground-service time limit.
        private const val WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        internal fun startIntent(context: Context): Intent =
            Intent(context, ExportForegroundService::class.java).setAction(ACTION_START)

        private fun cancelIntent(context: Context): Intent =
            Intent(context, ExportForegroundService::class.java).setAction(ACTION_CANCEL)

        /**
         * Removes a progress notification that no export owns any more. On some phones the last
         * "Saving… 97%" update stayed on screen long after the export had finished.
         */
        internal fun removeProgressNotification(context: Context) {
            runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(PROGRESS_NOTIFICATION_ID) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        runCatching { notificationManager()?.let(::ensureChannels) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            ExportController.cancel()
            // A running task stops the service itself once its coroutine unwinds.
            if (currentJob == null) stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val task = ExportController.takePendingTask()
        // Every startForegroundService() must be answered with startForeground(), even when the
        // task was cancelled before we got here, or Android crashes the app.
        enterForeground(task)
        if (task == null) {
            if (currentJob == null) stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        runTask(task)
        return START_NOT_STICKY
    }

    private fun runTask(task: ExportTask) {
        acquireWakeLock()
        val engine = ExportController.engine(this)
        val notifier = ProgressNotifier(task)

        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            var result: ExportState = ExportState.Idle
            try {
                result = task.work(engine) { running ->
                    ExportController.reportProgress(task, running)
                    notifier.offer(running)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                result = ExportState.Error("${task.errorLabel}: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                notifier.close()
                if (result !is ExportState.Success) {
                    // A cancelled or failed export can leave gigabytes of half-made files in the cache.
                    // Done before the task is marked finished, so a new export can't start meanwhile.
                    withContext(NonCancellable + Dispatchers.IO) { runCatching { engine.discardTempFiles() } }
                }
                onTaskEnded(task, coroutineContext.job, result)
            }
        }
        currentJob = job
        ExportController.attach(job)
        job.start()
    }

    /** Runs on the main thread when a task's coroutine ends for any reason. */
    private fun onTaskEnded(task: ExportTask, job: Job, result: ExportState) {
        val shown = ExportController.finish(task, job, result)
        if (currentJob !== job) {
            // The service already stopped this task (timeout or destroy); still make sure its
            // progress notification is gone.
            removeProgressNotification(this)
            return
        }
        currentJob = null
        stopForegroundAndSelf()
        if (shown) postResultNotification(result)
    }

    /**
     * Android 15+ gives dataSync and mediaProcessing services about 6 hours per 24 hours. When that
     * runs out the service has a few seconds to stop, or the system crashes the app.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val job = currentJob
        currentJob = null
        val message = "Android paused this export after its 6-hour background limit. " +
            "Open SwiftCut and start the export again."
        if (ExportController.fail(message)) postResultNotification(ExportState.Error(message))
        job?.cancel()
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        removeProgressNotification(this)
        currentJob?.let { job ->
            currentJob = null
            ExportController.fail("Android stopped the export before it finished. Please try again.")
            job.cancel()
        }
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun enterForeground(task: ExportTask?) {
        val running = ExportController.state.value as? ExportState.Running
        val notification = buildProgressNotification(
            stage = running?.stage ?: task?.firstStage ?: "Preparing export...",
            percent = running?.progressPercent ?: 0,
            summary = running?.batchSummary ?: task?.summary.orEmpty()
        )
        val type = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        try {
            ServiceCompat.startForeground(this, PROGRESS_NOTIFICATION_ID, notification, type)
        } catch (t: Throwable) {
            // The export still runs while SwiftCut is on screen; it just can't outlive the app.
            Log.w(TAG, "Could not enter the foreground", t)
        }
    }

    /**
     * Posts a task's progress to its notification. Progress arrives on FFmpeg's and IO threads; all
     * posting happens on the main thread, the same thread that ends the task, so no update can
     * land after the task ended and the notification was removed. Only the newest update is kept,
     * and at most one is posted every [NOTIFY_INTERVAL_MS] (Android drops apps that post faster).
     */
    private inner class ProgressNotifier(private val task: ExportTask) {
        private val latest = AtomicReference<ExportState.Running?>(null)
        private val scheduled = AtomicBoolean(false)
        private val flushRunnable = Runnable { flush() }
        private var open = true
        private var lastPostMs = 0L

        /** Any thread. */
        fun offer(running: ExportState.Running) {
            latest.set(running)
            if (scheduled.compareAndSet(false, true)) mainHandler.post(flushRunnable)
        }

        /** Main thread, when the task ends. Nothing is posted after this. */
        fun close() {
            open = false
            mainHandler.removeCallbacks(flushRunnable)
        }

        private fun flush() {
            scheduled.set(false)
            if (!open || !ExportController.isActive(task)) return
            val running = latest.get() ?: return
            val wait = NOTIFY_INTERVAL_MS - (SystemClock.elapsedRealtime() - lastPostMs)
            if (wait > 0) {
                if (scheduled.compareAndSet(false, true)) mainHandler.postDelayed(flushRunnable, wait)
                return
            }
            lastPostMs = SystemClock.elapsedRealtime()
            runCatching {
                notificationManager()?.notify(
                    PROGRESS_NOTIFICATION_ID,
                    buildProgressNotification(running.stage, running.progressPercent, running.batchSummary)
                )
            }
        }
    }

    private fun buildProgressNotification(stage: String, percent: Int, summary: String): Notification {
        val clamped = percent.coerceIn(0, 100)
        return NotificationCompat.Builder(this, PROGRESS_CHANNEL_ID)
            .setContentTitle(summary.ifBlank { "SwiftCut Fast Export" })
            .setContentText("$stage ($clamped%)")
            .setSmallIcon(R.drawable.ic_stat_swiftcut)
            .setProgress(100, clamped, clamped <= 0)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "Cancel", cancelPendingIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Tells the user how the export ended, but only when SwiftCut isn't already on screen showing it. */
    private fun postResultNotification(result: ExportState) {
        if (isAppInForeground()) return
        val (title, text, icon) = when (result) {
            is ExportState.Success -> Triple("Video saved", result.outputPath, R.drawable.ic_stat_swiftcut)
            is ExportState.Error -> Triple("Export failed", result.message, android.R.drawable.stat_notify_error)
            else -> return
        }
        val notification = NotificationCompat.Builder(this, RESULT_CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text.take(200))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1000)))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        runCatching { notificationManager()?.notify(RESULT_NOTIFICATION_ID, notification) }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun cancelPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this, 1, cancelIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun isAppInForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun stopForegroundAndSelf() {
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // stopForeground alone is not enough on every phone: cancel the notification by id too,
        // and also when the service was never in the foreground (startForeground failed).
        removeProgressNotification(this)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = runCatching {
            getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SwiftCut::ExportWakeLock")
                ?.apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
        }.getOrNull()
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun notificationManager(): NotificationManager? = getSystemService(NotificationManager::class.java)

    private fun ensureChannels(nm: NotificationManager) {
        nm.createNotificationChannel(
            NotificationChannel(PROGRESS_CHANNEL_ID, "Video Export", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(RESULT_CHANNEL_ID, "Finished exports", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tells you when an export finishes or fails while SwiftCut is closed."
            }
        )
    }
}
