package com.khalsatorrent.amazedlr

import android.app.Application
import com.khalsatorrent.amazedlr.download.DownloadManager
import com.khalsatorrent.amazedlr.download.DownloadNotifier
import com.khalsatorrent.amazedlr.sites.YtDlp
import com.khalsatorrent.amazedlr.torrent.Torrents
import java.io.File

class AmazeDlrApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Torrents.folder = File(filesDir, "torrents")
        DownloadNotifier.createChannels(this)
        YtDlp.setup(this)
        // Warm the singleton early so persisted downloads are loaded and sanitized.
        val manager = DownloadManager.get(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            manager.logs.appendNow("crash in ${thread.name}: ${error.stackTraceToString().take(8_000)}")
            previous?.uncaughtException(thread, error)
        }
    }
}
