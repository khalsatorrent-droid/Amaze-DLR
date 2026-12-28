package com.khalsatorrent.amazedlr.download

import android.content.Context
import java.time.LocalTime
import com.khalsatorrent.amazedlr.network.MobileData
import android.os.BatteryManager
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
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
import com.khalsatorrent.amazedlr.core.SpeedLimiter
import com.khalsatorrent.amazedlr.core.WaitReason
import com.khalsatorrent.amazedlr.network.DirectProbe
import com.khalsatorrent.amazedlr.network.NetworkMonitor
import com.khalsatorrent.amazedlr.network.ProbeException
import com.khalsatorrent.amazedlr.network.ProbeResult
import com.khalsatorrent.amazedlr.network.ProbeTarget
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ProxyCheck
import com.khalsatorrent.amazedlr.network.ProxyProber
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.network.ScanRequest
import com.khalsatorrent.amazedlr.network.ScanTuning
import com.khalsatorrent.amazedlr.storage.DownloadStore
import com.khalsatorrent.amazedlr.storage.LogStore
import com.khalsatorrent.amazedlr.storage.ProxyPoolStore
import com.khalsatorrent.amazedlr.storage.SettingsStore
import com.khalsatorrent.amazedlr.storage.StorageHandle
import com.khalsatorrent.amazedlr.storage.StorageManager
import com.khalsatorrent.amazedlr.sites.Mega
import com.khalsatorrent.amazedlr.sites.SiteLoginNeeded
import com.khalsatorrent.amazedlr.sites.SiteSource
import com.khalsatorrent.amazedlr.sites.Sites
import com.khalsatorrent.amazedlr.stream.StreamQuality
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.khalsatorrent.amazedlr.torrent.TorrentEngine
import java.io.IOException
import java.util.zip.ZipInputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
    private val storage = StorageManager(appContext, { _settings.value.sortFolders }, { _settings.value.folder })
    private val network = NetworkMonitor(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** One proxy search at a time, however many downloads run. */
    private val scanLock = Mutex()

    val logs = LogStore(appContext)

    private val _downloads = MutableStateFlow(store.load())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    /** The newest list, written by one coroutine, so that neither a tap nor a lane waits for the storage. */
    private val toStore = Channel<List<DownloadItem>>(Channel.CONFLATED)

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private class ActiveJob(val job: Job, val control: DownloadControl)

    private val activeJobs = ConcurrentHashMap<String, ActiveJob>()

    /** What is known about proxies, shared by all downloads. */
    private val book = ProxyBook().apply { restore(poolStore.load()) }

    /** Boost: mobile data next to Wi-Fi. */
    val mobileData = MobileData(appContext, scope) { _settings.value }

    private val _proxyScan = MutableStateFlow(initialScanState())
    val proxyScan: StateFlow<ProxyScanState> = _proxyScan.asStateFlow()

    init {
        logs.setEnabled(_settings.value.logging)
        scope.launch { for (list in toStore) if (!store.save(list)) AppLog.log { "the list of downloads could not be stored" } }
        scope.launch {
            listStrayHidden()
            // When the list could not be read, the parts of the missing downloads are all that is left of them.
            if (store.complete) storage.removeLeftovers { id -> item(id) != null }
            else AppLog.log { "the list of downloads was damaged, keeping all parts" }
        }
        applySpeedLimit(_settings.value)
    }

    /** Earlier versions could take a hidden file off the list and leave the file where nobody can get at it. */
    private fun listStrayHidden() {
        val found = storage.strayHidden { id -> item(id) != null }.map { (id, file) ->
            DownloadItem(
                id = id, url = "", fileName = file.name, mimeType = Format.mimeFromExtension(file.name), hidden = true, localPath = file.path,
                status = DownloadStatus.COMPLETED, totalBytes = file.length(), downloadedBytes = file.length(),
                createdAt = file.lastModified(), completedAt = file.lastModified(), multipart = false
            )
        }
        if (found.isNotEmpty()) putBack(found)
    }

    private fun applySpeedLimit(settings: AppSettings) {
        SpeedLimiter.bytesPerSecond = settings.speedLimitKb * 1024L
    }

    private var lastPersistAt = 0L
    private val lastNotifyAt = AtomicLong(0L)
    private val manualScanRunning = AtomicBoolean(false)

    private fun initialScanState(): ProxyScanState {
        val fresh = book.working()
        if (fresh.isEmpty()) return ProxyScanState()
        return ProxyScanState(
            active = false,
            phase = "Warm pool",
            tested = fresh.size,
            totalCandidates = fresh.size,
            found = fresh.sortedByDescending { it.speedMbps },
            target = poolTarget(_settings.value),
            message = "Cached results from earlier scans — every proxy is re-tested before use",
            finishedAt = fresh.maxOfOrNull { it.lastTestedAt }
        )
    }

    /** Good proxies to have at hand: three for every proxy lane. */
    private fun poolTarget(settings: AppSettings) = (settings.connections - 1) * FinderTuning().poolFactor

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
            toStore.trySend(list)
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
        applySpeedLimit(clean)
        mobileData.review()
        applyRules()
    }

    /** Downloads the user started with "Start now" although a rule said to wait. */
    private val excused = ConcurrentHashMap.newKeySet<String>()

    /** What keeps the download [id] from running right now, or null. Wi-Fi only has no exceptions, it can cost money. */
    private fun blocked(id: String, settings: AppSettings = _settings.value): WaitReason? = when {
        settings.wifiOnly && !network.isUnmetered() -> WaitReason.WIFI
        id in excused -> null
        settings.onlyCharging && !pluggedIn() -> WaitReason.CHARGING
        settings.onlyHours && !DownloadHours.contains(settings.hoursFrom, settings.hoursUntil, minuteOfDay()) -> WaitReason.HOURS
        else -> null
    }

    /** Whether a cable is in. Android calls a phone "charging" only up to 15 minutes later. */
    private fun pluggedIn(): Boolean =
        (ContextCompat.registerReceiver(appContext, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    private fun minuteOfDay() = LocalTime.now().let { it.hour * 60 + it.minute }

    /** Why a download was paused, when it was not the user. */
    private val notes = ConcurrentHashMap<String, String>()

    /** Running downloads that stop because of a rule and go on by themselves later. */
    private val held = ConcurrentHashMap<String, WaitReason>()

    /** Stops or starts downloads after something changed that a rule depends on. */
    fun applyRules() {
        for ((id, job) in activeJobs) {
            if (job.control.paused || job.control.cancelled) continue
            held[id] = blocked(id) ?: continue
            job.control.paused = true
            job.control.cancelActiveCalls()
        }
        startDue()
    }

    fun scanProxyPool() = scanProxyPool(shouldStop = { false })

    /**
     * Fills the stock of good proxies after a download, so that the next one starts with
     * them. Not on mobile data, because the speed tests take some, and never in the way of
     * a download.
     */
    private fun restock() {
        scope.launch {
            delay(RESTOCK_DELAY_MS)
            val settings = _settings.value
            val fresh = book.working().count { System.currentTimeMillis() - it.lastTestedAt < FRESH_MS }
            if (!settings.useProxies || activeJobs.isNotEmpty() || fresh >= poolTarget(settings) || !network.isUnmetered()) return@launch
            scanProxyPool(shouldStop = { activeJobs.isNotEmpty() })
        }
    }

    private fun scanProxyPool(shouldStop: () -> Boolean) {
        if (_proxyScan.value.active) return
        if (!manualScanRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                val s = _settings.value
                _proxyScan.value = _proxyScan.value.copy(active = true, phase = "Fetching proxy feeds", message = null)
                scanLock.withLock {
                    val test = ProxyScanner.poolTest()
                    ProxyScanner(book).scan(
                        ScanRequest(
                            target = ProxyScanner.target(
                                test.url,
                                test.size,
                                Format.computeChunkSize(test.size, s.connections)
                            ),
                            server = Format.hostOf(test.url),
                            count = poolTarget(s),
                            gateMbps = s.minProxySpeedMbps,
                            maxCandidates = s.scanLimit
                        ),
                        shouldStop = shouldStop,
                        onState = { state -> _proxyScan.value = state.copy(found = (state.found + book.working()).distinctBy { it.url }) }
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

    /** Works at once, also while the download runs. */
    fun setUseProxies(id: String, use: Boolean) {
        updateItem(id, forcePersist = true) { it.copy(useProxies = use) }
        AppLog.log { "dl ${id.take(4)} proxies ${if (use) "on" else "off"}" }
    }

    fun enqueue(request: DownloadRequest) = enqueueAll(listOf(request))

    fun enqueueAll(requests: List<DownloadRequest>) {
        val settings = _settings.value
        val now = System.currentTimeMillis()
        val items = requests.map { request ->
            val name = request.fileName?.let(Format::fileNameFromTitle)
            val later = request.startAt > now
            DownloadItem(
                id = UUID.randomUUID().toString(),
                url = request.url,
                headers = request.headers,
                chosenName = name,
                fileName = name ?: nameInLink(request.url) ?: "Preparing…",
                connections = settings.connections.coerceIn(8, 16),
                minProxySpeedMbps = ProxyGate.sanitize(settings.minProxySpeedMbps),
                directFallback = settings.directFallback,
                useProxies = request.useProxies ?: settings.useProxies,
                stream = request.stream,
                streamHeight = request.streamHeight,
                site = request.site,
                choice = request.choice,
                totalBytes = request.bytes.takeIf { request.site != null && it > 0L } ?: 0L,
                status = DownloadStatus.WAITING,
                wait = if (later) WaitReason.TIME else WaitReason.TURN,
                startAt = if (later) request.startAt else 0L
            )
        }
        mutate(forcePersist = true) { it + items }
        startDue()
    }

    /** The server may have a better name; this one is shown until it has been asked. */
    private fun nameInLink(url: String): String? =
        Uri.parse(url).lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let(Format::sanitizeFileName)

    /** Lets a download wait until [reason] is over. */
    private fun hold(id: String, reason: WaitReason, startAt: Long = 0L) {
        updateItem(id, forcePersist = true) {
            it.withRunTime().copy(
                status = DownloadStatus.WAITING, wait = reason, startAt = startAt, speedBps = 0L, statusMessage = null,
                lanes = it.lanes.map { lane -> lane.copy(speedBps = 0L) }
            )
        }
        if (reason == WaitReason.TIME) setAlarm()
    }

    fun schedule(id: String, at: Long) {
        if (activeJobs.containsKey(id)) return
        updateItem(id) { it.copy(error = null) }
        hold(id, WaitReason.TIME, at)
    }

    /**
     * Sets the alarm for the next scheduled download. An alarm, unlike a restart of the phone,
     * may start downloads in the background; what is overdue therefore gets one as well.
     */
    fun setAlarm() {
        val settings = _settings.value
        val unfinished = _downloads.value.any { it.status == DownloadStatus.WAITING || it.status.isActive }
        val turn = if (settings.onlyHours && unfinished) System.currentTimeMillis() + DownloadHours.minutesToChange(settings.hoursFrom, settings.hoursUntil, minuteOfDay()) * 60_000L else null
        val next = _downloads.value.filter { it.status == DownloadStatus.WAITING && it.wait == WaitReason.TIME }
            .minOfOrNull { it.startAt }
        runCatching { DownloadAlarms.set(appContext, listOfNotNull(next, turn).minOrNull()?.coerceAtLeast(System.currentTimeMillis() + 5_000L)) }
    }

    /** Starts what was waiting and can start now, oldest first. */
    fun startDue() {
        synchronized(turns) { startWaiting() }
        setAlarm()
    }

    private fun startWaiting() {
        val now = System.currentTimeMillis()
        for (item in _downloads.value.filter { it.status == DownloadStatus.WAITING }.sortedBy { it.createdAt }) {
            if (activeJobs.size >= _settings.value.maxActive) break
            val rule = blocked(item.id)
            if (rule != null) {
                // Says what it really waits for.
                if (item.wait != rule && item.wait != WaitReason.TIME && item.wait != WaitReason.RETRY) hold(item.id, rule)
                continue
            }
            val due = when (item.wait) {
                WaitReason.TIME -> item.startAt <= now
                WaitReason.RETRY -> item.startAt <= now && network.isOnline()
                WaitReason.WIFI, WaitReason.CHARGING, WaitReason.HOURS, WaitReason.TURN, null -> true
            }
            // It may have been paused in the meantime.
            if (due && item(item.id)?.status == DownloadStatus.WAITING) launchItem(item.id)
        }
    }

    /** When the running downloads were started, by the clock that no one can set. */
    private val startedAt = ConcurrentHashMap<String, Long>()

    /** Adds the time of the run that ends now. */
    private fun DownloadItem.withRunTime(): DownloadItem =
        startedAt.remove(id)?.let { copy(activeMs = activeMs + SystemClock.elapsedRealtime() - it) } ?: this

    /** Starts a download, or puts it in line when enough others are running. One that is in line already starts at once. */
    fun start(id: String) {
        synchronized(turns) {
            if (activeJobs.containsKey(id) || item(id)?.status == DownloadStatus.COMPLETED) return
            val inLine = item(id)?.let { it.status == DownloadStatus.WAITING && it.wait == WaitReason.TURN } ?: return
            if (item(id)?.wait in setOf(WaitReason.CHARGING, WaitReason.HOURS)) excused += id
            updateItem(id) { it.copy(retries = 0) }
            if (activeJobs.size >= _settings.value.maxActive && !inLine) hold(id, WaitReason.TURN) else launchItem(id)
        }
    }

    private val turns = Any()

    private fun launchItem(id: String) {
        pauseMessage = null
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
                wait = null,
                startAt = 0L,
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
            startedAt[id] = SystemClock.elapsedRealtime()
            toStart = active
        }
        // "Download failed" is no longer true.
        DownloadNotifier.cancel(appContext, id)
        toStart?.job?.start()
        startService(DownloadService.ACTION_START, id)
    }

    fun pause(id: String) {
        held.remove(id)
        excused -= id
        val active = activeJobs[id]
        if (active == null) {
            updateItem(id, forcePersist = true) { item ->
                if (item.status.isActive || item.status == DownloadStatus.WAITING) {
                    item.copy(status = DownloadStatus.PAUSED, wait = null, startAt = 0L, speedBps = 0L, statusMessage = "Paused — tap resume to continue")
                } else {
                    item
                }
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

    /** Takes finished downloads off the list and returns them. Their files stay. Hidden ones stay listed, because nothing else leads to their files. */
    fun forget(which: (DownloadItem) -> Boolean): List<DownloadItem> {
        var removed = emptyList<DownloadItem>()
        mutate(forcePersist = true) { list ->
            val (gone, rest) = list.partition { it.status == DownloadStatus.COMPLETED && !it.hidden && which(it) }
            removed = gone
            if (gone.isEmpty()) list else rest
        }
        return removed
    }

    /** Lists downloads again that were taken off the list. */
    fun putBack(items: List<DownloadItem>) {
        mutate(forcePersist = true) { list ->
            val known = list.map { it.id }.toSet()
            list + items.filter { it.id !in known }
        }
    }

    /** Pauses everything except what is scheduled for later. */
    fun pauseAll(message: String? = null) {
        waitingInLine().forEach { pause(it.id) }
        pauseMessage = message
        activeJobs.keys.toList().forEach { pause(it) }
    }

    @Volatile
    private var pauseMessage: String? = null

    /** Renames a finished or unfinished file. */
    fun rename(id: String, wanted: String): Boolean {
        val item = item(id) ?: return false
        if (activeJobs.containsKey(id)) return false
        val typed = Format.fileNameFromTitle(wanted)
        val name = when {
            '.' in typed -> typed
            '.' in item.fileName -> typed + "." + item.fileName.substringAfterLast('.')
            else -> Format.ensureExtension(typed, item.mimeType)
        }
        val renamed = storage.rename(item, name) ?: return false
        updateItem(id, forcePersist = true) { it.copy(fileName = renamed.fileName, chosenName = renamed.fileName, localPath = renamed.localPath, storageUri = renamed.storageUri) }
        return true
    }

    /** Continues an unfinished download from another link to the same file. */
    fun replaceLink(id: String, url: String) {
        if (activeJobs.containsKey(id)) return
        updateItem(id, forcePersist = true) {
            // The login of the old link may not fit the new one; the browser type and page do.
            val sameSite = Format.hostOf(it.url) == Format.hostOf(url)
            it.copy(url = url, resolvedUrl = null, error = null, headers = if (sameSite) it.headers else RequestHeaders.withoutSecrets(it.headers))
        }
        start(id)
    }

    /** Checksums of a finished file by name of the method. Reads the whole file. */
    fun checksums(id: String): Map<String, String>? = runCatching {
        val digests = listOf("MD5", "SHA-1", "SHA-256").associateWith(java.security.MessageDigest::getInstance)
        storage.read(item(id)!!)!!.use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digests.values.forEach { it.update(buffer, 0, read) }
            }
        }
        digests.mapValues { (_, digest) -> digest.digest().joinToString("") { "%02x".format(it) } }
    }.getOrNull()

    /** Hides a finished download or shows it again. */
    fun setHidden(id: String, hidden: Boolean): Result<Unit> = runCatching {
        val item = item(id) ?: throw IOException("The download is no longer there")
        if (item.files.size > 1) throw IOException("Downloads with several files cannot be hidden")
        val moved = storage.move(item, intoApp = hidden)
        updateItem(id, forcePersist = true) { it.copy(hidden = moved.hidden, storageUri = moved.storageUri, localPath = moved.localPath, savedTo = moved.savedTo, files = emptyList()) }
    }

    private class PageFile(val item: DownloadItem, val handle: StorageHandle)

    private val pageFiles = HashMap<String, PageFile>()

    /** Stores a file that arrives in pieces from a page, one after the other. Returns its name once it is complete. */
    @Synchronized
    fun savePageFile(ticket: String, name: String, mime: String, size: Long, offset: Long, data: ByteArray, page: String): String? {
        val file = pageFiles.getOrPut(ticket) {
            val type = Format.cleanMimeType(mime) ?: Format.mimeFromExtension(name)
            val item = DownloadItem(
                id = UUID.randomUUID().toString(), url = page, mimeType = type, totalBytes = size,
                fileName = Format.ensureExtension(Format.fileNameFromTitle(name.ifBlank { "File from ${Format.hostOf(page)}" }), type)
            )
            PageFile(item, storage.open(item, size))
        }
        try {
            val buffer = ByteBuffer.wrap(data)
            var position = offset
            while (buffer.hasRemaining()) position += file.handle.writeAt(buffer, position)
            if (position < size) return null
            file.handle.finalizeFile()
        } catch (e: IOException) {
            pageFiles.remove(ticket)
            file.handle.deleteFile()
            throw e
        }
        pageFiles.remove(ticket)
        val done = file.item.copy(
            status = DownloadStatus.COMPLETED, downloadedBytes = size, completedAt = System.currentTimeMillis(),
            storageUri = file.handle.uri, localPath = file.handle.localPath
        ).let { it.copy(savedTo = storage.placeOf(it)) }
        mutate(forcePersist = true) { it + done }
        DownloadNotifier.showCompleted(appContext, done)
        return done.fileName
    }

    /** Unpacks a finished ZIP file into a folder with its name. Returns how many files that were. */
    fun unzip(id: String): Result<Int> = runCatching {
        val item = item(id) ?: throw IOException("The file is no longer there")
        val folder = item.fileName.substringBeforeLast('.').ifBlank { "Archive" }
        var count = 0
        // Android refuses archives with names like "../file" altogether. Here such names are made harmless below.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) dalvik.system.ZipPathValidator.clearCallback()
        ZipInputStream(storage.read(item) ?: throw IOException("The file is no longer there")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                // Names in an archive must not lead out of the folder.
                val place = entry.name.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }.map(Format::sanitizeFileName)
                val name = place.lastOrNull() ?: continue
                val target = DownloadItem(id = "zip", url = "", fileName = name, mimeType = Format.mimeFromExtension(name))
                val handle = storage.open(target, -1L, (listOf(folder) + place.dropLast(1)).joinToString("/") + "/")
                try {
                    val buffer = ByteBuffer.allocate(256 * 1024)
                    var position = 0L
                    while (true) {
                        val read = zip.read(buffer.array(), 0, buffer.capacity())
                        if (read < 0) break
                        buffer.position(0).limit(read)
                        while (buffer.hasRemaining()) position += handle.writeAt(buffer, position)
                        buffer.clear()
                    }
                    handle.finalizeFile()
                } catch (e: IOException) {
                    handle.deleteFile()
                    throw e
                }
                count++
            }
        }
        if (count == 0) throw IOException("This archive is empty, damaged or has a password")
        count
    }

    /** Settings and finished or paused downloads, for a backup. */
    fun export(): Pair<AppSettings, List<DownloadItem>> = _settings.value to _downloads.value.map { it.copy(headers = RequestHeaders.withoutSecrets(it.headers)) }

    /** Adds what a backup holds. Downloads that are in the list already stay as they are. */
    fun restore(settings: AppSettings, downloads: List<DownloadItem>) {
        // Permission for a chosen folder does not move to another phone.
        updateSettings(settings.copy(folder = _settings.value.folder))
        mutate(forcePersist = true) { list ->
            val known = list.map { it.id }.toSet()
            list + downloads.filter { it.id !in known }.map { item ->
                val unfinished = item.status != DownloadStatus.COMPLETED
                val here = storage.exists(item)
                when {
                    unfinished && !here -> item.copy(status = DownloadStatus.PAUSED, wait = null, storageUri = null, localPath = null, resolvedUrl = null, completedChunks = emptyList(), downloadedBytes = 0L)
                    unfinished -> item.copy(status = DownloadStatus.PAUSED, wait = null)
                    else -> item
                }
            }
        }
    }

    /** Removes the entry and the file itself. */
    fun deleteWithFile(id: String) {
        val snapshot = item(id) ?: return
        if (activeJobs.containsKey(id)) return cancel(id)
        storage.deletePartial(snapshot)
        removeFromList(id)
    }

    fun resumeAll() {
        _downloads.value
            .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
            .sortedBy { it.createdAt }
            .forEach { start(it.id) }
    }

    fun cancelAllActive() {
        waitingInLine().forEach { cancel(it.id) }
        _downloads.value.filter { it.status.isActive }.forEach { cancel(it.id) }
    }

    private fun waitingInLine() = _downloads.value.filter { it.status == DownloadStatus.WAITING && it.wait != WaitReason.TIME }

    private fun removeFromList(id: String) {
        val active = activeJobs[id]
        if (active != null) {
            active.control.cancelled = true
            active.control.cancelActiveCalls()
        }
        startedAt.remove(id)
        mutate(forcePersist = true) { list -> list.filterNot { it.id == id } }
        DownloadNotifier.cancel(appContext, id)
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
            startDue()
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
        blocked(id, appSettings)?.let { reason ->
            hold(id, reason)
            return
        }

        var source: SiteSource.File? = null
        val site = item.site?.let(Sites::byId)
        if (site != null) {
            updateItem(id) { it.copy(status = DownloadStatus.PROBING, statusMessage = "Asking ${site.label}…", error = null) }
            notifyProgress()
            val found = try {
                withContext(Dispatchers.IO) { site.open(item.url, item.choice) }
            } catch (e: IOException) {
                val refused = e is StreamRefused || e is SiteLoginNeeded
                when {
                    control.cancelled -> storage.deletePartial(item)
                    control.paused -> finishPaused(id, null)
                    else -> fail(id, if (refused) e.message.orEmpty() else "Could not reach ${site.label}", retry = !refused)
                }
                return
            }
            found.name?.takeIf { item.chosenName == null }?.let { name -> item = updateItem(id) { it.copy(chosenName = name, fileName = name) } ?: return }
            when (found) {
                is SiteSource.Video -> return runStream(item.copy(headers = site.headers + found.headers), control, found.quality, found.gentle)
                is SiteSource.File -> source = found
                is SiteSource.Torrent -> return runTorrent(item, control, found)
            }
        }

        // 1) Probe the origin directly for name, size and Range support.
        val address = source?.url ?: item.url
        val headers = source?.headers ?: item.headers
        if (source == null && !item.stream && item.downloadedBytes > 0L && !item.resolvedUrl.isNullOrBlank()) {
            // Links run out and files change while a download rests. What is there already must not get mixed with something else.
            updateItem(id) { it.copy(status = DownloadStatus.PROBING, statusMessage = "Checking the link…", error = null) }
            notifyProgress()
            when (val now = withContext(Dispatchers.IO) { lookAgain(item, control) }) {
                is LinkNow.Same -> item = updateItem(id) { it.copy(resolvedUrl = now.url, headers = headersFor(now.url, item.url, it.headers), statusMessage = null) } ?: return
                is LinkNow.Other -> return fail(id, now.problem, retry = false)
                LinkNow.Unknown -> Unit // the engine finds out what is wrong
            }
        }
        val needsProbe = source != null || (item.resolvedUrl.isNullOrBlank() && !item.stream) ||
            (!item.stream && item.totalBytes <= 0L && item.downloadedBytes <= 0L)
        if (needsProbe) {
            updateItem(id) { it.copy(status = DownloadStatus.PROBING, statusMessage = "Reading file info from server…", error = null) }
            notifyProgress()
            val probe = try {
                DirectProbe.probe(address, headers, control)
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

            val stream = source == null && isStream(probe)
            val total = if (probe.totalBytes > 0L && !stream) probe.totalBytes else 0L
            // With a new link to the same file, what is already there stays.
            val keep = item.downloadedBytes > 0L && total > 0L && item.totalBytes == total && item.supportsRanges && probe.supportsRanges &&
                (item.storageUri != null || item.localPath != null)
            if (!keep && !stream) storage.deletePartial(item)
            val multipart = probe.supportsRanges && total >= Format.MIN_MULTIPART_BYTES
            val connections = appSettings.connections.coerceIn(8, 16)
            val chunkSize = if (multipart) Format.computeChunkSize(total, connections) else 0L
            item = updateItem(id, forcePersist = true) { current ->
                if (keep) current.copy(resolvedUrl = probe.finalUrl, headers = headersFor(probe.finalUrl, address, headers), statusMessage = null, error = null)
                else current.copy(
                    stream = stream,
                    storageUri = null,
                    localPath = null,
                    resolvedUrl = probe.finalUrl,
                    fileName = when {
                        stream -> streamName(current.chosenName ?: probe.fileName, probe.finalUrl)
                        // The site has told the name; what the server calls an encrypted file says nothing.
                        source != null -> current.chosenName ?: probe.fileName
                        else -> current.chosenName?.let { Format.ensureExtension(it, probe.mimeType) } ?: probe.fileName
                    },
                    headers = headersFor(probe.finalUrl, address, headers),
                    mimeType = if (source?.key != null) Format.mimeFromExtension(current.fileName) else probe.mimeType,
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

        if (item.stream) {
            runStream(item, control)
            return
        }

        val free = storage.freeBytes(item)
        val needed = item.totalBytes - item.downloadedBytes
        if (free != null && needed + SPARE_BYTES > free) {
            return fail(id, "Not enough space: ${Format.formatBytes(needed)} are needed and ${Format.formatBytes(free)} are free", retry = false)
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
            runEngine(item, control, inParts = false, source)
            return
        }

        // 3) Multipart: start at once on direct lanes; the finder adds proxies as it finds them.
        item = updateItem(id, forcePersist = true) { current ->
            current.copy(
                lanes = LanePlanner.start(current.connections, current.lanes, current.useProxies),
                status = DownloadStatus.QUEUED,
                scanTested = 0,
                scanTotal = 0,
                proxiesFound = 0,
                statusMessage = null
            )
        } ?: return
        runEngine(item, control, inParts = true, source)
    }

    private sealed interface LinkNow {
        class Same(val url: String) : LinkNow
        class Other(val problem: String) : LinkNow
        data object Unknown : LinkNow
    }

    /** Whether the link of an unfinished download still leads to the same file. Tries the original link when the address behind it has run out. */
    private fun lookAgain(item: DownloadItem, control: DownloadControl): LinkNow {
        var page = false
        for (address in listOfNotNull(item.resolvedUrl, item.url).distinct()) {
            val probe = runCatching { DirectProbe.probe(address, item.headers, control) }.getOrNull() ?: continue
            val total = probe.totalBytes
            when {
                total > 0L && total == item.totalBytes -> return LinkNow.Same(probe.finalUrl)
                probe.mimeType == "text/html" && item.mimeType != "text/html" -> page = true
                total > 0L && item.totalBytes > 0L -> return LinkNow.Other(
                    "The server now sends another file (${Format.formatBytes(total)} instead of ${Format.formatBytes(item.totalBytes)}). Use a new link, or delete this download and start again."
                )
            }
        }
        return if (page) LinkNow.Other("The link has run out and now leads to a web page. Open the page again and choose \"Use a new link\" in the menu.") else LinkNow.Unknown
    }

    private fun isStream(probe: ProbeResult): Boolean =
        probe.mimeType.contains("mpegurl", ignoreCase = true) || probe.finalUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

    /** Playlists are usually called "master" or "index", so the site's name says more. */
    private fun streamName(name: String, url: String): String {
        val base = name.substringBeforeLast('.').ifBlank { "video" }
        val generic = base.lowercase() in setOf("master", "index", "playlist", "video", "stream", "chunklist", "manifest")
        return (if (generic) "Video from ${Format.hostOf(url)}" else base) + ".mp4"
    }

    /** Runs [work] with mobile data at hand, if [possible] and the user wants it. */
    private suspend fun <T> boosted(possible: Boolean, work: suspend () -> T): T {
        if (!possible) return work()
        mobileData.begin()
        return try {
            work()
        } finally {
            mobileData.end()
        }
    }

    /** Shows the progress of something that does not come in lanes. */
    private fun showProgress(id: String, bytes: Long, total: Long, speed: Long, note: String) {
        updateItem(id) { current ->
            if (!current.status.isActive) current
            else current.copy(
                status = DownloadStatus.DOWNLOADING, downloadedBytes = bytes, totalBytes = total, speedBps = speed,
                statusMessage = note, retries = if (speed > 0L) 0 else current.retries
            )
        }
        notifyProgress()
    }

    private suspend fun runTorrent(item: DownloadItem, control: DownloadControl, source: SiteSource.Torrent) {
        updateItem(item.id) { it.copy(status = DownloadStatus.DOWNLOADING, lanes = emptyList(), statusMessage = "Starting the torrent…") }
        val engine = TorrentEngine(item, control, storage, storage.torrentFolder(item), source.description, source.files) { bytes, total, speed, note ->
            showProgress(item.id, bytes, total, speed, note)
        }
        settle(item.id, control, engine.run())
    }

    private suspend fun runStream(item: DownloadItem, control: DownloadControl, quality: StreamQuality? = null, gentle: Boolean = false) {
        val id = item.id
        val ready = updateItem(id) { current ->
            val lanes = LanePlanner.start(current.connections, current.lanes, current.useProxies && !gentle)
            current.copy(
                status = DownloadStatus.DOWNLOADING, stream = true, scanTested = 0, scanTotal = 0, proxiesFound = 0, statusMessage = "Reading the stream…",
                // Sites with a reader of their own hand out links for this phone alone and do not like many connections.
                lanes = if (!gentle) lanes else lanes.take(SITE_STREAM_LANES)
            )
        } ?: return
        var finder: ProxyFinder? = null
        var tooFull = false
        val engine = StreamEngine(
            ready, control, storage, storage.streamFolder(item), quality,
            finderFor = { target, allowed, prober ->
                proxiesFor(ready, control, prober, target, enabled = allowed && !gentle).also { finder = it }
            },
            maxLanes = if (!gentle) MAX_LANES else 0,
            mobile = mobileData.route.takeIf { !gentle }
        ) { now ->
            updateItem(id) { current ->
                if (!current.status.isActive) return@updateItem current
                if (now.speed > 0L && !tooFull) {
                    // A finished video is copied once, so for a moment it is there twice.
                    val free = storage.freeBytes(current)
                    val needed = if (now.bytes > 20_000_000L) (now.total - now.bytes).coerceAtLeast(0L) + now.total else 0L
                    if (free != null && needed + SPARE_BYTES > free) {
                        tooFull = true
                        notes[id] = "Paused: about ${Format.formatBytes(needed)} are needed to finish and ${Format.formatBytes(free)} are free"
                        control.paused = true
                        control.cancelActiveCalls()
                    }
                }
                val proxies = finder?.takeIf { it.wanted }?.let { " · " + laneMessage(current, it) }.orEmpty()
                current.copy(
                    status = DownloadStatus.DOWNLOADING, downloadedBytes = now.bytes, totalBytes = now.total, speedBps = now.speed,
                    retries = if (now.speed > 0L) 0 else current.retries,
                    proxyBytes = maxOf(current.proxyBytes, now.proxyBytes),
                    mobileBytes = maxOf(current.mobileBytes, now.mobileBytes),
                    proxiesFound = finder?.activeCount ?: 0,
                    lanes = if (now.lanes.isEmpty()) current.lanes.map { it.copy(speedBps = 0L) } else LanePlanner.showAll(current.lanes, now.lanes),
                    statusMessage = if (now.lanes.isEmpty()) now.note else now.note + proxies
                )
            }
            notifyProgress()
        }
        settle(id, control, boosted(!gentle) { engine.run() })
        saveBook()
        restock()
    }

    /**
     * After a redirect to another site the first site's login is of no use and none of its
     * business. If the browser is logged in there as well, that login is taken instead.
     */
    private fun headersFor(finalUrl: String, firstUrl: String, headers: Map<String, String>): Map<String, String> {
        if (Format.hostOf(finalUrl) == Format.hostOf(firstUrl)) return headers
        val rest = RequestHeaders.withoutSecrets(headers)
        if (rest.size == headers.size) return rest
        val login = runCatching { CookieManager.getInstance().getCookie(finalUrl) }.getOrNull()
        return if (login.isNullOrBlank()) rest else rest + ("Cookie" to login)
    }

    private fun finderFor(item: DownloadItem, control: DownloadControl, prober: ProxyProber, proxies: Boolean): ProxyFinder {
        val url = item.resolvedUrl ?: item.url
        return proxiesFor(item, control, prober, ProxyScanner.target(url, item.totalBytes, RUN_BYTES), proxies && RequestHeaders.canUseProxies(url, item.headers))
    }

    /** A finder of proxies that can load [target] for this download. */
    private fun proxiesFor(item: DownloadItem, control: DownloadControl, prober: ProxyProber, target: ProbeTarget, enabled: Boolean): ProxyFinder {
        val searched = AtomicLong(0L)
        return ProxyFinder(
            lanes = LanePlanner.laneCount(item.connections) - 1,
            book = book,
            search = { request ->
                scanLock.withLock {
                    ProxyScanner(book, prober = prober, tuning = ScanTuning.background(request.round)).scan(
                        ScanRequest(
                            target = target,
                            server = Format.hostOf(target.url),
                            count = request.count,
                            gateMbps = item.minProxySpeedMbps,
                            neededMbps = request.minSpeedMbps,
                            maxCandidates = _settings.value.scanLimit,
                            skip = request.skip
                        ),
                        shouldStop = { control.shouldStop || !wants(item.id) },
                        onFound = request.onFound,
                        onState = { state ->
                            // Shows everything that is at hand, not only what this search found.
                            _proxyScan.value = state.copy(found = (state.found + book.working()).distinctBy { it.url }, target = poolTarget(_settings.value))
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
            enabled = enabled,
            allowed = { wants(item.id) },
            verify = { proxy -> prober.check(proxy, target) is ProxyCheck.Usable }
        )
    }

    private fun wants(id: String): Boolean = item(id)?.useProxies != false

    /** One line about the proxy lanes while a download runs. */
    private fun laneMessage(item: DownloadItem, finder: ProxyFinder): String {
        val lanes = LanePlanner.laneCount(item.connections) - 1
        val active = finder.activeCount
        val fastDirect = finder.minSpeedMbps > item.minProxySpeedMbps
        return when {
            !item.useProxies -> "Without proxies"
            !finder.enabled && item.site != null -> "Direct lanes only on ${Sites.byId(item.site)?.label}"
            !finder.enabled -> "Direct only, so that your login never passes through a proxy unencrypted"
            finder.addressBound -> "This link only works from your own address, so proxies can't help"
            active >= lanes -> "All $lanes proxy lanes running"
            fastDirect -> "$active of $lanes lanes on proxies · direct is fast here, so proxies must beat ${Format.formatMbps(finder.minSpeedMbps)}"
            item.scanTotal > 0 -> "$active of $lanes lanes on proxies · finding more (${item.scanTested} tested)"
            else -> "$active of $lanes lanes on proxies"
        }
    }

    private suspend fun runEngine(item: DownloadItem, control: DownloadControl, inParts: Boolean, source: SiteSource.File?) {
        val id = item.id
        var finder: ProxyFinder? = null
        val engine = DownloadEngine(
            item = item,
            control = control,
            storageManager = storage,
            // MEGA gives each file a few fast connections; more of them only draw errors.
            maxLanes = if (item.site == Mega.id) 0 else MAX_LANES,
            // A second address would get around MEGA's limit for each of them.
            mobile = mobileData.route.takeIf { item.site != Mega.id },
            finderFor = if (inParts) { prober -> finderFor(item, control, prober, source?.directOnly != true).also { finder = it } } else null,
            transform = source?.key?.let { key -> key::decrypt },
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
                            mobileBytes = snapshot.mobileBytes,
                            proxiesFound = finder?.activeCount ?: 0,
                            retries = if (snapshot.speedBps > 0L) 0 else current.retries,
                            lanes = if (snapshot.lanes.isEmpty()) current.lanes else LanePlanner.showAll(current.lanes, snapshot.lanes),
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
            onStorageReady = { handle ->
                updateItem(id, forcePersist = true) { current ->
                    (if (handle.created) current.fromScratch() else current).copy(
                        storageUri = handle.uri ?: current.storageUri,
                        localPath = handle.localPath ?: current.localPath
                    )
                }
            }
        )

        updateItem(id) { current ->
            if (current.status.isActive) current.copy(status = DownloadStatus.DOWNLOADING, statusMessage = null) else current
        }
        notifyProgress()
        val outcome = boosted(inParts && item.site != Mega.id) { engine.run() }
        settle(id, control, outcome)
        if (inParts) {
            saveBook()
            restock()
        }
    }

    /** Records how a run ended. */
    private fun settle(id: String, control: DownloadControl, outcome: EngineOutcome) {
        if (control.cancelled) {
            item(id)?.let { storage.deletePartial(it) } ?: run {
                // The record is already gone; the engine has deleted its own handle.
            }
            return
        }
        when (outcome) {
            is EngineOutcome.Completed -> {
                val place = item(id)?.let { storage.placeOf(it.copy(storageUri = outcome.storageUri ?: it.storageUri, localPath = outcome.localPath ?: it.localPath)) }
                val finished = updateItem(id, forcePersist = true) { current ->
                    val total = if (current.totalBytes > 0L && !current.stream) current.totalBytes else outcome.totalBytes
                    current.withRunTime().copy(
                        savedTo = place,
                        status = DownloadStatus.COMPLETED,
                        totalBytes = total,
                        downloadedBytes = outcome.totalBytes,
                        completedAt = System.currentTimeMillis(),
                        headers = emptyMap(),
                        fileName = outcome.fileName ?: current.fileName,
                        mimeType = outcome.mimeType ?: current.mimeType,
                        files = outcome.files,
                        speedBps = 0L,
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
                if (control.paused) finishPaused(id, null) else fail(id, outcome.message, outcome.retry)
            }
            EngineOutcome.Cancelled -> {
                item(id)?.let { storage.deletePartial(it) }
            }
        }
    }

    private fun finishPaused(id: String, downloadedBytes: Long?) {
        settlePaused(id, downloadedBytes)
        // Not the user's wish but a rule: it goes on by itself.
        held.remove(id)?.let { hold(id, it) }
    }

    private fun settlePaused(id: String, downloadedBytes: Long?) {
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
                current.withRunTime().copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = partial,
                    speedBps = 0L,
                    error = null,
                    statusMessage = notes.remove(id) ?: pauseMessage ?: if (restartNote) {
                        "Paused — server doesn't support resume. Tap resume to restart."
                    } else {
                        "Paused — tap resume to continue"
                    },
                    lanes = current.lanes.map { it.copy(speedBps = 0L, alive = true) }
                )
            }
        }
    }

    private fun fail(id: String, message: String, retry: Boolean = true) {
        val item = item(id)
        // Refusals (HTTP 4xx) stay refusals, except "busy" and "too many requests".
        val code = Regex("""HTTP (\d{3})""").find(message)?.groupValues?.get(1)?.toInt()
        val refused = code != null && code in 400..499 && code != 408 && code != 429
        val full = message.contains("space", ignoreCase = true)
        if (item != null && retry && !refused && !full && _settings.value.autoRetry && item.retries < RETRY_AFTER_MS.size) {
            val wait = RETRY_AFTER_MS[item.retries]
            AppLog.log { "dl ${id.take(4)} failed: ${withoutLinks(message)}, next attempt in ${wait / 1000} s" }
            updateItem(id) { it.copy(retries = it.retries + 1, error = message) }
            hold(id, WaitReason.RETRY, System.currentTimeMillis() + wait)
            scope.launch {
                delay(wait + 200L)
                startDue()
            }
            return
        }
        AppLog.log { "dl ${id.take(4)} failed: ${withoutLinks(message)}" }
        val failed = updateItem(id, forcePersist = true) { current ->
            val partial = if (current.multipart && current.chunkSize > 0L && current.totalBytes > 0L) {
                Format.completedBytes(current.completedChunks, current.chunkSize, current.totalBytes)
            } else {
                current.downloadedBytes
            }
            current.withRunTime().copy(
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

    private fun withoutLinks(message: String) = message.replace(Regex("""https?://\S+"""), "link")

    private fun listenForPower() {
        val plugged = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch {
                    delay(1_500L) // the battery reports a little later than the plug
                    applyRules()
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(Intent.ACTION_POWER_DISCONNECTED) }
        ContextCompat.registerReceiver(appContext, plugged, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun startService(action: String, id: String?) {
        val intent = Intent(appContext, DownloadService::class.java).apply {
            this.action = action
            if (id != null) putExtra(DownloadService.EXTRA_ID, id)
        }
        runCatching { ContextCompat.startForegroundService(appContext, intent) }
            .onFailure { AppLog.log { "service not started: ${it.javaClass.simpleName}" } }
    }

    init {
        // Last, because it may start downloads right away.
        network.onChange { applyRules() }
        listenForPower()
    }

    companion object {
        /** Direct connections one download may open when each of them adds speed. */
        const val MAX_LANES = 32

        /** What a proxy usually delivers over one connection; its start-up time counts against that. */
        const val RUN_BYTES = 4_194_304L

        const val SITE_STREAM_LANES = 6

        /** Always left free, for the phone itself. */
        const val SPARE_BYTES = 150L * 1024 * 1024
        private const val RESTOCK_DELAY_MS = 3_000L
        private const val FRESH_MS = 30 * 60_000L

        /** Pauses before each automatic new attempt. */
        private val RETRY_AFTER_MS = longArrayOf(15_000L, 60_000L, 180_000L, 600_000L)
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
