package com.khalsatorrent.amazedlr.ui

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khalsatorrent.amazedlr.browser.Browser
import com.khalsatorrent.amazedlr.browser.BrowserStore
import com.khalsatorrent.amazedlr.browser.HostBlocker
import com.khalsatorrent.amazedlr.browser.PageWatcher
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.Batch
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.download.DownloadAlarms
import com.khalsatorrent.amazedlr.download.DownloadManager
import com.khalsatorrent.amazedlr.network.BlockListClient
import com.khalsatorrent.amazedlr.network.DirectProbe
import com.khalsatorrent.amazedlr.platform.DownloadIntents
import com.khalsatorrent.amazedlr.sites.Site
import com.khalsatorrent.amazedlr.sites.SiteLoginNeeded
import com.khalsatorrent.amazedlr.sites.SiteOffer
import com.khalsatorrent.amazedlr.sites.Sites
import com.khalsatorrent.amazedlr.sites.VideoSites
import com.khalsatorrent.amazedlr.storage.Backup
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.khalsatorrent.amazedlr.torrent.Torrents
import com.khalsatorrent.amazedlr.ui.screens.DownloadActions
import com.khalsatorrent.amazedlr.update.Updater
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class AmazeViewModel(application: Application) : AndroidViewModel(application) {
    private val manager = DownloadManager.get(application)

    val downloads = manager.downloads
    val settings = manager.settings
    val proxyScan = manager.proxyScan

    /** Looks again every few seconds while someone watches, because the count goes on. */
    val boostText = flow {
        while (true) {
            emit(manager.mobileData.let { it.state.value.text to it.budget.usedBytes })
            delay(2_000L)
        }
    }.combine(manager.settings) { (state, used), settings ->
        val limit = if (settings.boostLimitMb > 0) " of ${Format.formatBytes(settings.boostLimitMb * 1024L * 1024L)}" else ""
        "$state. Used ${if (settings.boostMonthly) "this month" else "today"}: ${Format.formatBytes(used)}$limit."
    }

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private val updater = Updater(application)
    val update = updater.state

    init {
        // The network is often not up yet when the phone or the app has just started.
        if (settings.value.checkUpdates) viewModelScope.launch {
            for (pause in longArrayOf(0L, 8_000L, 60_000L)) {
                delay(pause)
                if (updater.check(now = false)) break
            }
        }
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
        Browser(application, BrowserStore(application), { settings.value }, { _messages.trySend(it) }).also { browser ->
            loadBlockList(browser)
            browser.savePiece = { piece -> savePiece(piece, browser.current.url) }
        }
    }
    private var browserUsed = false
    private val pieces = Dispatchers.IO.limitedParallelism(1)

    private fun savePiece(piece: PageWatcher.Piece, page: String) {
        viewModelScope.launch(pieces) {
            runCatching { manager.savePageFile(piece.ticket, piece.name, piece.mime, piece.size, piece.offset, piece.data, page) }
                .onSuccess { name -> if (name != null) _messages.trySend("Saved: $name") }
                .onFailure { _messages.trySend("The file could not be saved") }
        }
    }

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
        deleteWithFile = manager::deleteWithFile,
        unzip = ::unzip,
        setHidden = ::setHidden,
        setUseProxies = ::setUseProxies
    )

    private val _hiddenOpen = MutableStateFlow(false)

    /** The list shows the hidden downloads instead of the others. */
    val hiddenOpen = _hiddenOpen.asStateFlow()

    fun openHidden(open: Boolean) {
        _hiddenOpen.value = open
    }

    private fun setHidden(id: String, hidden: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            manager.setHidden(id, hidden).fold(
                { _messages.trySend(if (hidden) "Hidden. Find it in Settings under Hidden downloads." else "Moved back to your downloads") },
                { _messages.trySend("Not moved: ${it.message}") }
            )
        }
    }

    private fun unzip(id: String) {
        _messages.trySend("Unpacking…")
        viewModelScope.launch(Dispatchers.IO) {
            manager.unzip(id).fold(
                { count -> _messages.trySend("Unpacked: $count ${if (count == 1) "file" else "files"}") },
                { error -> _messages.trySend("Could not unpack: ${error.message}") }
            )
        }
    }

    // ---------------------------------------------------------------- copied links

    private val _copied = MutableStateFlow<String?>(null)

    /** A link from the clipboard that has not been offered yet. */
    val copied = _copied.asStateFlow()
    private var lastCopied: String? = null

    /** Called when the app comes to the front; Android does not let apps look at any other time. */
    fun lookAtClipboard() {
        if (!settings.value.watchClipboard) return
        val clipboard = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        val about = clipboard.primaryClipDescription ?: return
        // Android tells the user whenever an app reads the clipboard, so ask first whether it can be a link.
        if (!about.hasMimeType("text/*")) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && about.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE &&
            about.getConfidenceScore(TextClassifier.TYPE_URL) < 0.5f
        ) return
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim() ?: return
        val link = Format.normalizeUrl(text) ?: return
        if (link == lastCopied || about.label == OWN_CLIP) return
        lastCopied = link
        // Web pages are copied all the time; only offer what leads to a file or a known site.
        if (Sites.of(link) != null || Format.looksLikeFile(link)) _copied.value = link
    }

    fun forgetCopied() {
        _copied.value = null
    }

    // ---------------------------------------------------------------- backup, text files

    fun saveBackup(target: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val (settings, downloads) = manager.export()
            val pages = browser.store.data.value
            val done = runCatching {
                getApplication<Application>().contentResolver.openOutputStream(target, "wt")!!.use {
                    it.write(Backup(settings = settings, downloads = downloads, bookmarks = pages.bookmarks, history = pages.history).write().toByteArray())
                }
            }.isSuccess
            _messages.trySend(if (done) "Backup saved" else "The backup could not be saved")
        }
    }

    fun restoreBackup(source: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val backup = read(source)?.let(Backup::read)
            if (backup == null) {
                _messages.trySend("This is not a backup of Amaze DLR")
                return@launch
            }
            manager.restore(backup.settings, backup.downloads)
            browser.store.change { data ->
                data.copy(
                    bookmarks = (data.bookmarks + backup.bookmarks).distinctBy { it.url },
                    history = (data.history + backup.history).distinctBy { it.url }.sortedByDescending { it.at }.take(1_000)
                )
            }
            _messages.trySend("Backup restored: ${backup.downloads.size} downloads, ${backup.bookmarks.size} bookmarks")
        }
    }

    /** Text of a file the user has picked, at most 20 MB. */
    private fun read(source: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.openInputStream(source)!!.use { input ->
            val data = input.readNBytesCompat(20_000_000)
            data.toString(Charsets.UTF_8)
        }
    }.getOrNull()

    suspend fun linksIn(source: Uri): List<String> = withContext(Dispatchers.IO) { read(source)?.let(Batch::links).orEmpty() }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val read = read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /** Remembers a folder from Android's picker, also after a restart. */
    fun chooseFolder(tree: Uri) {
        val resolver = getApplication<Application>().contentResolver
        val kept = runCatching {
            resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }.isSuccess
        if (kept) updateSettings(settings.value.copy(folder = tree.toString())) else _messages.trySend("This folder cannot be used")
    }

    fun enqueueFiles(requests: List<DownloadRequest>) {
        manager.enqueueAll(requests)
        _messages.trySend("Download started: ${requests.size} ${if (requests.size == 1) "file" else "files"}. You can keep browsing.")
    }

    private fun schedule(id: String, at: Long) {
        manager.schedule(id, at)
        tellSchedule(at)
    }

    private fun tellSchedule(at: Long) {
        _messages.trySend(scheduleText(at))
    }

    private fun scheduleText(at: Long): String {
        val inexact = if (DownloadAlarms.isExact(getApplication())) "" else " Android may delay it a little; allow \"Alarms & reminders\" for this app to be exact."
        return "Starts ${Format.formatDate(at)}.$inexact"
    }

    /** A link that leads to a choice first, such as the qualities of a YouTube video. */
    class SiteLink(val site: Site, val url: String, val startAt: Long)

    private val _siteLink = MutableStateFlow<SiteLink?>(null)
    val siteLink = _siteLink.asStateFlow()

    fun askSite(url: String, startAt: Long = 0L): Boolean {
        _siteLink.value = SiteLink(Sites.of(url) ?: return false, url, startAt)
        return true
    }

    /** Looks for videos on a page of any site. */
    fun askPage(url: String) {
        if (!askSite(url)) _siteLink.value = SiteLink(VideoSites.anyPage, url, 0L)
    }

    fun closeSite() {
        _siteLink.value = null
    }

    suspend fun load(link: SiteLink): Result<SiteOffer> = withContext(Dispatchers.IO) {
        runCatching { link.site.offer(link.url) }.recoverCatching { error ->
            AppLog.log { "${link.site.id}: ${error.javaClass.simpleName} ${error.message?.take(160)}" }
            throw if (error is StreamRefused || error is SiteLoginNeeded) error else IOException("${link.site.label} could not be reached. Check your connection.")
        }
    }

    fun download(link: SiteLink, requests: List<DownloadRequest>) {
        closeSite()
        manager.enqueueAll(requests.map { it.copy(startAt = link.startAt) })
        if (link.startAt > 0L) tellSchedule(link.startAt)
        else _messages.trySend(if (requests.size == 1) "Download added" else "Download added: ${requests.size} files")
    }

    private val _pages = Channel<String>(Channel.BUFFERED)

    /** Web pages to open in the browser. */
    val pages = _pages.receiveAsFlow()

    /** Downloads a link that leads to a file, and opens one that leads to a web page. */
    private fun downloadOrOpen(link: String, startAt: Long, added: String, useProxies: Boolean? = null) {
        if (Format.looksLikeFile(link)) {
            manager.enqueue(DownloadRequest(link, startAt = startAt, useProxies = useProxies))
            _messages.trySend(added)
            return
        }
        viewModelScope.launch {
            val type = withContext(Dispatchers.IO) { runCatching { DirectProbe.probe(link).mimeType }.getOrNull() }
            if (type == "text/html") {
                _pages.trySend(link)
                _messages.trySend("This link is a web page, so it opens in the browser")
            } else {
                manager.enqueue(DownloadRequest(link, startAt = startAt, useProxies = useProxies))
                _messages.trySend(added)
            }
        }
    }

    /** Links to known sites that come in a list take the usual quality without asking. */
    private fun requestFor(url: String, startAt: Long, useProxies: Boolean?) =
        DownloadRequest(url, startAt = startAt, site = Sites.of(url)?.id, useProxies = useProxies)

    /** One or more links, each with at most one number range such as [01-20]. */
    fun enqueueAll(text: String, startAt: Long, useProxies: Boolean? = null): Boolean {
        val links = Batch.links(text)
        if (links.isEmpty()) {
            _messages.trySend("That doesn't look like a valid http(s) link")
            return false
        }
        if (links.size == 1) {
            if (!askSite(links.first(), startAt)) downloadOrOpen(links.first(), startAt, if (startAt > 0L) scheduleText(startAt) else "Download added — probing file info…", useProxies)
            return true
        }
        manager.enqueueAll(links.map { requestFor(it, startAt, useProxies) })
        if (startAt > 0L) tellSchedule(startAt)
        else _messages.trySend("Download added: ${links.size} files")
        return true
    }

    private fun setUseProxies(id: String, use: Boolean) {
        manager.setUseProxies(id, use)
        _messages.trySend(if (use) "Proxies are used again" else "Continues without proxies")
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
        if (!askSite(normalized)) {
            downloadOrOpen(normalized, 0L, if (source != null) "$source link added — probing file info…" else "Download added — probing file info…")
        }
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
                } else if (data.startsWith("content:")) {
                    openTorrentFile(Uri.parse(data))
                } else {
                    enqueue(data, "Opened")
                }
            }
        }
    }

    private fun openTorrentFile(file: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { Torrents.import(getApplication<Application>().contentResolver.openInputStream(file)!!.use { it.readNBytesCompat(20_000_000) }) }
                .onSuccess { askSite(it) }
                .onFailure { _messages.trySend((it as? StreamRefused)?.message ?: "This file could not be opened") }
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
        /** Label of links copied in this app, which are not offered back. */
        const val OWN_CLIP = "Amaze DLR"
        const val BLOCK_LIST_MAX_AGE_MS = 7L * 24 * 3_600_000L
    }
}
