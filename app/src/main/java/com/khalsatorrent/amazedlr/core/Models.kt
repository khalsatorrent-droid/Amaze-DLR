package com.khalsatorrent.amazedlr.core

import kotlinx.serialization.Serializable

@Serializable
enum class DownloadStatus {
    PROBING,
    SCANNING,
    QUEUED,
    DOWNLOADING,
    PAUSED,

    /** Starts by itself later, see [WaitReason]. */
    WAITING,
    COMPLETED,
    FAILED;

    val isActive: Boolean
        get() = this == PROBING || this == SCANNING || this == QUEUED || this == DOWNLOADING

    val isFinished: Boolean
        get() = this == COMPLETED || this == FAILED
}

@Serializable
enum class WaitReason { TURN, TIME, WIFI, RETRY, CHARGING, HOURS }

@Serializable
data class LaneInfo(
    val index: Int,
    val label: String,
    val proxyUrl: String? = null,
    val protocol: String = "direct",
    val country: String? = null,
    val anonymity: String? = null,
    val speedMbps: Double = 0.0,
    val isDirect: Boolean = true,
    val isFallback: Boolean = false,
    val bytesDownloaded: Long = 0,
    val chunksCompleted: Int = 0,
    val speedBps: Long = 0,
    val alive: Boolean = true,
    /** Looking for a proxy and not downloading yet. */
    val waiting: Boolean = false,
    /** Proxies this lane has used so far, including the current one. */
    val proxiesUsed: Int = 0
)

@Serializable
data class DownloadItem(
    val id: String,
    val url: String,
    val resolvedUrl: String? = null,
    val fileName: String = "Preparing…",
    val mimeType: String = "application/octet-stream",
    val totalBytes: Long = 0,
    val downloadedBytes: Long = 0,
    val status: DownloadStatus = DownloadStatus.PROBING,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val error: String? = null,
    val connections: Int = 8,
    val chunkSize: Long = 0,
    val totalChunks: Int = 0,
    val completedChunks: List<Int> = emptyList(),
    val lanes: List<LaneInfo> = emptyList(),
    val supportsRanges: Boolean = true,
    val multipart: Boolean = true,
    val storageUri: String? = null,
    val localPath: String? = null,
    val speedBps: Long = 0,
    val minProxySpeedMbps: Double = ProxyGate.DEFAULT_MBPS,
    val proxiesFound: Int = 0,
    val directFallback: Boolean = true,
    /** False downloads with direct connections only. Can be changed while it runs. */
    val useProxies: Boolean = true,
    val statusMessage: String? = null,
    val scanTested: Int = 0,
    val scanTotal: Int = 0,
    /** Bytes that came through proxies. */
    val proxyBytes: Long = 0,
    /** Bytes that Boost brought over mobile data. */
    val mobileBytes: Long = 0,
    /** How long it has been running, without the time it was paused or waiting. */
    val activeMs: Long = 0,
    /** The folder of the finished file in words, such as "Downloads/AmazeDLR". */
    val savedTo: String? = null,
    /** Sent with every request; may hold a login, so they are deleted when the download is done. */
    val headers: Map<String, String> = emptyMap(),
    /** Name chosen by the user, which wins over the server's. */
    val chosenName: String? = null,
    /** A video stream (HLS) rather than a file. */
    val stream: Boolean = false,
    /** Highest picture height wanted for a stream; 0 is the best there is. */
    val streamHeight: Int = 0,
    /** The site that has to be asked for the file at every start, and what was chosen there. */
    val site: String? = null,
    val choice: String = "",
    /** Everything a download with several files has saved. [storageUri] or [localPath] is the largest. */
    val files: List<String> = emptyList(),
    /** Kept inside the app and only listed after unlocking. */
    val hidden: Boolean = false,
    val wait: WaitReason? = null,
    /** When a waiting download starts, 0 when that depends on something else. */
    val startAt: Long = 0,
    /** Automatic new attempts since the last progress. */
    val retries: Int = 0
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat()
        } else {
            0f
        }

    val isIndeterminate: Boolean
        get() = totalBytes <= 0L && status == DownloadStatus.DOWNLOADING

    /** Share of the file that came through proxies, 0..100. */
    val proxyPercent: Int
        get() = if (totalBytes > 0L) (proxyBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else 0

    /** Bytes per second over the whole time it was running, 0 when that is not known. */
    val averageSpeedBps: Long
        get() = if (activeMs > 0L) (downloadedBytes.toDouble() * 1000.0 / activeMs).toLong() else 0L

    /** The same download with nothing of its file there yet. */
    fun fromScratch(): DownloadItem = copy(
        downloadedBytes = 0L, completedChunks = emptyList(), proxyBytes = 0L, mobileBytes = 0L, activeMs = 0L,
        lanes = lanes.map { it.copy(bytesDownloaded = 0L, chunksCompleted = 0) }
    )
}

