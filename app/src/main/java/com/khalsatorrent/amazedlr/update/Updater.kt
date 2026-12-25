package com.khalsatorrent.amazedlr.update

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.Links
import com.khalsatorrent.amazedlr.network.Failures
import com.khalsatorrent.amazedlr.network.HttpStatusException
import com.khalsatorrent.amazedlr.network.NetworkClients
import com.khalsatorrent.amazedlr.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class UpdateState(
    val checking: Boolean = false,
    /** Last successful check, 0 for never. */
    val checkedAt: Long = 0L,
    val available: AppUpdate? = null,
    /** 0 to 1 while the new version is being downloaded. */
    val progress: Float? = null,
    val error: String? = null,
    /** The user has seen this version and wants it later. */
    val postponed: Boolean = false
)

/**
 * Finds new versions on GitHub and downloads them. Android itself installs the file, asks the
 * user, and only accepts it when it is signed with the same key as the installed app.
 */
class Updater(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("amaze_update", Context.MODE_PRIVATE)
    private val folder = File(appContext.cacheDir, "update")

    private val _state = MutableStateFlow(UpdateState(checkedAt = prefs.getLong(KEY_CHECKED, 0L)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Asks at most twice a day unless [now] is set. Returns false when GitHub could not be reached. */
    suspend fun check(now: Boolean): Boolean {
        val state = _state.value
        if (state.checking || state.progress != null) return true
        if (!now && System.currentTimeMillis() - state.checkedAt < CHECK_INTERVAL_MS) return true
        _state.update { it.copy(checking = true, error = null) }
        val result = fromApi().recoverCatching { fromWebsite().getOrThrow() }
        val found = result.getOrNull()
        AppLog.log { "update check: ${if (result.isFailure) result.exceptionOrNull()?.let(Failures::describe) else found?.version ?: "none"}" }
        if (result.isFailure) {
            _state.update { it.copy(checking = false, error = if (now) "Could not reach GitHub to look for updates" else null) }
            return false
        }
        val at = System.currentTimeMillis()
        // An update that is still waiting is asked about again at the next start.
        prefs.edit().putLong(KEY_CHECKED, if (found == null) at else 0L).apply()
        if (found == null) folder.deleteRecursively()
        _state.update {
            it.copy(checking = false, checkedAt = at, available = found, postponed = !now && found != null && prefs.getString(KEY_LATER, null) == found.version)
        }
        return true
    }

    private suspend fun fromApi(): Result<AppUpdate?> =
        NetworkClients.listClient().newCall(Request.Builder().url(BuildConfig.UPDATE_FEED).header("Accept", "application/vnd.github+json").build())
            .executeCancellable(Dispatchers.IO) { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                AppUpdate.parse(response.body?.string().orEmpty(), BuildConfig.VERSION_NAME)
            }

    /** The API only answers 60 times an hour per address, and mobile networks share addresses. The website always answers. */
    private suspend fun fromWebsite(): Result<AppUpdate?> =
        NetworkClients.listClient().newCall(Request.Builder().url("${Links.PROJECT_REPO}/releases/latest").head().build())
            .executeCancellable(Dispatchers.IO) { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val tag = response.request.url.toString().substringAfter("/releases/tag/", "")
                if (tag.isEmpty()) throw IOException("No release found")
                val version = tag.removePrefix("v")
                if (!AppUpdate.isNewer(version, BuildConfig.VERSION_NAME)) null
                else AppUpdate(version, "", "${Links.PROJECT_REPO}/releases/download/$tag/AmazeDLR-$version.apk", -1L, null)
            }

    fun later() {
        _state.value.available?.let { prefs.edit().putString(KEY_LATER, it.version).apply() }
        _state.update { it.copy(postponed = true, error = null) }
    }

    fun show() = _state.update { it.copy(postponed = false) }

    /** Downloads the new version and returns it for the installer, or null with the reason in [state]. */
    suspend fun download(): Uri? {
        val update = _state.value.available ?: return null
        if (_state.value.progress != null) return null
        val file = File(folder, "AmazeDLR-${update.version}.apk")
        if (!file.exists()) {
            _state.update { it.copy(progress = 0f, error = null) }
            val result = NetworkClients.directDownloadClient().newCall(Request.Builder().url(update.url).build())
                .executeCancellable(Dispatchers.IO) { response ->
                    if (!response.isSuccessful) throw HttpStatusException(response.code)
                    folder.deleteRecursively()
                    folder.mkdirs()
                    val body = response.body ?: throw IOException("Empty file")
                    val total = if (update.bytes > 0L) update.bytes else body.contentLength()
                    val part = File(folder, "update.part")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            received += read
                            if (total > 0L) _state.update { it.copy(progress = (received.toFloat() / total).coerceIn(0f, 1f)) }
                        }
                    }
                    val sum = digest.digest().joinToString("") { "%02x".format(it) }
                    if (update.sha256 != null && sum != update.sha256) throw IOException("The file arrived damaged")
                    if (!isThisApp(part)) throw IOException("The file is not a version of this app")
                    if (!part.renameTo(file)) throw IOException("The file could not be saved")
                }
            _state.update { it.copy(progress = null) }
            result.exceptionOrNull()?.let { error ->
                AppLog.log { "update download failed: ${Failures.describe(error)}" }
                folder.deleteRecursively()
                _state.update { it.copy(error = "The update could not be downloaded: ${Failures.describe(error)}") }
                return null
            }
        }
        return runCatching { FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file) }.getOrNull()
    }

    private fun isThisApp(file: File): Boolean =
        appContext.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName == appContext.packageName

    private companion object {
        const val KEY_CHECKED = "checked_at"
        const val KEY_LATER = "later_version"
        const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    }
}
