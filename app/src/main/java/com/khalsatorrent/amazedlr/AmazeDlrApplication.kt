package com.khalsatorrent.amazedlr

import android.app.Application
import com.khalsatorrent.amazedlr.download.DownloadManager
import com.khalsatorrent.amazedlr.download.DownloadNotifier

class AmazeDlrApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DownloadNotifier.createChannels(this)
        // Warm the singleton early so persisted downloads are loaded and sanitized.
        DownloadManager.get(this)
    }
}
