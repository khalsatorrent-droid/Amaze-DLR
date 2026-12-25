package com.khalsatorrent.amazedlr.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.download.DownloadManager
import com.khalsatorrent.amazedlr.platform.DownloadIntents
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

    fun enqueue(raw: String, source: String? = null): Boolean {
        val normalized = Format.normalizeUrl(raw)
        if (normalized == null) {
            _messages.trySend("That doesn't look like a valid http(s) link")
            return false
        }
        manager.enqueue(normalized)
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
}
