package com.khalsatorrent.amazedlr

import android.app.Application
import com.khalsatorrent.amazedlr.download.DownloadManager
import com.khalsatorrent.amazedlr.download.DownloadNotifier

class AmazeDlrApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DownloadNotifier.createChannels(this)
        // Warm the singleton early so persisted downloads are loaded and sanitized.
        val manager = DownloadManager.get(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            manager.logs.appendNow("crash in ${thread.name}: ${error.stackTraceToString().take(8_000)}")
            previous?.uncaughtException(thread, error)
        }
    }
}
