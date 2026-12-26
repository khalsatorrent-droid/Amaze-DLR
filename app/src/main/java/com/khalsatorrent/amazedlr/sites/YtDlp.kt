package com.khalsatorrent.amazedlr.sites

import android.content.Context
import android.os.Build
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.network.NetworkClients
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.thread
import kotlin.concurrent.write

/**
 * yt-dlp (github.com/yt-dlp/yt-dlp), which knows how to find the video on the pages of many
 * sites. It runs on the phone, through the library youtubedl-android (GPL-3.0), and only
 * reads the page; the app's own engine does the downloading.
 *
 * Sites change often, so yt-dlp has to be newer than the app: it is fetched from its own
 * releases on GitHub, checked against the checksum published there and tried once before it
 * replaces the one in use. The idea of keeping it fresh this way comes from Maglev
 * (github.com/Kaos599/Maglev, GPL-3.0).
 */
object YtDlp {
    /** The site wants a login. */
    class NeedsLogin(message: String) : StreamRefused(message)

    /** yt-dlp did not understand the page. A newer one may. */
    class Unreadable(message: String) : StreamRefused(message)

    private lateinit var app: Context
    private val prefs by lazy { app.getSharedPreferences("video_reader", Context.MODE_PRIVATE) }
    private val folder get() = File(File(app.noBackupFilesDir, YoutubeDL.baseName), YoutubeDL.ytdlpDirName)
    private val inUse get() = File(folder, YoutubeDL.ytdlpBin)
    private val before get() = File(folder, YoutubeDL.ytdlpBin + ".before")

    /** Reading may go on side by side, but not while the file is replaced. */
    private val lock = ReentrantReadWriteLock()
    private val clock = Executors.newSingleThreadScheduledExecutor { work -> Thread(work, "video-reader-clock").apply { isDaemon = true } }
    private val runs = AtomicLong()

    private val _step = MutableStateFlow<String?>(null)

    /** What is going on, for the one who waits. */
    val step = _step.asStateFlow()

    private val _version = MutableStateFlow<String?>(null)

    /** The version in use, or null before the first use. */
    val version = _version.asStateFlow()

    fun setup(context: Context) {
        app = context.applicationContext
        _version.value = prefs.getString(VERSION, null)
    }