@Serializable
data class ProxyCandidate(
    val url: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val country: String? = null,
    val city: String? = null,
    val anonymity: String = "unknown",
    val source: String = "Proxifly",
    val https: Boolean = false,
    val score: Int = 1,
    val speedMbps: Double = 0.0,
    val latencyMs: Long = 0,
    val lastTestedAt: Long = 0,
    /** Failed re-tests since this proxy last passed; it leaves the pool after two. */
    val failures: Int = 0,
    /** From when to when it has worked whenever it was asked. Those that last are rare and worth more than fast ones. */
    val workedSince: Long = 0,
    val workedUntil: Long = 0
) {
    val displayHost: String
        get() = "$host:$port"
}

@Serializable
data class ProxyScanState(
    val active: Boolean = false,
    val phase: String = "Idle",
    val tested: Int = 0,
    val totalCandidates: Int = 0,
    val found: List<ProxyCandidate> = emptyList(),
    val target: Int = 0,
    val elapsedMs: Long = 0,
    val message: String? = null,
    val source: String = "Free proxy lists",
    val finishedAt: Long? = null
) {
    val bestSpeedMbps: Double
        get() = found.maxOfOrNull { it.speedMbps } ?: 0.0
}

@Serializable
data class AppSettings(
    val connections: Int = 8,
    val minProxySpeedMbps: Double = ProxyGate.DEFAULT_MBPS,
    val scanLimit: Int = ProxyGate.DEFAULT_SCAN_LIMIT,
    val directFallback: Boolean = true,
    /** For new downloads; each one can be changed. */
    val useProxies: Boolean = true,
    /** Use mobile data next to Wi-Fi, up to a limit in MB per day or month; 0 is no limit. */
    val boost: Boolean = false,
    val boostLimitMb: Int = 1024,
    val boostMonthly: Boolean = false,
    /** Boost normally pauses while Android's battery saver is on. */
    val boostInBatterySaver: Boolean = false,
    /** Download only while the phone charges, or only between two times, in minutes after midnight. */
    val onlyCharging: Boolean = false,
    val onlyHours: Boolean = false,
    val hoursFrom: Int = 23 * 60,
    val hoursUntil: Int = 7 * 60,
    val wifiOnly: Boolean = false,
    val themeMode: String = "dark",
    val autoStartShared: Boolean = true,
    /** Keep a diagnostic log on the phone. */
    val logging: Boolean = true,
    val searchEngine: String = "google",
    val blockAds: Boolean = true,
    /** Uses two more filter lists, against "We use cookies" banners. */
    val hideCookieNotices: Boolean = false,
    val blockPopups: Boolean = true,
    /** What a swipe on a page opens, see [SwipeAction]. */
    val swipeLeft: String = SwipeAction.BOOKMARKS.key,
    val swipeRight: String = SwipeAction.OVERVIEW.key,
    /** Downloads running at the same time. */
    val maxActive: Int = 3,
    /** For all downloads together, 0 is unlimited. */
    val speedLimitKb: Int = 0,
    val autoRetry: Boolean = true,
    /** Videos, music and so on each get a folder of their own. */
    val sortFolders: Boolean = false,
    /** Chosen with Android's folder picker; null is Downloads/AmazeDLR. */
    val folder: String? = null,
    /** Offer to download a link that was copied in another app. */
    val watchClipboard: Boolean = true,
    /** Order of the list of downloads, see [DownloadList.Sort]. */
    val listSort: String = DownloadList.Sort.NEWEST.key,
    /** Look for new versions of the app when it starts. */
    val checkUpdates: Boolean = true
)
