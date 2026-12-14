package com.swiftcut.editor.service

import android.content.Context
import androidx.core.content.ContextCompat
import com.swiftcut.editor.engine.FastRenderEngine
import com.swiftcut.editor.model.ExportState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide owner of the current export.
 *
 * The export runs inside [ExportForegroundService], not in a ViewModel, so it keeps going when
 * the user leaves the editor or swipes SwiftCut out of Recents. Screens read [state] and ask to
 * start or cancel; when the app is reopened mid-export they pick the progress back up from here.
 */
object ExportController {

    enum class StartResult { STARTED, BUSY, FAILED }

    private val lock = Any()
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state.asStateFlow()

    /** The task whose progress is on screen. Null once it ends or is cancelled. */
    private var activeTask: ExportTask? = null

    /** When [activeTask] started, stamped on every progress update for the "Time spent" readout. */
    private var activeStartedAtMs = 0L

    /** Handed to the service the next time it starts. */
    private var pendingTask: ExportTask? = null

    /** The coroutine running [activeTask] inside the service. */
    private var runningJob: Job? = null

    @Volatile
    private var sharedEngine: FastRenderEngine? = null

    /** One render engine for the whole process, shared by the service and thumbnail renders. */
    fun engine(context: Context): FastRenderEngine =
        sharedEngine ?: synchronized(lock) {
            sharedEngine ?: FastRenderEngine(context.applicationContext).also { sharedEngine = it }
        }

    /** Starts [task] in the foreground service. Refuses while another export is still running or stopping. */
    fun start(context: Context, task: ExportTask): StartResult {
        synchronized(lock) {
            if (activeTask != null || runningJob?.isActive == true) return StartResult.BUSY
            activeTask = task
            pendingTask = task
            activeStartedAtMs = System.currentTimeMillis()
            _state.value = ExportState.Running(task.firstStage, 0, "", task.summary, activeStartedAtMs)
        }
        val app = context.applicationContext
        return try {
            ContextCompat.startForegroundService(app, ExportForegroundService.startIntent(app))
            StartResult.STARTED
        } catch (t: Throwable) {
            synchronized(lock) {
                pendingTask = null
                if (activeTask === task) {
                    activeTask = null
                    _state.value = ExportState.Error(
                        "Could not start the export service: ${t.message ?: t.javaClass.simpleName}"
                    )
                }
            }
            StartResult.FAILED
        }
    }

    fun cancel() {
        val job = synchronized(lock) {
            pendingTask = null
            activeTask = null
            if (_state.value is ExportState.Running) _state.value = ExportState.Idle
            runningJob
        }
        job?.cancel()
        runCatching { sharedEngine?.cancelAll() }
    }

    /** Shows a state that does not come from the service, such as a validation error or a thumbnail render. */
    fun showResult(result: ExportState) {
        synchronized(lock) {
            if (activeTask == null) _state.value = result
        }
    }

    fun dismissResult() {
        synchronized(lock) {
            if (activeTask == null) _state.value = ExportState.Idle
        }
    }

    internal fun takePendingTask(): ExportTask? = synchronized(lock) {
        pendingTask.also { pendingTask = null }
    }

    internal fun attach(job: Job) {
        synchronized(lock) { runningJob = job }
    }

    internal fun isActive(task: ExportTask): Boolean = synchronized(lock) { activeTask === task }

    internal fun reportProgress(task: ExportTask, running: ExportState.Running) {
        synchronized(lock) {
            if (activeTask === task) _state.value = running.copy(startedAtMs = activeStartedAtMs)
        }
    }

    /**
     * Removes the export progress notification if no export is running or starting. Called when
     * SwiftCut comes to the screen, so a notification that a phone failed to remove goes away.
     */
    fun clearStaleNotification(context: Context) {
        val idle = synchronized(lock) { activeTask == null && pendingTask == null && runningJob?.isActive != true }
        if (idle) ExportForegroundService.removeProgressNotification(context.applicationContext)
    }

    /** Called by the service when [task]'s coroutine has ended. Returns true if [result] is now on screen. */
    internal fun finish(task: ExportTask, job: Job, result: ExportState): Boolean {
        synchronized(lock) {
            if (runningJob === job) runningJob = null
            if (activeTask !== task) return false
            activeTask = null
            _state.value = result
            return true
        }
    }

    /** Ends the active export with [message], e.g. when Android stops the service. Returns true if one was active. */
    internal fun fail(message: String): Boolean {
        synchronized(lock) {
            pendingTask = null
            if (activeTask == null) return false
            activeTask = null
            _state.value = ExportState.Error(message)
            return true
        }
    }
}
