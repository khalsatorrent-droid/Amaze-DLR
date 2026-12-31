package com.khalsatorrent.amazedlr.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebIconDatabase
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ProfileStore
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.FileKind
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.TransferGuard
import com.khalsatorrent.amazedlr.network.DirectProbe
import com.khalsatorrent.amazedlr.sites.SiteWeb
import com.khalsatorrent.amazedlr.stream.StreamFetcher
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.khalsatorrent.amazedlr.stream.TrackSource
import com.khalsatorrent.amazedlr.torrent.Torrents
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The browser behind the screen: tabs, pages and what happens on them. It lives as long as
 * the app's view model, so pages survive switching to another part of the app.
 *
 * Pages get no access to the app. A script of the app in each page reports media addresses
 * (see [PageWatcher]) and hides ads with what [PageHelp] tells it; pages do not see either.
 * There is no file access, and camera, microphone and location are refused. Main thread
 * only, except where noted.
 */
class Browser(
    context: Context,
    val store: BrowserStore,
    private val settings: () -> AppSettings,
    private val say: (String) -> Unit,
    /** Says something and offers to do something about it. */
    private val offerTo: (text: String, action: String, then: () -> Unit) -> Unit
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val ids = AtomicLong(System.currentTimeMillis())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val inspections = Semaphore(4)

    val icons: IconStore get() = store.icons
    val pictures = PagePictures(app)

    /** Pages need an activity for menus and dialogs, but must outlive it. */
    private val holder = MutableContextWrapper(app)

    val tabs = mutableStateListOf<BrowserTab>()
    var currentIndex by mutableIntStateOf(0)
        private set
    val current: BrowserTab get() = tabs[currentIndex.coerceIn(0, tabs.lastIndex)]

    var prompt by mutableStateOf<BrowserPrompt?>(null)
    var fullScreen by mutableStateOf<FullScreenVideo?>(null)
        private set

    /** Set by the screen; opens links the app has its own way for, such as magnet links. */
    var openSite: ((String) -> Unit)? = null

    /** Set by the screen; opens the system's file picker for uploads. */
    var chooseFiles: ((WebChromeClient.FileChooserParams, ValueCallback<Array<Uri>>) -> Boolean)? = null

    /** Set by the screen; the page has no use for the movement of the finger that is on it. */
    var onFreeSwipe: (() -> Unit)? = null

    /** Something of the app is in front of the page. */
    var covered = false

    /** Knows the worst ad networks until the lists have been read. */
    @Volatile
    var filter: AdFilter = AdFilter()
        private set
    private val listsRead = CountDownLatch(1)
    private val standIns = StandIns { name -> app.assets.open(name).bufferedReader().use { it.readText() } }

    /** Null when there are no lists yet. */
    fun useFilter(next: AdFilter?) {
        if (next != null) filter = next
        listsRead.countDown()
    }

    /** For other threads than the main one: a page that opens with the app waits a moment for the lists. */
    private fun readyFilter(): AdFilter {
        listsRead.await(LISTS_WAIT_MS, TimeUnit.MILLISECONDS)
        return filter
    }

    /** Private tabs need cookies of their own, which older versions of WebView do not offer. */
    val privateTabsAvailable: Boolean by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }

    private val phoneAgent: String by lazy {
        // A browser of its own, not a page inside some app: without this mark sites treat it as one.
        WebSettings.getDefaultUserAgent(app).replace("; wv)", ")").replace(Regex("""Version/\S+ """), "")
    }
    private val desktopAgent: String by lazy {
        val chrome = Regex("""Chrome/\S+""").find(phoneAgent)?.value ?: "Chrome/140.0.0.0"
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
    }

    /** What new versions of Chrome send next to the name of the browser. */
    private var phoneMetadata: UserAgentMetadata? = null

    private fun WebSettings.introduce(desktop: Boolean) {
        userAgentString = if (desktop) desktopAgent else phoneAgent
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        runCatching {
            val own = phoneMetadata ?: WebSettingsCompat.getUserAgentMetadata(this).also { phoneMetadata = it }
            val brands = own.brandVersionList.map { if (it.brand == "Android WebView") UserAgentMetadata.BrandVersion.Builder(it).setBrand("Google Chrome").build() else it }
            val next = UserAgentMetadata.Builder(own).setBrandVersionList(brands).setMobile(!desktop)
            if (desktop) next.setPlatform("Linux").setPlatformVersion("").setModel("").setArchitecture("x86")
            WebSettingsCompat.setUserAgentMetadata(this, next.build())
        }
    }

    init {
        val saved = store.data.value
        saved.tabs.forEach { tabs.add(BrowserTab(ids.incrementAndGet(), private = false, it.url, it.title)) }
        if (tabs.isEmpty()) tabs.add(BrowserTab(ids.incrementAndGet(), private = false))
        currentIndex = saved.currentTab.coerceIn(0, tabs.lastIndex)
        // Pages only tell their icons after this.
        @Suppress("DEPRECATION")
        runCatching { WebIconDatabase.getInstance().open(app.cacheDir.path) }
        watch(ServiceWorkerController.getInstance())
    }

    /** Sites also load things while no page of theirs is open. */
    private fun watch(workers: ServiceWorkerController) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { ServiceWorkerControllerCompat.getInstance().serviceWorkerWebSettings.requestedWithHeaderOriginAllowList = emptySet() }
        }
        workers.setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                val page = WebAddress.hostOf(request.requestHeaders["Referer"].orEmpty())
                return if (page.isEmpty() || !blocksOn(page)) null else insteadOfAd(request, page)
            }
        })
    }

    // ---------------------------------------------------------------- the screen comes and goes

    fun attach(activity: Activity) {
        holder.baseContext = activity
        current.web?.onResume()
    }

    fun detach() {
        leaveFullScreen()
        tabs.forEach { it.web?.onPause() }
        CookieManager.getInstance().flush()
        holder.baseContext = app
        chooseFiles = null
    }

    fun destroy() {
        scope.cancel()
        tabs.forEach(::dropPage)
        arriving.keys.forEach(::dropPage)
        forgetPrivateData()
    }

    /** The view of [tab], created when it is first needed. */
    fun pageOf(tab: BrowserTab): WebView = tab.web ?: createPage(tab).also { page ->
        tab.web = page
        val saved = tab.saved
        tab.saved = null
        if (!tab.isStart && (saved == null || page.restoreState(saved) == null)) page.loadUrl(tab.url)
    }

    /** Remembers how the page looks now, for the list of tabs. */
    fun takePicture() {
        val tab = current
        val page = tab.web ?: return
        val window = (holder.baseContext as? Activity)?.window ?: return
        if (tab.isStart || covered || fullScreen != null) return
        val address = tab.url
        pictures.ofPage(window, page) { if (tab.url == address) tab.preview = it }
    }

    // ---------------------------------------------------------------- tabs

    fun newTab(url: String = "", private: Boolean = false, show: Boolean = true): BrowserTab? {
        if (private && !privateTabsAvailable) {
            say("Private tabs need a newer Android System WebView. Update it in the Play Store.")
            return null
        }
        val tab = BrowserTab(ids.incrementAndGet(), private, url)
        tabs.add(currentIndex + 1, tab)
        if (show) select(currentIndex + 1) else pageOf(tab)
        saveTabs()
        return tab
    }

    fun select(index: Int) {
        if (index !in tabs.indices) return
        if (index != currentIndex) current.web?.onPause()
        currentIndex = index
        current.web?.onResume()
        saveTabs()
    }

    fun close(tab: BrowserTab) {
        if (arriving.remove(tab) != null) return dropPage(tab)
        val index = tabs.indexOf(tab)
        if (index < 0) return
        dropPage(tab)
        tabs.removeAt(index)
        if (tabs.isEmpty()) tabs.add(BrowserTab(ids.incrementAndGet(), private = false))
        currentIndex = (if (index <= currentIndex) currentIndex - 1 else currentIndex).coerceIn(0, tabs.lastIndex)
        if (tab.private && tabs.none { it.private }) forgetPrivateData()
        current.web?.onResume()
        saveTabs()
    }

    /** Closes [which] and offers to bring them back, except private ones. */
    fun dismiss(which: List<BrowserTab>) {
        val back = which.filterNot { it.private || it.isStart }.map { tab ->
            val at = tabs.indexOf(tab)
            val state = tab.web?.let { page -> Bundle().also { page.saveState(it) } } ?: tab.saved
            at to BrowserTab(ids.incrementAndGet(), private = false, tab.url, tab.title).apply {
                saved = state
                icon = tab.icon
                preview = tab.preview
                desktop = tab.desktop
            }
        }.sortedBy { it.first }
        if (which.size == tabs.size) closeAll() else which.forEach(::close)
        if (back.isEmpty()) return
        offerTo(if (back.size == 1) "Closed: ${back.first().second.name}" else "Closed ${back.size} tabs", "Undo") {
            // The empty tab that took the place of the last one is not needed any more.
            val filler = tabs.singleOrNull()?.takeIf { it.isStart && !it.private }
            current.web?.onPause()
            back.forEach { (at, tab) -> tabs.add(at.coerceIn(0, tabs.size), tab) }
            filler?.let(tabs::remove)
            select(tabs.indexOf(back.last().second))
        }
    }

    private fun closeAll() {
        tabs.toList().forEach(::dropPage)
        tabs.clear()
        tabs.add(BrowserTab(ids.incrementAndGet(), private = false))
        currentIndex = 0
        forgetPrivateData()
        saveTabs()
    }

    private fun dropPage(tab: BrowserTab) {
        val page = tab.web ?: return
        tab.web = null
        tab.frames.clear()
        tab.picked = null
        (page.parent as? android.view.ViewGroup)?.removeView(page)
        page.stopLoading()
        page.destroy()
    }

    private fun forgetPrivateData() {
        if (!privateTabsAvailable) return
        // Fails while a page still uses it; it is then deleted the next time.
        runCatching { ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE) }
    }

    private fun saveTabs() {
        val open = tabs.filterNot { it.private }
        val shown = open.indexOf(current).coerceAtLeast(0)
        store.change { data -> data.copy(tabs = open.map { SavedPage(it.url, it.title) }, currentTab = shown) }
    }

    // ---------------------------------------------------------------- moving around

    fun open(input: String) {
        val url = WebAddress.from(input, SearchEngine.of(settings().searchEngine)) ?: return
        val tab = current
        val fresh = tab.web == null
        stopPicking()
        tab.wanted = true
        tab.url = url
        tab.host = WebAddress.hostOf(url)
        val page = pageOf(tab)
        if (!fresh) page.loadUrl(url)
        // The page takes over from the address field, which otherwise keeps the keyboard open.
        main.postDelayed({
            if (tab.web === page && page.isAttachedToWindow) {
                page.requestFocus()
                app.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(page.windowToken, 0)
            }
        }, 300)
    }

    /** True when there was somewhere to go back to. */
    fun back(): Boolean {
        val tab = current
        val page = tab.web
        return when {
            fullScreen != null -> true.also { leaveFullScreen() }
            picking -> true.also { stopPicking() }
            tab.isStart -> false
            page != null && page.canGoBack() -> true.also { page.goBack() }
            tab.popup && tabs.size > 1 -> true.also { close(tab) }
            else -> true.also { goToStart() }
        }
    }

    fun forward() = current.web?.goForward()

    fun reload() {
        val tab = current
        if (tab.progress < 1f) tab.web?.stopLoading() else tab.web?.reload()
    }

    fun goToStart() {
        val tab = current
        dropPage(tab)
        tab.url = ""
        tab.title = ""
        tab.host = ""
        tab.icon = null
        tab.preview = null
        tab.saved = null
        tab.progress = 1f
        tab.forgetMedia()
        saveTabs()
    }

    fun toggleDesktop() {
        val tab = current
        tab.desktop = !tab.desktop
        val page = tab.web ?: return
        page.settings.introduce(tab.desktop)
        page.reload()
    }

    fun find(text: String) {
        val page = current.web ?: return
        if (text.isEmpty()) page.clearMatches() else page.findAllAsync(text)
        if (text.isEmpty()) current.found = 0 to 0
    }

    fun findNext(forward: Boolean) = current.web?.findNext(forward)

    /** Android's print dialog, which can also save the page as a PDF. */
    fun print() {
        val page = current.web ?: return
        val activity = holder.baseContext as? Activity ?: return
        val name = current.name
        activity.getSystemService(PrintManager::class.java)
            .print(name, page.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
    }

    fun toggleAdsForSite() {
        val host = current.host.removePrefix("www.")
        if (host.isEmpty()) return
        store.change { data ->
            data.copy(adsAllowed = if (host in data.adsAllowed) data.adsAllowed - host else data.adsAllowed + host)
        }
        current.web?.reload()
    }

    fun adsAllowedHere(): Boolean = adsAllowed(current.host)

    private fun adsAllowed(host: String) = host.removePrefix("www.") in store.data.value.adsAllowed

    /** Any thread. */
    private fun blocksOn(host: String) = settings().blockAds && !adsAllowed(host)

    // ---------------------------------------------------------------- hiding something by hand

    /** The user is choosing something on the page. */
    var picking by mutableStateOf(false)
        private set
    val canPick: Boolean get() = current.frames.isNotEmpty() && blocksOn(current.host)

    fun startPicking() {
        val page = current.frames.firstOrNull() ?: return
        current.picked = null
        picking = true
        page.postMessage(PICK_START)
    }

    /** Takes what is around the chosen part as well. */
    fun growPicked() {
        current.frames.firstOrNull()?.postMessage(PICK_MORE)
    }

    fun stopPicking() {
        if (!picking) return
        picking = false
        current.picked = null
        current.frames.firstOrNull()?.postMessage(PICK_END)
    }

    fun hidePicked() {
        val tab = current
        val selector = tab.picked?.selector ?: return
        val site = tab.host.removePrefix("www.")
        tab.frames.firstOrNull()?.postMessage(JSONObject().put("pick", "hide").put("selector", selector).toString())
        picking = false
        tab.picked = null
        store.change { it.copy(hidden = it.hidden + (site to (it.hidden[site].orEmpty() + selector).distinct().takeLast(200))) }
        offerTo("Hidden, also next time", "Undo") {
            store.change { data -> data.copy(hidden = data.hidden.with(site, data.hidden[site].orEmpty() - selector)) }
            tab.web?.reload()
        }
    }

    fun hiddenHere(): Int = store.data.value.hidden[current.host.removePrefix("www.")]?.size ?: 0

    fun showHidden() {
        val site = current.host.removePrefix("www.")
        store.change { it.copy(hidden = it.hidden - site) }
        current.web?.reload()
    }

    private fun Map<String, List<String>>.with(site: String, rules: List<String>) = if (rules.isEmpty()) this - site else this + (site to rules)

    /** Answers the script in the pages. Called on a thread of the page, never with anything a page can choose freely. */
    private val help = PageHelp(
        filter = ::readyFilter,
        blocksOn = ::blocksOn,
        hidden = { host -> store.data.value.hidden[host.removePrefix("www.")].orEmpty() }
    )
    private val channel = PageHelp.randomName()
    private val bridge = PageHelp.randomName()
    private val pageScript: String by lazy {
        fun read(name: String) = app.assets.open("browser/$name").bufferedReader().use { it.readText() }
        read("page.js").replace("/*PROGRAMS*/", read("programs.js")).replace("%CHANNEL%", channel).replace("%BRIDGE%", bridge)
    }

    /** Something harmless for a request that is an ad, or null when it is none. Any thread. */
    private fun insteadOfAd(request: WebResourceRequest, page: String): WebResourceResponse? {
        val url = request.url.toString()
        val headers = request.requestHeaders.orEmpty()
        val loads = Loads.of(url, request.method, headers)
        val hit = readyFilter().check(url, loads, page, request.method) ?: return null
        val reply = standIns.reply(url, loads, hit.standIn)
        val referer = headers["Referer"].orEmpty()
        val origin = headers["Origin"] ?: if (referer.contains("://")) referer.substringBefore("://") + "://" + referer.substringAfter("://").substringBefore('/') else "*"
        val answer = LinkedHashMap<String, String>()
        // Without these a page of another site gets an error instead of the answer.
        answer["Access-Control-Allow-Origin"] = origin
        if (origin != "*") answer["Access-Control-Allow-Credentials"] = "true"
        headers["Access-Control-Request-Headers"]?.let { answer["Access-Control-Allow-Headers"] = it }
        answer["Access-Control-Allow-Methods"] = "GET, POST, PUT, OPTIONS"
        answer["Cross-Origin-Resource-Policy"] = "cross-origin"
        answer["Timing-Allow-Origin"] = "*"
        answer["Cache-Control"] = "private, max-age=600"
        val text = reply.mime.startsWith("text/") || reply.mime.startsWith("application/")
        return WebResourceResponse(reply.mime, if (text) "utf-8" else null, 200, "OK", answer, ByteArrayInputStream(reply.data))
    }

    fun clearData(history: Boolean, siteData: Boolean) {
        if (history) {
            store.change { it.copy(history = emptyList()) }
            icons.keepOnly(store.data.value.bookmarks.map { it.url } + tabs.filterNot { it.private }.map { it.url })
        }
        if (siteData) {
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
            WebView(app).apply { clearCache(true) }.destroy()
        }
        say("Browser data cleared")
    }

    // ---------------------------------------------------------------- downloads

    /** What the site has to see to hand out the file: the same browser, page and login. */
    fun request(tab: BrowserTab, url: String, name: String? = null, bytes: Long = -1L, player: String? = null): DownloadRequest {
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = if (tab.desktop) desktopAgent else phoneAgent
        if (player != null) {
            // An embedded player loads its video as the page it is, not as the page around it.
            headers["Referer"] = player
            if (WebAddress.hostOf(player) != WebAddress.hostOf(url)) headers["Origin"] = player.substringBefore("://") + "://" + player.substringAfter("://").substringBefore('/')
        } else
        // As browsers do it: the full address only to the same site, otherwise just the site.
        if (tab.url.startsWith("http") && !(tab.url.startsWith("https://") && url.startsWith("http://"))) {
            val sameSite = WebAddress.hostOf(tab.url) == WebAddress.hostOf(url)
            headers["Referer"] = if (sameSite) tab.url.substringBefore('#') else tab.url.substringBefore("://") + "://" + WebAddress.hostOf(tab.url) + "/"
        }
        cookies(tab)?.getCookie(url)?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
        return DownloadRequest(url, headers, name, bytes)
    }

    private fun cookies(tab: BrowserTab): CookieManager? = runCatching {
        if (tab.private) ProfileStore.getInstance().getProfile(PRIVATE_PROFILE)?.cookieManager else CookieManager.getInstance()
    }.getOrNull()

    fun offer(tab: BrowserTab, link: MediaLink) {
        val detail = tab.details[link.url]
        prompt = BrowserPrompt.Download(
            request(tab, link.url, link.name, detail?.bytes ?: -1L, link.referer).copy(stream = link.kind == MediaKind.STREAM), link.name
        )
    }

    fun offer(tab: BrowserTab, url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            say("This kind of link cannot be downloaded")
            return
        }
        val name = Format.sanitizeFileName(url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
        prompt = BrowserPrompt.Download(request(tab, url), name)
    }

    /** Looks for players on the page, in addition to what was seen on the network. */
    fun scanForMedia(tab: BrowserTab = current) {
        tab.web?.evaluateJavascript(FIND_PLAYERS) { result ->
            val list = runCatching { JSONArray(result) }.getOrNull() ?: return@evaluateJavascript
            for (i in 0 until list.length()) list.optString(i).takeIf { it.isNotBlank() }?.let { url -> MediaFinder.find(url, tab.title, "video/mp4")?.let { addMedia(tab, it) } }
        }
    }

    /** Files the page links to or shows, in the order of the page. */
    fun lookForFiles(tab: BrowserTab) {
        val page = tab.web ?: return
        page.evaluateJavascript(FIND_FILES) { result ->
            val list = runCatching { JSONArray(result) }.getOrNull() ?: JSONArray()
            val files = (0 until list.length()).mapNotNull { index ->
                val entry = list.optJSONArray(index) ?: return@mapNotNull null
                val url = entry.optString(0)
                val isPicture = entry.optInt(1) == 1
                if (!url.startsWith("http") || (!isPicture && !Format.looksLikeFile(url))) return@mapNotNull null
                val name = Format.sanitizeFileName(url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
                MediaLink(url, MediaKind.FILE, if (isPicture && Format.fileKind(name) == FileKind.OTHER) "$name.jpg" else name)
            }
            tab.files = files.distinctBy { it.url }
        }
    }

    private fun addMedia(tab: BrowserTab, link: MediaLink) {
        val index = tab.media.indexOfFirst { MediaFinder.same(it.url, link.url) }
        if (index >= 0) {
            // The player knows more than the first request did.
            val old = tab.media[index]
            if (old.seconds == 0.0 && link.seconds > 0.0) tab.media[index] = old.copy(seconds = link.seconds, height = link.height)
            return
        }
        if (tab.media.size >= MAX_MEDIA) return
        tab.media.add(link)
        // A stream is asked at once, because it tells which other finds are only its qualities.
        if (link.kind == MediaKind.STREAM) inspect(tab, link)
    }

    /** Asks the servers about size, qualities and length of what was found. */
    fun inspectMedia(tab: BrowserTab) = tab.media.toList().forEach { inspect(tab, it) }

    private fun inspect(tab: BrowserTab, link: MediaLink) {
        if (link.url in tab.details || !tab.asked.add(link.url)) return
        val request = request(tab, link.url, player = link.referer)
        scope.launch {
            var parts = emptyList<String>()
            val detail = inspections.withPermit {
                withContext(Dispatchers.IO) {
                    runCatching {
                        if (link.kind != MediaKind.STREAM) return@runCatching MediaDetail(bytes = DirectProbe.probe(link.url, request.headers).totalBytes)
                        val fetcher = StreamFetcher(request.headers, NeverStop)
                        val qualities = fetcher.qualities(link.url)
                        parts = qualities.flatMap { it.tracks }.filterIsInstance<TrackSource.Playlist>().map { it.url }
                        val best = qualities.first()
                        // Reading one quality shows whether it is live or protected, and how long it is.
                        val seconds = best.seconds.takeIf { it > 0 } ?: fetcher.open(best.tracks.first()).seconds
                        MediaDetail(heights = qualities.map { it.height }.filter { it > 0 }.distinct(), seconds = seconds)
                    }.getOrElse { MediaDetail(problem = (it as? StreamRefused)?.message) }
                }
            }
            tab.details[link.url] = detail
            tab.partsOfStreams.addAll(parts)
        }
    }

    private object NeverStop : TransferGuard {
        override val shouldStop = false
        override fun attach(stop: () -> Unit) = Unit
        override fun detach(stop: () -> Unit) = Unit
    }

    // ---------------------------------------------------------------- one page

    @SuppressLint("SetJavaScriptEnabled")
    private fun createPage(tab: BrowserTab): WebView = WebView(holder).apply {
        // Before anything else: it decides where cookies and storage of this page go.
        if (tab.private) {
            val profile = ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE)
            WebViewCompat.setProfile(this, profile.name)
            runCatching { watch(profile.serviceWorkerController) }
        }
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            introduce(tab.desktop)
            // Otherwise every site is told the name of this app.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addWebMessageListener(this, channel, setOf("*")) { _, message, origin, isMainFrame, frame ->
                val text = message.data.orEmpty()
                val piece = PageWatcher.readPiece(text)
                val picked = if (isMainFrame) PageWatcher.readPicked(text) else null
                when {
                    text == "swipe" -> if (isMainFrame && tab === current && !picking) onFreeSwipe?.invoke()
                    text == "hello" -> {
                        if (isMainFrame) tab.frames.clear()
                        if (tab.frames.size < MAX_FRAMES) tab.frames.add(frame)
                    }
                    piece != null -> onPiece(piece, frame)
                    picked != null -> if (picking && tab === current) tab.picked = picked
                    else -> PageWatcher.read(text)?.let { onReport(tab, it, origin, isMainFrame) }
                }
            }
            addJavascriptInterface(help, bridge)
            WebViewCompat.addDocumentStartJavaScript(this, pageScript, setOf("*"))
        }
        webViewClient = PageEvents(tab)
        webChromeClient = WindowEvents(tab)
        setFindListener { index, total, _ -> tab.found = (if (total == 0) 0 else index + 1) to total }
        setDownloadListener { url, _, disposition, mime, length ->
            tab.nextHost = ""
            when {
                url.startsWith("blob:") || url.startsWith("data:") -> {
                    val ticket = UUID.randomUUID().toString()
                    tickets[ticket] = null
                    val question = JSONObject().put("save", url).put("ticket", ticket).toString()
                    tab.frames.forEach { it.postMessage(question) }
                    say(if (tab.frames.isEmpty()) "The page did not hand out this file" else "Saving the file…")
                }
                mime == "application/x-bittorrent" || Format.parseContentDisposition(disposition)?.endsWith(".torrent", ignoreCase = true) == true ||
                    url.substringBefore('?').endsWith(".torrent", ignoreCase = true) -> loadTorrent(tab, url)
                else -> {
                    val name = Format.parseContentDisposition(disposition)?.let(Format::sanitizeFileName)
                        ?: Format.ensureExtension(
                            Format.sanitizeFileName(url.substringBefore('?').substringBefore('#').substringAfterLast('/')),
                            Format.cleanMimeType(mime) ?: "application/octet-stream"
                        )
                    prompt = BrowserPrompt.Download(request(tab, url, bytes = length), name)
                }
            }
            // A tab that was opened only for this download has nothing to show.
            if (tab.popup && copyBackForwardList().size == 0) main.post { close(tab) }
        }
        setOnLongClickListener { onLongPress(this) }
    }

    /** Files that pages were asked for, and which frame hands them out. Everything else a page sends is ignored. */
    private val tickets = HashMap<String, JavaScriptReplyProxy?>()

    /** Set by the screen; stores a file that a page has made itself. */
    var savePiece: ((PageWatcher.Piece) -> Unit)? = null

    private fun onPiece(piece: PageWatcher.Piece, frame: JavaScriptReplyProxy) {
        if (piece.ticket !in tickets) return
        val owner = tickets[piece.ticket]
        if (piece.failed) {
            // Every frame was asked, so another one may still have it.
            if (owner == null || owner === frame) main.postDelayed({
                if (piece.ticket in tickets && tickets[piece.ticket] === owner) {
                    tickets.remove(piece.ticket)
                    say("The page did not hand out this file")
                }
            }, if (owner == null) 2_000L else 0L)
            return
        }
        if (owner == null && piece.offset == 0L) tickets[piece.ticket] = frame else if (owner !== frame) return
        if (piece.offset + piece.data.size >= piece.size) tickets.remove(piece.ticket)
        savePiece?.invoke(piece)
    }

    /** A .torrent file only describes what to download, so it is opened instead of saved. */
    private fun loadTorrent(tab: BrowserTab, url: String) {
        val request = request(tab, url)
        scope.launch {
            val link = withContext(Dispatchers.IO) { runCatching { Torrents.import(SiteWeb.bytes(url, headers = request.headers)) } }
            link.onSuccess { openSite?.invoke(it) }.onFailure { say((it as? StreamRefused)?.message ?: "The torrent could not be loaded") }
        }
    }

    private fun onReport(tab: BrowserTab, report: PageWatcher.Report, origin: Uri, isMainFrame: Boolean) {
        val player = if (isMainFrame) null else tab.referers[report.url] ?: origin.takeIf { it.scheme == "https" || it.scheme == "http" }?.let { "$it/" }
        val link = if (report.mime == "x-file") {
            MediaLink(report.url, MediaKind.FILE, Format.sanitizeFileName(report.name ?: tab.title.ifBlank { "file" }), player)
        } else {
            MediaFinder.find(report.url, tab.title, report.mime, player, report.seconds, report.height)
        }
        link?.let { addMedia(tab, it) }
    }

    private fun onLongPress(page: WebView): Boolean {
        val hit = page.hitTestResult
        val extra = hit.extra
        when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> prompt = BrowserPrompt.Link(extra, null)
            WebView.HitTestResult.IMAGE_TYPE -> prompt = BrowserPrompt.Link(null, extra)
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                // The image is known; the link around it has to be asked for.
                val answer = Handler(Looper.getMainLooper()) { message ->
                    prompt = BrowserPrompt.Link(message.data.getString("url"), extra)
                    true
                }.obtainMessage()
                page.requestFocusNodeHref(answer)
            }
            else -> return false
        }
        return true
    }

    private inner class PageEvents(private val tab: BrowserTab) : WebViewClient() {
        /** Runs on a network thread. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame) {
                tab.nextHost = request.url.host.orEmpty()
                return null
            }
            val top = tab.nextHost.ifEmpty { tab.host }
            if (blocksOn(top)) insteadOfAd(request, WebAddress.hostOf(request.requestHeaders["Referer"].orEmpty()).ifEmpty { top })?.let {
                main.post { tab.blocked++ }
                return it
            }
            if (request.method == "GET" && MediaFinder.kindOf(url) != null) {
                val referer = request.requestHeaders["Referer"]
                if (referer != null && tab.referers.size < 500) tab.referers[url] = referer
                main.post {
                    val embedded = referer?.takeIf { WebAddress.hostOf(it) != tab.host }
                    MediaFinder.find(url, tab.title, referer = embedded)?.let { addMedia(tab, it) }
                }
            }
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val address = request.url
            if (address.scheme == "http" || address.scheme == "https") {
                if (!request.isForMainFrame) return false
                val empty = tab.popup && view.copyBackForwardList().size == 0
                val from = if (empty) tab.opener else tab.host
                if (tab.wanted || !blocksOn(from) || !filter.isAdPage(address.toString(), from)) {
                    if (tab in arriving) main.post { arrive(tab) }
                    return false
                }
                if (tab.popup && (empty || tab in arriving)) {
                    main.post {
                        (arriving[tab] ?: tabs.firstOrNull { it.host == from })?.let { it.blocked++ }
                        close(tab)
                    }
                } else {
                    tab.blocked++
                    offerTo("Stopped this page from opening an ad", "Open anyway") {
                        tab.wanted = true
                        tab.web?.loadUrl(address.toString())
                    }
                }
                return true
            }
            if (address.scheme == "magnet") {
                // Often opened by a script or in a window of its own, so a tap is not required.
                main.post {
                    openSite?.invoke(address.toString())
                    if (tab.popup && view.copyBackForwardList().size == 0) close(tab)
                }
            } else if (request.isForMainFrame && request.hasGesture()) {
                offerApp(address.toString())
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (picking && tab === current) stopPicking()
            if (url != "about:blank") main.post { arrive(tab) }
            tab.url = url
            tab.host = WebAddress.hostOf(url)
            tab.nextHost = ""
            tab.blocked = 0
            tab.icon = favicon
            tab.forgetMedia()
            tab.progress = 0.05f
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (url == "about:blank") return
            tab.url = url
            tab.host = WebAddress.hostOf(url)
            tab.canGoForward = view.canGoForward()
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.progress = 1f
            tab.wanted = false
            tab.canGoForward = view.canGoForward()
            if (url == "about:blank") return
            tab.title = view.title.orEmpty()
            if (!tab.private && url.startsWith("http")) store.visited(url, tab.title)
            saveTabs()
            scanForMedia(tab)
            // Pictures and fonts often come a little later.
            main.postDelayed({ if (tab === current && tab.web === view) takePicture() }, 900L)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            if (error.url == view.url || error.url == tab.url) say("The certificate of ${WebAddress.hostOf(error.url)} is not valid, so the page was not opened")
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            prompt = BrowserPrompt.Login(host, answer = handler::proceed, cancel = handler::cancel)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // The page crashed or Android needed the memory: load it again when it is shown.
            arriving.keys.filter { it.web === view }.forEach { arriving.remove(it) }
            tabs.filter { it.web === view }.forEach {
                it.web = null
                it.frames.clear()
            }
            picking = false
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
            crashes++
            return true
        }
    }

    /** Changes when a page went away, so that the screen asks for a new one. */
    var crashes by mutableIntStateOf(0)
        private set

    private fun offerApp(address: String) {
        val intent = runCatching {
            if (address.startsWith("intent:")) Intent.parseUri(address, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(address))
        }.getOrNull() ?: return
        // A page may only start what any app offers to browsers, never a certain part of an app.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        prompt = BrowserPrompt.OpenApp(intent, address.substringBefore(':'))
    }

    private inner class WindowEvents(private val tab: BrowserTab) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.progress = newProgress / 100f
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            tab.title = title.orEmpty()
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            tab.icon = icon
            if (icon != null && !tab.private) view.url?.let { icons.put(it, icon) }
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture && this@Browser.settings().blockPopups) {
                say("Pop-up blocked")
                return false
            }
            val opened = BrowserTab(ids.incrementAndGet(), tab.private).apply {
                popup = true
                wanted = false
                url = "about:blank"
                opener = tab.host
            }
            val page = createPage(opened)
            opened.web = page
            arriving[opened] = tab
            (resultMsg.obj as WebView.WebViewTransport).webView = page
            resultMsg.sendToTarget()
            // Where it leads is known in a moment, and then an ad is closed without being seen.
            if (blocksOn(tab.host)) main.postDelayed({ arrive(opened) }, 1_000L) else arrive(opened)
            return true
        }

        override fun onCloseWindow(window: WebView) {
            tabs.firstOrNull { it.web === window && it.popup }?.let(::close)
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
            chooseFiles?.invoke(params, callback) ?: false

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            leaveFullScreen()
            fullScreen = FullScreenVideo(view) { callback.onCustomViewHidden() }
        }

        override fun onHideCustomView() {
            fullScreen = null
        }

        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            callback.invoke(origin, false, false)
    }

    /** Windows that pages have opened and that are not shown yet, with the tab they come from. */
    private val arriving = LinkedHashMap<BrowserTab, BrowserTab>()

    private fun arrive(opened: BrowserTab) {
        val from = arriving.remove(opened) ?: return
        tabs.add(tabs.indexOf(from) + 1, opened)
        select(tabs.indexOf(opened))
    }

    fun leaveFullScreen() {
        val video = fullScreen ?: return
        fullScreen = null
        video.close()
    }

    private companion object {
        const val PRIVATE_PROFILE = "amaze-private"
        const val MAX_MEDIA = 60
        const val MAX_FRAMES = 60

        /** Reading the lists takes about this long on a slow phone. */
        const val LISTS_WAIT_MS = 2_500L
        const val PICK_START = "{\"pick\":\"start\"}"
        const val PICK_MORE = "{\"pick\":\"more\"}"
        const val PICK_END = "{\"pick\":\"end\"}"

        /** Links, and pictures that are more than an icon. */
        const val FIND_FILES = "(function(){var r=[];document.querySelectorAll('a[href]').forEach(function(a){r.push([a.href,0])});" +
            "document.querySelectorAll('img').forEach(function(i){if(i.naturalWidth>=200&&i.naturalHeight>=200)r.push([i.currentSrc||i.src,1])});" +
            "document.querySelectorAll('video,audio,source').forEach(function(v){if(v.src)r.push([v.src,0])});return r.slice(0,3000)})()"
        const val FIND_PLAYERS = "(function(){var r=[];document.querySelectorAll('video,audio').forEach(function(v){" +
            "[v.currentSrc,v.src].concat([].map.call(v.querySelectorAll('source'),function(s){return s.src}))" +
            ".forEach(function(u){if(u&&u.indexOf('http')===0&&r.indexOf(u)<0)r.push(u)})});return r})()"
    }
}
