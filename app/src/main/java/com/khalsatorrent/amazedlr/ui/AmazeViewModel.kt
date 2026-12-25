package com.khalsatorrent.amazedlr.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khalsatorrent.amazedlr.browser.Browser
import com.khalsatorrent.amazedlr.browser.BrowserStore
import com.khalsatorrent.amazedlr.browser.HostBlocker
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.Batch
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.download.DownloadAlarms
import com.khalsatorrent.amazedlr.download.DownloadManager
import com.khalsatorrent.amazedlr.network.BlockListClient
import com.khalsatorrent.amazedlr.platform.DownloadIntents
import com.khalsatorrent.amazedlr.ui.screens.DownloadActions
import com.khalsatorrent.amazedlr.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AmazeViewModel(application: Application) : AndroidViewModel(application) {
    private val manager = DownloadManager.get(application)

    val downloads = manager.downloads
    val settings = manager.settings
    val proxyScan = manager.proxyScan

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private val updater = Updater(application)
    val update = updater.state

    init {
        if (settings.value.checkUpdates) viewModelScope.launch { updater.check(now = false) }
    }

    fun checkForUpdate() {
        viewModelScope.launch { updater.check(now = true) }
    }

    fun showUpdate() = updater.show()

    fun postponeUpdate() = updater.later()

    fun installUpdate() {
        viewModelScope.launch {
            val file = updater.download() ?: return@launch
            DownloadIntents.install(getApplication(), file)?.let(::message)
        }
    }

    val browser by lazy {
        Browser(application, BrowserStore(application), { settings.value }, { _messages.trySend(it) }).also(::loadBlockList)
    }
    private var browserUsed = false

    init {
        manager.startDue()
    }

    /** Uses the saved list at once and fetches a new one when it is older than a week. */
    private fun loadBlockList(browser: Browser) {
        browserUsed = true
        viewModelScope.launch(Dispatchers.IO) {
            val file = browser.store.blockList
            fun load() = runCatching { file.useLines { HostBlocker(it) } }.getOrNull()?.let { browser.blocker = it }
            if (file.exists()) load()
            if (System.currentTimeMillis() - browser.store.data.value.blockListAt < BLOCK_LIST_MAX_AGE_MS && file.exists()) return@launch
            val names = BlockListClient.fetch() ?: return@launch
            runCatching { file.writeText(names.joinToString("\n")) }.onSuccess {
                browser.store.change { it.copy(blockListAt = System.currentTimeMillis()) }
                load()
            }
        }
    }

    override fun onCleared() {
        if (browserUsed) browser.destroy()
    }

    val actions = DownloadActions(
        rename = { id, name -> if (!manager.rename(id, name)) _messages.trySend("The file could not be renamed") },
        replaceLink = manager::replaceLink,
        schedule = ::schedule,
        checksums = { id -> withContext(Dispatchers.IO) { manager.checksums(id) } },
        deleteWithFile = manager::deleteWithFile
    )

    private fun schedule(id: String, at: Long) {
        manager.schedule(id, at)
        tellSchedule(at)
    }

    private fun tellSchedule(at: Long) {
        val inexact = if (DownloadAlarms.isExact(getApplication())) "" else " Android may delay it a little; allow \"Alarms & reminders\" for this app to be exact."
        _messages.trySend("Starts ${Format.formatDate(at)}.$inexact")
    }

    /** One or more links, each with at most one number range such as [01-20]. */
    fun enqueueAll(text: String, startAt: Long): Boolean {
        val links = Batch.links(text)
        if (links.isEmpty()) {
            _messages.trySend("That doesn't look like a valid http(s) link")
            return false
        }
        manager.enqueueAll(links.map { DownloadRequest(it, startAt = startAt) })
        if (startAt > 0L) tellSchedule(startAt)
        else _messages.trySend(if (links.size == 1) "Download added — probing file info…" else "Download added: ${links.size} files")
        return true
    }

    fun enqueue(request: DownloadRequest) {
        manager.enqueue(request)
        _messages.trySend("Download started. You can keep browsing.")
    }

    fun enqueue(raw: String, source: String? = null): Boolean {
        val normalized = Format.normalizeUrl(raw)
        if (normalized == null) {
            _messages.trySend("That doesn't look like a valid http(s) link")
            return false
        }
        manager.enqueue(DownloadRequest(normalized))
        _messages.trySend(
            if (source != null) "$source link added — probing file info…"
            else "Download added — probing file info…"
        )
        return true
    }

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                if (text.isNullOrBlank()) {
                    _messages.trySend("Nothing to download in that share")
                } else {
                    enqueue(text, "Shared")
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.dataString
                if (data.isNullOrBlank()) {
                    _messages.trySend("That link could not be opened")
                } else {
                    enqueue(data, "Opened")
                }
            }
        }
    }

    fun message(text: String) {
        _messages.trySend(text)
    }

    fun start(id: String) = manager.start(id)
    fun pause(id: String) = manager.pause(id)
    fun cancel(id: String) = manager.cancel(id)
    fun removeRecord(id: String) = manager.removeRecord(id)
    fun clearCompleted() = manager.clearCompleted()
    fun pauseAll() = manager.pauseAll()
    fun resumeAll() = manager.resumeAll()
    fun scanProxyPool() = manager.scanProxyPool()
    fun updateSettings(settings: AppSettings) = manager.updateSettings(settings)

    val logSize = manager.logs.size

    fun shareLog() {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) { manager.logs.export(settings.value) }
            val error = if (uri == null) "The log could not be prepared" else DownloadIntents.shareLog(getApplication(), uri)
            if (error != null) _messages.trySend(error)
        }
    }

    fun clearLog() {
        manager.logs.clear()
        _messages.trySend("Log cleared")
    }

    fun openDownload(item: DownloadItem, then: (String?) -> Unit = {}) {
        val error = DownloadIntents.open(getApplication(), item)
        if (error != null) _messages.trySend(error)
        then(error)
    }

    fun shareDownload(item: DownloadItem) {
        val error = DownloadIntents.share(getApplication(), item)
        if (error != null) _messages.trySend(error)
    }

    private companion object {
        const val BLOCK_LIST_MAX_AGE_MS = 7L * 24 * 3_600_000L
    }
}
