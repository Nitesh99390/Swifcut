package com.swiftcut.editor

import android.app.Application
import android.content.Intent
import android.os.Build
import coil.ImageLoader
import com.swiftcut.editor.service.ExportForegroundService
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

class SwiftCutApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        val procName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getProcessName() else ""
        if (!procName.endsWith(":crash_reporter")) {
            installGlobalCrashHandler()
            // A fresh process has no export running, so any progress notification still showing
            // was left behind by an earlier process (killed, crashed, or updated mid-export).
            ExportForegroundService.removeProgressNotification(this)
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }

    private fun installGlobalCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stackTrace = sw.toString()
                val intent = Intent(this, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra(CrashActivity.EXTRA_ERROR_LOG, stackTrace)
                }
                startActivity(intent)
                Thread.sleep(300)
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            } catch (_: Throwable) {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
