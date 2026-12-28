package com.khalsatorrent.amazedlr.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.khalsatorrent.amazedlr.MainActivity
import com.khalsatorrent.amazedlr.R
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.WaitReason
import com.khalsatorrent.amazedlr.storage.StorageManager

object DownloadNotifier {
    const val FOREGROUND_ID = 1001
    private const val CHANNEL_DOWNLOADS = "amaze_downloads"
    private const val CHANNEL_COMPLETED = "amaze_completed"
    private const val CHANNEL_ERRORS = "amaze_errors"
    private const val ACCENT = 0xFF5EF2C2.toInt()

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val downloads = NotificationChannel(
            CHANNEL_DOWNLOADS,
            context.getString(R.string.channel_downloads_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.channel_downloads_description)
            setShowBadge(false)
        }
        val completed = NotificationChannel(
            CHANNEL_COMPLETED,
            context.getString(R.string.channel_completed_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.channel_completed_description)
        }
        val errors = NotificationChannel(
            CHANNEL_ERRORS,
            context.getString(R.string.channel_errors_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.channel_errors_description)
        }
        manager.createNotificationChannels(listOf(downloads, completed, errors))
    }

    fun buildProgressNotification(context: Context, items: List<DownloadItem>): Notification {
        val active = items.filter { it.status.isActive }
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ACCENT)
            .setContentIntent(openAppIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (active.isEmpty()) {
            val waiting = items.filter { it.status == DownloadStatus.WAITING && it.wait != WaitReason.TIME }
            if (waiting.isEmpty()) {
                return builder
                    .setContentTitle("Amaze DLR")
                    .setContentText("Preparing download…")
                    .setProgress(0, 0, true)
                    .build()
            }
            val text = when {
                waiting.any { it.wait == WaitReason.WIFI } -> "Starts when Wi-Fi is connected"
                waiting.any { it.wait == WaitReason.CHARGING } -> "Starts when the phone charges"
                waiting.any { it.wait == WaitReason.HOURS } -> "Starts in your download hours"
                else -> "Trying again shortly"
            }
            return builder
                .setContentTitle(if (waiting.size == 1) waiting.first().fileName else "${waiting.size} downloads are waiting")
                .setContentText(text)
                .addAction(android.R.drawable.ic_media_pause, "Pause all", serviceAction(context, DownloadService.ACTION_PAUSE_ALL, null, 4))
                .build()
        }

        if (active.size == 1) {
            val item = active.first()
            val percent = (item.progressFraction * 100f).toInt().coerceIn(0, 100)
            val text = when (item.status) {
                DownloadStatus.PROBING -> "Reading file info from server…"
                DownloadStatus.SCANNING -> "Hunting proxies ≥ ${Format.formatMbps(item.minProxySpeedMbps)} • tested ${item.scanTested}/${item.scanTotal.ifZero("…")} • found ${item.proxiesFound}"
                DownloadStatus.QUEUED -> "Queued"
                DownloadStatus.DOWNLOADING -> if (item.totalBytes > 0L) {
                    "$percent% • ${Format.formatSpeed(item.speedBps)} • ${Format.formatBytes(item.downloadedBytes)} / ${Format.formatBytes(item.totalBytes)}"
                } else {
                    "${Format.formatSpeed(item.speedBps)} • ${Format.formatBytes(item.downloadedBytes)}"
                }
                DownloadStatus.PAUSED -> "Paused • $percent%"
                DownloadStatus.WAITING -> "Waiting"
                DownloadStatus.COMPLETED -> "Complete"
                DownloadStatus.FAILED -> item.error ?: "Failed"
            }
            builder.setContentTitle(item.fileName)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSubText("Amaze DLR")
            if (item.totalBytes > 0L && item.status != DownloadStatus.PROBING && item.status != DownloadStatus.SCANNING) {
                builder.setProgress(100, percent, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            if (item.status == DownloadStatus.PAUSED) {
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    "Resume",
                    serviceAction(context, DownloadService.ACTION_RESUME, item.id, 1)
                )
            } else {
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    "Pause",
                    serviceAction(context, DownloadService.ACTION_PAUSE, item.id, 2)
                )
            }
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                serviceAction(context, DownloadService.ACTION_CANCEL, item.id, 3)
            )
            return builder.build()
        }

        val totalSpeed = active.sumOf { it.speedBps }
        val totalDownloaded = active.sumOf { it.downloadedBytes }
        val totalBytes = active.sumOf { if (it.totalBytes > 0L) it.totalBytes else 0L }
        val allKnown = active.all { it.totalBytes > 0L }
        val percent = if (allKnown && totalBytes > 0L) ((totalDownloaded.toDouble() / totalBytes) * 100.0).toInt().coerceIn(0, 100) else 0
        val text = if (allKnown) {
            "${Format.formatSpeed(totalSpeed)} • ${Format.formatBytes(totalDownloaded)} / ${Format.formatBytes(totalBytes)}"
        } else {
            "${Format.formatSpeed(totalSpeed)} • ${Format.formatBytes(totalDownloaded)} downloaded"
        }
        builder.setContentTitle("Downloading ${active.size} files")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText("Amaze DLR")
        if (allKnown) builder.setProgress(100, percent, false) else builder.setProgress(0, 0, true)
        val anyRunning = active.any { it.status != DownloadStatus.PAUSED }
        if (anyRunning) {
            builder.addAction(
                android.R.drawable.ic_media_pause,
                "Pause all",
                serviceAction(context, DownloadService.ACTION_PAUSE_ALL, null, 4)
            )
        } else {
            builder.addAction(
                android.R.drawable.ic_media_play,
                "Resume all",
                serviceAction(context, DownloadService.ACTION_RESUME_ALL, null, 5)
            )
        }
        return builder.build()
    }

    fun updateProgress(context: Context, items: List<DownloadItem>) {
        runCatching {
            NotificationManagerCompat.from(context).notify(FOREGROUND_ID, buildProgressNotification(context, items))
        }
    }

    fun showCompleted(context: Context, item: DownloadItem) {
        val storage = StorageManager(context)
        val uri = storage.contentUri(item)
        val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETED)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ACCENT)
            .setContentTitle("Download complete")
            .setContentText("${item.fileName} • ${Format.formatBytes(item.totalBytes)}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("${item.fileName} • ${Format.formatBytes(item.totalBytes)}" + item.savedTo?.let { "\nSaved to $it" }.orEmpty()))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
        if (uri != null) {
            val open = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pending = PendingIntent.getActivity(
                context,
                item.id.hashCode() + 11,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_view, "Open", pending)
        }
        runCatching {
            NotificationManagerCompat.from(context).notify(item.id.hashCode(), builder.build())
        }
    }

    fun showFailed(context: Context, item: DownloadItem) {
        val builder = NotificationCompat.Builder(context, CHANNEL_ERRORS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFF6B6B.toInt())
            .setContentTitle("Download failed")
            .setContentText("${item.fileName} • ${item.error ?: "Unknown error"}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("${item.fileName}\n${item.error ?: "Unknown error"}"))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
        runCatching {
            NotificationManagerCompat.from(context).notify(item.id.hashCode(), builder.build())
        }
    }

    fun cancel(context: Context, id: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(id.hashCode()) }
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceAction(context: Context, action: String, id: String?, requestOffset: Int): PendingIntent {
        val intent = Intent(context, DownloadService::class.java).apply {
            this.action = action
            if (id != null) putExtra(DownloadService.EXTRA_ID, id)
        }
        val requestCode = ((id?.hashCode() ?: 0) * 31) + requestOffset
        return PendingIntent.getForegroundService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun Int.ifZero(fallback: String): String = if (this <= 0) fallback else this.toString()
}
