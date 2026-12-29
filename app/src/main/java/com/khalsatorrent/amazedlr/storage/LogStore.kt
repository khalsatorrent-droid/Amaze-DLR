package com.khalsatorrent.amazedlr.storage

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Keeps the diagnostic log in private app storage, in two files of at most 1 MB. It only
 * leaves the phone when the user shares it.
 */
class LogStore(context: Context) {
    private val appContext = context.applicationContext
    private val dir = File(appContext.filesDir, "log")
    private val current = File(dir, "log.txt")
    private val previous = File(dir, "log-previous.txt")
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "amaze-log").apply { isDaemon = true }
    }
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val _size = MutableStateFlow(storedBytes())

    /** Bytes stored, for the settings screen. */
    val size: StateFlow<Long> = _size

    fun setEnabled(enabled: Boolean) {
        if (enabled == (AppLog.sink != null)) return
        AppLog.sink = if (enabled) ::append else null
        if (enabled) append(environment())
    }

    private fun append(line: String) {
        val now = Date()
        writer.execute { runCatching { write("${time.format(now)} $line\n") } }
    }

    private fun write(text: String) {
        dir.mkdirs()
        if (current.length() + text.length > MAX_BYTES) {
            previous.delete()
            current.renameTo(previous)
        }
        current.appendText(text)
        _size.value = storedBytes()
    }

    /** Used when the app crashes: writes at once, because the process is about to end. */
    fun appendNow(text: String) {
        if (AppLog.sink != null) runCatching { write("${time.format(Date())} $text\n") }
    }

    fun clear() {
        writer.execute {
            current.delete()
            previous.delete()
            _size.value = 0L
        }
    }

    /** Puts the whole log into one file that other apps may read, and returns its address. */
    fun export(settings: AppSettings): Uri? = writer.submit<Uri?> {
        runCatching {
            val target = File(appContext.cacheDir, "log/AmazeDLR-log.txt")
            target.parentFile?.mkdirs()
            target.bufferedWriter().use { out ->
                out.appendLine(environment())
                out.appendLine(
                    "settings lanes=${settings.connections} gate=${settings.minProxySpeedMbps} scanLimit=${settings.scanLimit} " +
                        "boost=${settings.boost} boostInBatterySaver=${settings.boostInBatterySaver} proxies=${settings.useProxies} directFallback=${settings.directFallback} wifiOnly=${settings.wifiOnly}"
                )
                for (file in listOf(previous, current)) {
                    if (file.exists()) file.bufferedReader().use { it.copyTo(out) }
                }
            }
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", target)
        }.getOrNull()
    }.get()

    private fun environment() =
        "app version=${BuildConfig.VERSION_NAME} android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL}"

    private fun storedBytes() = current.length() + previous.length()

    private companion object {
        const val MAX_BYTES = 1_000_000L
    }
}
