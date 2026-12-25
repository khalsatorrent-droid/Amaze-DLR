package com.khalsatorrent.amazedlr.download

import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import androidx.core.content.ContextCompat
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.core.ProxyScanState
import com.khalsatorrent.amazedlr.core.RequestHeaders
import com.khalsatorrent.amazedlr.network.DirectProbe
import com.khalsatorrent.amazedlr.network.NetworkMonitor
import com.khalsatorrent.amazedlr.network.ProbeException
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ProxyProber
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.network.ScanRequest
import com.khalsatorrent.amazedlr.network.ScanTuning
import com.khalsatorrent.amazedlr.storage.DownloadStore
import com.khalsatorrent.amazedlr.storage.LogStore
import com.khalsatorrent.amazedlr.storage.ProxyPoolStore
import com.khalsatorrent.amazedlr.storage.SettingsStore
import com.khalsatorrent.amazedlr.storage.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class DownloadManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val store = DownloadStore(appContext)
    private val settingsStore = SettingsStore(appContext)
    private val poolStore = ProxyPoolStore(appContext)
    private val storage = StorageManager(appContext)
    private val network = NetworkMonitor(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** One proxy search at a time, however many downloads run. */
    private val scanLock = Mutex()

    val logs = LogStore(appContext)

    private val _downloads = MutableStateFlow(store.load())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private class ActiveJob(val job: Job, val control: DownloadControl)

    private val activeJobs = ConcurrentHashMap<String, ActiveJob>()

    /** What is known about proxies, shared by all downloads. */
    private val book = ProxyBook().apply { restore(poolStore.load()) }

    private val _proxyScan = MutableStateFlow(initialScanState())
    val proxyScan: StateFlow<ProxyScanState> = _proxyScan.asStateFlow()

    init {
        logs.setEnabled(_settings.value.logging)
    }

    private var lastPersistAt = 0L
    private val lastNotifyAt = AtomicLong(0L)
    private val manualScanRunning = AtomicBoolean(false)

    private fun initialScanState(): ProxyScanState {
        val fresh = book.snapshot()
        if (fresh.isEmpty()) return ProxyScanState()
        return ProxyScanState(
            active = false,
            phase = "Warm pool",
            tested = fresh.size,
            totalCandidates = fresh.size,
            found = fresh.sortedByDescending { it.speedMbps },
            target = (_settings.value.connections - 1).coerceAtLeast(0),
            message = "Cached results from earlier scans — every proxy is re-tested before use",
            finishedAt = fresh.maxOfOrNull { it.lastTestedAt }
        )
    }

    private fun saveBook() = poolStore.save(book.snapshot())

    fun item(id: String): DownloadItem? = _downloads.value.firstOrNull { it.id == id }

    // ---------------------------------------------------------------- mutators

    private fun mutate(
        forcePersist: Boolean = false,
        transform: (List<DownloadItem>) -> List<DownloadItem>
    ): List<DownloadItem> {
        synchronized(lock) {
            val current = _downloads.value
            val updated = transform(current)
            if (updated !== current) {
                _downloads.value = updated
                persistLocked(updated, forcePersist)
            }
            return updated
        }
    }

    private fun updateItem(
        id: String,
        forcePersist: Boolean = false,
        transform: (DownloadItem) -> DownloadItem
    ): DownloadItem? {
        var result: DownloadItem? = null
        mutate(forcePersist) { list ->
            val index = list.indexOfFirst { it.id == id }
            if (index < 0) list
            else {
                val updated = transform(list[index])
                result = updated
                list.toMutableList().also { it[index] = updated }
            }
        }
        return result
    }

    private fun persistLocked(list: List<DownloadItem>, force: Boolean) {
        val now = System.currentTimeMillis()
        if (force || now - lastPersistAt >= PERSIST_INTERVAL_MS) {
            store.save(list)
            lastPersistAt = now
        }
    }

    private fun notifyProgress() {
        val now = System.currentTimeMillis()
        val last = lastNotifyAt.get()
        if (now - last < NOTIFY_INTERVAL_MS) return
        if (!lastNotifyAt.compareAndSet(last, now)) return
        DownloadNotifier.updateProgress(appContext, _downloads.value)
    }

    // ---------------------------------------------------------------- public API

    fun updateSettings(newSettings: AppSettings) {
        val clean = settingsStore.sanitize(newSettings)
        settingsStore.save(clean)
        _settings.value = clean
        logs.setEnabled(clean.logging)
    }

    fun scanProxyPool() {
        if (_proxyScan.value.active) return
        if (!manualScanRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                val s = _settings.value
                scanLock.withLock {
                    ProxyScanner(book).scan(
                        ScanRequest(
                            target = ProxyScanner.target(
                                ProxyScanner.POOL_TEST_URL,
                                ProxyScanner.POOL_TEST_SIZE,
                                Format.computeChunkSize(ProxyScanner.POOL_TEST_SIZE, s.connections)
                            ),
                            server = Format.hostOf(ProxyScanner.POOL_TEST_URL),
                            count = (s.connections - 1).coerceAtLeast(1),
                            gateMbps = s.minProxySpeedMbps,
                            maxCandidates = s.scanLimit
                        ),
                        onState = { state -> _proxyScan.value = state }
                    )
                }
                saveBook()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _proxyScan.value = _proxyScan.value.copy(
                    active = false,
                    phase = "Scan failed",
                    message = e.message ?: "Could not scan proxies",
                    finishedAt = System.currentTimeMillis()
                )
            } finally {
                manualScanRunning.set(false)
            }
        }
    }

    fun enqueue(rawUrl: String): String? =
        Format.normalizeUrl(rawUrl)?.let { enqueue(DownloadRequest(it)) }

    fun enqueue(request: DownloadRequest): String {
        val settings = _settings.value
        val id = UUID.randomUUID().toString()
        val item = DownloadItem(
            id = id,
            url = request.url,
            headers = request.headers,
            chosenName = request.fileName?.let(Format::sanitizeFileName),
            fileName = request.fileName?.let(Format::sanitizeFileName) ?: "Preparing…",
            connections = settings.connections.coerceIn(8, 16),
            minProxySpeedMbps = ProxyGate.sanitize(settings.minProxySpeedMbps),
            directFallback = settings.directFallback,
            status = DownloadStatus.PROBING
        )
        mutate(forcePersist = true) { it + item }
        if (settings.wifiOnly && !network.isUnmetered()) {
            updateItem(id, forcePersist = true) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    statusMessage = "Waiting for Wi-Fi — connect to Wi-Fi and tap resume"
                )
            }
        } else {
            start(id)
        }
        return id
    }

    fun start(id: String) {
        var toStart: ActiveJob? = null
        synchronized(lock) {
            val current = _downloads.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return
            val item = current[index]
            if (item.status == DownloadStatus.COMPLETED) return
            if (activeJobs.containsKey(id)) return
            val queued = item.copy(
                status = DownloadStatus.QUEUED,
                error = null,
                statusMessage = null,
                speedBps = 0L,
                lanes = item.lanes.map { it.copy(speedBps = 0L, alive = true) }
            )
            val updated = current.toMutableList().also { it[index] = queued }
            _downloads.value = updated
            persistLocked(updated, force = true)
            val control = DownloadControl()
            val job = scope.launch(start = CoroutineStart.LAZY) { runItem(id, control) }
            val active = ActiveJob(job, control)
            activeJobs[id] = active
            toStart = active
        }
        toStart?.job?.start()
        startService(DownloadService.ACTION_START, id)
    }

    fun pause(id: String) {
        val active = activeJobs[id]
        if (active == null) {
            updateItem(id, forcePersist = true) { item ->
                if (item.status.isActive) item.copy(status = DownloadStatus.PAUSED, speedBps = 0L) else item
            }
            return
        }
        active.control.paused = true
        active.control.cancelActiveCalls()
        updateItem(id) { item ->
            if (item.status.isActive) item.copy(statusMessage = "Pausing…") else item
        }
    }

    fun cancel(id: String) {
        val snapshot = item(id) ?: return
        val active = activeJobs[id]
        if (active != null) {
            active.control.cancelled = true
            active.control.cancelActiveCalls()
        } else if (snapshot.status != DownloadStatus.COMPLETED) {
            storage.deletePartial(snapshot)
        }
        removeFromList(id)
    }

    fun removeRecord(id: String) {
        val snapshot = item(id) ?: return
        if (snapshot.status.isActive) {
            cancel(id)
            return
        }
        if (snapshot.status != DownloadStatus.COMPLETED) storage.deletePartial(snapshot)
        removeFromList(id)
    }

    fun clearCompleted() {
        mutate(forcePersist = true) { list -> list.filter { it.status != DownloadStatus.COMPLETED } }
    }

    fun pauseAll() {
        activeJobs.keys.toList().forEach { pause(it) }
    }

    fun resumeAll() {
        _downloads.value
            .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
            .forEach { start(it.id) }
    }

    fun cancelAllActive() {
        _downloads.value.filter { it.status.isActive }.forEach { cancel(it.id) }
    }

    private fun removeFromList(id: String) {
        val active = activeJobs[id]
        if (active != null) {
            active.control.cancelled = true
            active.control.cancelActiveCalls()
        }
        mutate(forcePersist = true) { list -> list.filterNot { it.id == id } }
    }

    // ---------------------------------------------------------------- item runner

    private suspend fun runItem(id: String, control: DownloadControl) {
        try {
            executeItem(id, control)
        } catch (e: CancellationException) {
            if (control.cancelled) {
                item(id)?.let { storage.deletePartial(it) }
            } else {
                finishPaused(id, null)
            }
            throw e
        } catch (e: Exception) {
            if (!control.cancelled) fail(id, e.message ?: "Unexpected error")
        } finally {
            val active = activeJobs[id]
            if (active != null && active.control === control) activeJobs.remove(id)
        }
    }

    private suspend fun executeItem(id: String, control: DownloadControl) {
        var item = item(id) ?: return
        if (control.cancelled) {
            storage.deletePartial(item)
            return
        }
        if (control.paused) {
            finishPaused(id, null)
            return
        }

        val appSettings = _settings.value
        if (appSettings.wifiOnly && !network.isUnmetered()) {
            updateItem(id, forcePersist = true) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    speedBps = 0L,
                    statusMessage = "Waiting for Wi-Fi — connect to Wi-Fi and tap resume"
                )
            }
            return
        }

        // 1) Probe the origin directly for name, size and Range support.
        val needsProbe = item.resolvedUrl.isNullOrBlank() ||
            (item.totalBytes <= 0L && item.downloadedBytes <= 0L)
        if (needsProbe) {
            updateItem(id) { it.copy(status = DownloadStatus.PROBING, statusMessage = "Reading file info from server…", error = null) }
            notifyProgress()
            val probe = try {
                DirectProbe.probe(item.url, item.headers, control)
            } catch (e: ProbeException) {
                when {
                    control.cancelled -> {
                        item(id)?.let { storage.deletePartial(it) }
                        return
                    }
                    control.paused || e.message == "Paused" -> {
                        finishPaused(id, null)
                        return
                    }
                    else -> {
                        fail(id, e.message ?: "Could not reach the server")
                        return
                    }
                }
            } catch (e: Exception) {
                if (control.cancelled) return
                if (control.paused) {
                    finishPaused(id, null)
                    return
                }
                fail(id, e.message ?: "Could not reach the server")
                return
            }
            if (control.cancelled) {
                item(id)?.let { storage.deletePartial(it) }
                return
            }
            if (control.paused) {
                finishPaused(id, null)
                return
            }

            val total = if (probe.totalBytes > 0L) probe.totalBytes else 0L
            val multipart = probe.supportsRanges && total >= Format.MIN_MULTIPART_BYTES
            val connections = appSettings.connections.coerceIn(8, 16)
            val chunkSize = if (multipart) Format.computeChunkSize(total, connections) else 0L
            item = updateItem(id, forcePersist = true) { current ->
                current.copy(
                    resolvedUrl = probe.finalUrl,
                    fileName = current.chosenName?.let { Format.ensureExtension(it, probe.mimeType) } ?: probe.fileName,
                    headers = headersFor(probe.finalUrl, current),
                    mimeType = probe.mimeType,
                    totalBytes = total,
                    supportsRanges = probe.supportsRanges && total > 0L,
                    multipart = multipart,
                    connections = connections,
                    chunkSize = chunkSize,
                    totalChunks = Format.chunkCount(total, chunkSize),
                    completedChunks = emptyList(),
                    downloadedBytes = 0L,
                    statusMessage = null,
                    error = null,
                    completedAt = null
                )
            } ?: return
        }

        if (control.cancelled) {
            item(id)?.let { storage.deletePartial(it) }
            return
        }
        if (control.paused) {
            finishPaused(id, null)
            return
        }

        // 2) Single-stream fallback for small files or servers without Range support.
        if (!item.multipart || item.supportsRanges.not() || item.totalBytes <= 0L || item.chunkSize <= 0L) {
            val directLane = LaneInfo(
                index = 0,
                label = "Lane 01 · Direct",
                protocol = "direct",
                isDirect = true
            )
            val resumable = item.supportsRanges && item.totalBytes > 0L
            item = updateItem(id, forcePersist = false) { current ->
                current.copy(
                    lanes = listOf(directLane),
                    status = DownloadStatus.QUEUED,
                    downloadedBytes = if (resumable) current.downloadedBytes else 0L,
                    statusMessage = if (resumable && current.downloadedBytes > 0L) "Resuming…" else "Starting download…"
                )
            } ?: return
            runEngine(item, control, inParts = false)
            return
        }

        // 3) Multipart: start at once on direct lanes; the finder adds proxies as it finds them.
        item = updateItem(id, forcePersist = true) { current ->
            current.copy(
                lanes = LanePlanner.start(current.connections, current.lanes),
                status = DownloadStatus.QUEUED,
                scanTested = 0,
                scanTotal = 0,
                proxiesFound = 0,
                statusMessage = null
            )
        } ?: return
        runEngine(item, control, inParts = true)
    }

    /**
     * After a redirect to another site the first site's login is of no use and none of its
     * business. If the browser is logged in there as well, that login is taken instead.
     */
    private fun headersFor(finalUrl: String, item: DownloadItem): Map<String, String> {
        if (Format.hostOf(finalUrl) == Format.hostOf(item.url)) return item.headers
        val rest = RequestHeaders.withoutSecrets(item.headers)
        if (rest.size == item.headers.size) return rest
        val login = runCatching { CookieManager.getInstance().getCookie(finalUrl) }.getOrNull()
        return if (login.isNullOrBlank()) rest else rest + ("Cookie" to login)
    }

    private fun finderFor(item: DownloadItem, control: DownloadControl, prober: ProxyProber): ProxyFinder {
        val searched = AtomicLong(0L)
        val url = item.resolvedUrl ?: item.url
        return ProxyFinder(
            lanes = item.lanes.size - 1,
            book = book,
            search = { request ->
                scanLock.withLock {
                    ProxyScanner(book, prober = prober, tuning = ScanTuning.background(request.round)).scan(
                        ScanRequest(
                            target = ProxyScanner.target(url, item.totalBytes, item.chunkSize),
                            server = Format.hostOf(url),
                            count = request.count,
                            gateMbps = item.minProxySpeedMbps,
                            neededMbps = request.minSpeedMbps,
                            maxCandidates = _settings.value.scanLimit,
                            skip = request.skip
                        ),
                        shouldStop = { control.shouldStop },
                        onFound = request.onFound,
                        onState = { state ->
                            _proxyScan.value = state
                            val total = searched.get() + state.tested
                            if (!state.active) searched.set(total)
                            updateItem(item.id) { it.copy(scanTested = total.toInt(), scanTotal = if (state.active) state.totalCandidates else 0) }
                        }
                    )
                }.also { saveBook() }
            },
            onRetired = { proxy, reason, bytes ->
                AppLog.log { "dl ${item.id.take(4)} dropped ${proxy.url} \"$reason\" delivered=$bytes" }
            },
            enabled = RequestHeaders.canUseProxies(url, item.headers)
        )
    }

    /** One line about the proxy lanes while a download runs. */
    private fun laneMessage(item: DownloadItem, finder: ProxyFinder): String {
        val lanes = item.lanes.size - 1
        val active = finder.activeCount
        val fastDirect = finder.minSpeedMbps > item.minProxySpeedMbps
        return when {
            !finder.enabled -> "Direct only, so that your login never passes through a proxy unencrypted"
            finder.addressBound -> "This link only works from your own address, so proxies can't help"
            active >= lanes -> "All $lanes proxy lanes running"
            fastDirect -> "$active of $lanes lanes on proxies · direct is fast here, so proxies must beat ${Format.formatMbps(finder.minSpeedMbps)}"
            item.scanTotal > 0 -> "$active of $lanes lanes on proxies · finding more (${item.scanTested} tested)"
            else -> "$active of $lanes lanes on proxies"
        }
    }

    private suspend fun runEngine(item: DownloadItem, control: DownloadControl, inParts: Boolean) {
        val id = item.id
        var finder: ProxyFinder? = null
        val engine = DownloadEngine(
            item = item,
            control = control,
            storageManager = storage,
            finderFor = if (inParts) { prober -> finderFor(item, control, prober).also { finder = it } } else null,
            onProgress = { snapshot ->
                updateItem(id) { current ->
                    if (current.status != DownloadStatus.QUEUED && current.status != DownloadStatus.DOWNLOADING) {
                        current
                    } else {
                        current.copy(
                            status = DownloadStatus.DOWNLOADING,
                            downloadedBytes = snapshot.downloadedBytes.coerceIn(0L, if (current.totalBytes > 0L) current.totalBytes else Long.MAX_VALUE),
                            speedBps = snapshot.speedBps,
                            proxyBytes = snapshot.proxyBytes,
                            proxiesFound = finder?.activeCount ?: 0,
                            lanes = current.lanes.mapIndexed { index, lane ->
                                snapshot.lanes.getOrNull(index)?.let { LanePlanner.show(lane, it) } ?: lane
                            },
                            statusMessage = finder?.let { laneMessage(current, it) }
                        )
                    }
                }
                notifyProgress()
            },
            onChunkCompleted = { chunkIndex ->
                updateItem(id) { current ->
                    if (chunkIndex in current.completedChunks) current
                    else current.copy(completedChunks = current.completedChunks + chunkIndex)
                }
            },
            onStorageReady = { uri, localPath ->
                updateItem(id, forcePersist = true) { current ->
                    current.copy(
                        storageUri = uri ?: current.storageUri,
                        localPath = localPath ?: current.localPath
                    )
                }
            }
        )

        updateItem(id) { current ->
            if (current.status.isActive) current.copy(status = DownloadStatus.DOWNLOADING, statusMessage = null) else current
        }
        notifyProgress()
        val outcome = engine.run()
        if (inParts) saveBook()
        if (control.cancelled) {
            item(id)?.let { storage.deletePartial(it) } ?: run {
                // The record is already gone; the engine has deleted its own handle.
            }
            return
        }
        when (outcome) {
            is EngineOutcome.Completed -> {
                val finished = updateItem(id, forcePersist = true) { current ->
                    val total = if (current.totalBytes > 0L) current.totalBytes else outcome.totalBytes
                    current.copy(
                        status = DownloadStatus.COMPLETED,
                        totalBytes = total,
                        downloadedBytes = outcome.totalBytes,
                        completedAt = System.currentTimeMillis(),
                        headers = emptyMap(),
                        speedBps = 0L,
                        averageSpeedBps = if (current.totalBytes > 0L) current.averageSpeedBps else current.averageSpeedBps,
                        error = null,
                        statusMessage = null,
                        storageUri = outcome.storageUri ?: current.storageUri,
                        localPath = outcome.localPath ?: current.localPath,
                        completedChunks = if (current.multipart) (0 until current.totalChunks).toList() else current.completedChunks,
                        lanes = current.lanes.map { it.copy(speedBps = 0L, alive = true) }
                    )
                }
                if (finished != null) DownloadNotifier.showCompleted(appContext, finished)
            }
            is EngineOutcome.Paused -> finishPaused(id, outcome.downloadedBytes)
            is EngineOutcome.Failed -> {
                if (control.paused) finishPaused(id, null) else fail(id, outcome.message)
            }
            EngineOutcome.Cancelled -> {
                item(id)?.let { storage.deletePartial(it) }
            }
        }
    }

    private fun finishPaused(id: String, downloadedBytes: Long?) {
        updateItem(id, forcePersist = true) { current ->
            if (current.status == DownloadStatus.COMPLETED || current.status == DownloadStatus.FAILED) current
            else {
                val partial = when {
                    downloadedBytes != null -> downloadedBytes
                    current.multipart && current.chunkSize > 0L && current.totalBytes > 0L ->
                        Format.completedBytes(current.completedChunks, current.chunkSize, current.totalBytes)
                    else -> current.downloadedBytes
                }
                val restartNote = !current.multipart && !current.supportsRanges
                current.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = partial,
                    speedBps = 0L,
                    averageSpeedBps = 0L,
                    error = null,
                    statusMessage = if (restartNote) {
                        "Paused — server doesn't support resume. Tap resume to restart."
                    } else {
                        "Paused — tap resume to continue"
                    },
                    lanes = current.lanes.map { it.copy(speedBps = 0L, alive = true) }
                )
            }
        }
    }

    private fun fail(id: String, message: String) {
        AppLog.log { "dl ${id.take(4)} failed: ${message.replace(Regex("""https?://\S+"""), "link")}" }
        val failed = updateItem(id, forcePersist = true) { current ->
            val partial = if (current.multipart && current.chunkSize > 0L && current.totalBytes > 0L) {
                Format.completedBytes(current.completedChunks, current.chunkSize, current.totalBytes)
            } else {
                current.downloadedBytes
            }
            current.copy(
                status = DownloadStatus.FAILED,
                downloadedBytes = partial,
                speedBps = 0L,
                error = message,
                statusMessage = null,
                lanes = current.lanes.map { it.copy(speedBps = 0L, alive = true) }
            )
        }
        if (failed != null) DownloadNotifier.showFailed(appContext, failed)
    }

    private fun startService(action: String, id: String?) {
        val intent = Intent(appContext, DownloadService::class.java).apply {
            this.action = action
            if (id != null) putExtra(DownloadService.EXTRA_ID, id)
        }
        runCatching { ContextCompat.startForegroundService(appContext, intent) }
    }

    companion object {
        private const val PERSIST_INTERVAL_MS = 1_200L
        private const val NOTIFY_INTERVAL_MS = 900L

        @Volatile
        private var instance: DownloadManager? = null

        fun get(context: Context): DownloadManager {
            return instance ?: synchronized(this) {
                instance ?: DownloadManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