    /**
     * Reads the page at [url].
     *
     * @param cookies the login of the browser for this site, as lines of a cookie file
     */
    internal fun read(url: String, cookies: String? = null): List<VideoPage> {
        require(url.startsWith("http://") || url.startsWith("https://")) { "Not a web address" }
        prepare()
        val answer = try {
            ask(url, cookies)
        } catch (problem: Unreadable) {
            // Perhaps the site has changed and yt-dlp already knows.
            if (System.currentTimeMillis() - prefs.getLong(CHECKED, 0L) < RECHECK_MS || !update()) throw problem
            ask(url, cookies)
        } finally {
            _step.value = null
        }
        val pages = VideoPage.parse(answer, av1 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        if (System.currentTimeMillis() - prefs.getLong(CHECKED, 0L) > FRESH_MS) refresh()
        return pages
    }

    /** Looks for a newer one, for the next time. Happens at most once a day, and only when it is used. */
    private fun refresh() {
        thread(name = "video-reader-update", isDaemon = true) { runCatching { prepare(); update() } }
    }

    @Synchronized
    private fun prepare() {
        if (ready) return
        val first = !inUse.exists()
        if (first) _step.value = "Getting ready. This takes a moment the first time…"
        lock.write {
            // The app was closed while it tried a new one.
            if (before.exists()) before.renameTo(inUse)
            try {
                YoutubeDL.init(app)
            } catch (e: YoutubeDLException) {
                AppLog.log { "video reader: ${e.message?.take(200)} ${e.cause?.javaClass?.simpleName ?: ""}" }
                throw StreamRefused("The video reader could not be set up. It needs about 60 MB of free space.")
            } catch (e: UnsatisfiedLinkError) {
                throw StreamRefused("The video reader does not work on this phone")
            }
        }
        // The one inside the app is as old as the app.
        if (prefs.getLong(CHECKED, 0L) == 0L) update()
        ready = true
    }

    @Volatile
    private var ready = false

    private fun ask(url: String, cookies: String?): String {
        _step.value = "Reading the page…"
        val login = cookies?.let { lines -> File.createTempFile("login", ".txt", app.noBackupFilesDir).apply { writeText("# Netscape HTTP Cookie File\n$lines\n") } }
        val began = System.currentTimeMillis()
        try {
            val request = YoutubeDLRequest(url)
                .addOption("--dump-json").addOption("--ignore-errors").addOption("--no-playlist").addOption("--no-warnings")
                .addOption("--playlist-end", MAX_VIDEOS).addOption("--socket-timeout", 20)
            login?.let { request.addOption("--cookies", it.path) }
            request.addCommands(listOf("--"))
            val answer = lock.read { run(request, READ_MS) }
            AppLog.log { "video reader: read ${hostOf(url)} in ${(System.currentTimeMillis() - began) / 1000} s" + if (login != null) " with your login" else "" }
            if (answer.isBlank()) throw StreamRefused("There is no video in this post")
            return answer
        } catch (e: YoutubeDLException) {
            throw understand(e.message.orEmpty(), hostOf(url))
        } catch (e: InterruptedException) {
            throw IOException("Interrupted", e)
        } finally {
            login?.delete()
        }
    }

    /** Runs yt-dlp and stops it when it takes longer than [limitMs]. */
    private fun run(request: YoutubeDLRequest, limitMs: Long): String {
        val id = "read-${runs.incrementAndGet()}"
        val stop = clock.schedule({ YoutubeDL.destroyProcessById(id) }, limitMs, TimeUnit.MILLISECONDS)
        try {
            return YoutubeDL.execute(request, id, null).out
        } catch (e: YoutubeDL.CanceledException) {
            throw IOException("The page took too long to answer")
        } finally {
            stop.cancel(false)
        }
    }

    /**
     * Fetches the newest yt-dlp and tries it. True when there is a new one now; the old one
     * stays when anything about the new one is not right.
     */
    @Synchronized
    fun update(): Boolean {
        val fresh = File(folder, YoutubeDL.ytdlpBin + ".new")
        try {
            _step.value = "Getting the newest video reader (3 MB)…"
            val (tag, sum) = newest() ?: return false
            prefs.edit().putLong(CHECKED, System.currentTimeMillis()).apply()
            if (sum == prefs.getString(BROKEN, null)) return false
            if (inUse.exists() && sum == sumOf(inUse)) {
                remember(tag)
                return false
            }
            fetch("$RELEASES/download/$tag/yt-dlp", fresh)
            if (sumOf(fresh) != sum) {
                AppLog.log { "video reader: $tag did not arrive whole" }
                return false
            }
            val works = lock.write {
                inUse.renameTo(before)
                fresh.renameTo(inUse)
                val answer = runCatching { run(YoutubeDLRequest(emptyList<String>()).addOption("--version"), TRY_MS).trim() }
                val ok = answer.getOrNull()?.startsWith("20") == true
                if (ok) before.delete() else before.renameTo(inUse)
                if (!ok) AppLog.log { "video reader: $tag does not run here: ${(answer.exceptionOrNull()?.message ?: answer.getOrNull()).orEmpty().takeLast(200)}" }
                ok
            }
            if (works) remember(tag) else prefs.edit().putString(BROKEN, sum).apply()
            return works
        } catch (e: IOException) {
            AppLog.log { "video reader: no update, ${e.javaClass.simpleName}" }
            return false
        } finally {
            fresh.delete()
            _step.value = null
        }
    }

    private fun remember(tag: String) {
        if (_version.value != tag) AppLog.log { "video reader: now yt-dlp $tag" }
        _version.value = tag
        prefs.edit().putString(VERSION, tag).apply()
    }

    /** The name of the newest release and the SHA-256 of its file. */
    private fun newest(): Pair<String, String>? = NetworkClients.listClient().newCall(Request.Builder().url("$RELEASES/latest/download/SHA2-256SUMS").build()).execute().use { response ->
        if (!response.isSuccessful) return null
        // On the way to the file, GitHub names the release.
        val tag = generateSequence(response) { it.priorResponse }.firstNotNullOfOrNull { TAG.find(it.request.url.toString())?.groupValues?.get(1) } ?: return null
        val sum = response.body?.string().orEmpty().lineSequence().firstNotNullOfOrNull { SUM.matchEntire(it.trim())?.groupValues?.get(1) } ?: return null
        tag to sum.lowercase()
    }

    private fun fetch(url: String, to: File) {
        NetworkClients.listClient().newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty file")
            if (body.contentLength() > MAX_BYTES) throw IOException("Too large")
            to.outputStream().use { out ->
                body.byteStream().copyTo(out)
                out.fd.sync()
            }
        }
    }

