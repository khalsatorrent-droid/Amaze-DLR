package com.khalsatorrent.amazedlr.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.storage.StorageManager

object DownloadIntents {
    fun open(context: Context, item: DownloadItem): String? {
        val uri = StorageManager(context).contentUri(item) ?: return "The downloaded file is no longer available"
        return try {
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType)
                clipData = ClipData.newUri(context.contentResolver, item.fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(view, "Open with").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            null
        } catch (_: ActivityNotFoundException) {
            "No app on this device can open this file"
        } catch (_: SecurityException) {
            "Could not get permission to open this file"
        } catch (e: Exception) {
            e.message ?: "Could not open the file"
        }
    }

    fun shareLog(context: Context, uri: Uri): String? = try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Amaze DLR log")
            clipData = ClipData.newUri(context.contentResolver, "Amaze DLR log", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        null
    } catch (_: ActivityNotFoundException) {
        "No app on this device can share the log"
    }

    /** Hands a downloaded version of this app to Android's installer, which asks the user. */
    fun install(context: Context, uri: Uri): String? = try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        null
    } catch (_: ActivityNotFoundException) {
        "This phone has no installer for apps"
    }

    fun share(context: Context, items: List<DownloadItem>): String? {
        val storage = StorageManager(context)
        val uris = items.mapNotNull(storage::contentUri)
        if (uris.isEmpty()) return "The downloaded file is no longer available"
        val name = if (items.size == 1) items.first().fileName else "${uris.size} files"
        return try {
            val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = commonType(items.map { it.mimeType })
                if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first()) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                putExtra(Intent.EXTRA_SUBJECT, name)
                clipData = ClipData.newUri(context.contentResolver, name, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(send, "Share $name").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            null
        } catch (_: ActivityNotFoundException) {
            "No app on this device can share this file"
        } catch (_: SecurityException) {
            "Could not get permission to share this file"
        } catch (e: Exception) {
            e.message ?: "Could not share the file"
        }
    }

    /** One type that covers all of [types], such as that of any picture, because apps offer themselves by it. */
    internal fun commonType(types: List<String>): String =
        types.distinct().singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
}
