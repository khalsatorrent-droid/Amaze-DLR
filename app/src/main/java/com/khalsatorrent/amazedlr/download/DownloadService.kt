package com.khalsatorrent.amazedlr.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        DownloadNotifier.createChannels(this)
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AmazeDLR:downloads").apply {
            setReferenceCounted(false)
            acquire(6L * 60L * 60L * 1000L)
        }
        scope.launch {
            DownloadManager.get(applicationContext).downloads
                .map { list -> list.count { it.status.isActive } }
                .distinctUntilChanged()
                .collect { active ->
                    if (started && active == 0) {
                        stopSelf()
                    } else if (active > 0) {
                        DownloadNotifier.updateProgress(applicationContext, DownloadManager.get(applicationContext).downloads.value)
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        started = true
        val manager = DownloadManager.get(applicationContext)
        val notification = DownloadNotifier.buildProgressNotification(applicationContext, manager.downloads.value)
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, DownloadNotifier.FOREGROUND_ID, notification, foregroundType)

        when (intent?.action) {
            ACTION_START, ACTION_RESUME -> intent.getStringExtra(EXTRA_ID)?.let { manager.start(it) }
            ACTION_PAUSE -> intent.getStringExtra(EXTRA_ID)?.let { manager.pause(it) }
            ACTION_CANCEL -> intent.getStringExtra(EXTRA_ID)?.let { manager.cancel(it) }
            ACTION_PAUSE_ALL -> manager.pauseAll()
            ACTION_RESUME_ALL -> manager.resumeAll()
            ACTION_CANCEL_ALL -> manager.cancelAllActive()
        }
        if (manager.downloads.value.none { it.status.isActive }) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { lock -> if (lock.isHeld) runCatching { lock.release() } }
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.khalsatorrent.amazedlr.action.START"
        const val ACTION_PAUSE = "com.khalsatorrent.amazedlr.action.PAUSE"
        const val ACTION_RESUME = "com.khalsatorrent.amazedlr.action.RESUME"
        const val ACTION_CANCEL = "com.khalsatorrent.amazedlr.action.CANCEL"
        const val ACTION_PAUSE_ALL = "com.khalsatorrent.amazedlr.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.khalsatorrent.amazedlr.action.RESUME_ALL"
        const val ACTION_CANCEL_ALL = "com.khalsatorrent.amazedlr.action.CANCEL_ALL"
        const val EXTRA_ID = "download_id"
    }
}