    private fun sumOf(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65_536)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Turns what yt-dlp says into what it means for the user. */
    internal fun understand(text: String, host: String): IOException {
        val said = text.lineSequence().filter { it.startsWith("ERROR:") }.joinToString(" ").ifEmpty { text.takeLast(400) }
        AppLog.log { "video reader: $host: " + said.replace(Regex("""https?://\S+"""), "link").take(240) }
        val low = said.lowercase()
        fun has(vararg words: String) = words.any { it in low }
        return when {
            has("drm protect", "is drm", "drm-protect") -> StreamRefused("This video is copy-protected and cannot be saved")
            has("impersonat", "tls fingerprint") -> StreamRefused("This site does not answer programs. Open the page in the app's browser and play the video there; it then usually shows up under \"files found\".")
            has("not a bot", "http error 429", "too many requests") -> StreamRefused("The site is not answering this connection at the moment. Try later, or on another network.")
            has("private video", "video is private", "is a private", "protected tweet") -> NeedsLogin("This video is private")
            has("--cookies", "log in", "login", "logged-in", "logged in", "sign in", "account authentication", "registered users", "authorized to view") -> NeedsLogin("The site only shows this to people who are logged in")
            has("in your country", "from your location", "geo restrict", "geo-restrict", "in your region") -> StreamRefused("This video is not available in your country")
            has("no video in", "no video could be found", "no media", "there is no video", "no video formats") -> StreamRefused("There is no video in this post")
            has("unsupported url") -> StreamRefused("The app found no video on this page")
            has("removed", "deleted", "no longer available", "does not exist", "http error 404", "http error 410", "not found", "video unavailable", "suspended") -> StreamRefused("This video is no longer there")
            has("timed out", "name resolution", "no address associated", "unreachable", "failed to resolve", "connection refused", "connection reset", "network is") -> IOException("The site could not be reached")
            else -> Unreadable("The app does not understand this page yet. Its video reader updates itself, so it may work in a few days.")
        }
    }

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').substringBefore(':')

    private const val RELEASES = "https://github.com/yt-dlp/yt-dlp/releases"
    private val TAG = Regex("""/releases/download/([0-9A-Za-z._-]{1,64})/SHA2-256SUMS$""")
    private val SUM = Regex("""([0-9a-fA-F]{64})\s+\*?yt-dlp""")
    private const val VERSION = "version"
    private const val CHECKED = "checked"
    private const val BROKEN = "broken"
    private const val MAX_BYTES = 30_000_000L
    private const val MAX_VIDEOS = 50
    private const val FRESH_MS = 24 * 3_600_000L
    private const val RECHECK_MS = 3_600_000L
    private const val READ_MS = 120_000L
    private const val TRY_MS = 90_000L
}
