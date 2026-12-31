package com.khalsatorrent.amazedlr.browser

import android.graphics.Bitmap
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.JavaScriptReplyProxy
import java.util.concurrent.ConcurrentHashMap

/** One tab. An empty [url] is the start page. The page itself is only created when the tab is shown. */
class BrowserTab(val id: Long, val private: Boolean, url: String = "", title: String = "") {
    var url by mutableStateOf(url)
        internal set
    var title by mutableStateOf(title)
        internal set
    var icon by mutableStateOf<Bitmap?>(null)
        internal set

    /** How the page looked when it was last on the screen. */
    var preview by mutableStateOf<Bitmap?>(null)
        internal set

    /** Everywhere the tab has been, when it comes back after it was closed. */
    internal var saved: android.os.Bundle? = null

    /** 0..1 while loading, 1 when done. */
    var progress by mutableFloatStateOf(1f)
        internal set
    var canGoForward by mutableStateOf(false)
        internal set
    var desktop by mutableStateOf(false)
        internal set
    var blocked by mutableIntStateOf(0)
        internal set

    /** Everything found on the page. The screen shows [offers]. */
    internal val media = mutableStateListOf<MediaLink>()
    val details = mutableStateMapOf<String, MediaDetail>()

    /** Playlists that only are a quality or the sound of another stream in the list. */
    internal val partsOfStreams = mutableStateListOf<String>()
    internal val asked = HashSet<String>()

    /** Which page loaded a media file. Written on the network thread. */
    internal val referers = ConcurrentHashMap<String, String>()

    /** Streams first, then what is playing, then the rest. */
    val offers: List<MediaLink>
        get() = media.filter { it.url !in partsOfStreams }.sortedBy { if (it.kind == MediaKind.STREAM) 0 else if (it.seconds > 0) 1 else 2 }

    /** Files the page links to, null until somebody has looked. */
    var files by mutableStateOf<List<MediaLink>?>(null)
        internal set

    /** Addresses of the [files] that are ticked. */
    var chosen by mutableStateOf(emptySet<String>())

    internal fun forgetMedia() {
        files = null
        chosen = emptySet()
        media.clear()
        details.clear()
        partsOfStreams.clear()
        asked.clear()
        referers.clear()
    }

    /** Matches of "find in page": current (from 1) to total. */
    var found by mutableStateOf(0 to 0)
        internal set

    internal var web: WebView? = null

    /** Host of the page, readable from the network thread. */
    @Volatile
    internal var host: String = WebAddress.hostOf(url)

    /** Host of a page that is being opened: its parts are asked for before the app hears that it is there. */
    @Volatile
    internal var nextHost: String = ""

    /** Opened by a page rather than by the user. */
    internal var popup = false

    /** Host of the page that opened this one. */
    internal var opener = ""

    /** The user wants the page that is loading, whatever the lists say about it. */
    internal var wanted = true

    /** The frames of the page that can be asked for something. The page itself is the first. */
    internal val frames = ArrayList<JavaScriptReplyProxy>()

    /** What the user has tapped to hide, while choosing. */
    var picked by mutableStateOf<Picked?>(null)
        internal set

    val isStart: Boolean get() = url.isEmpty()
    val name: String get() = title.ifBlank { if (isStart) "Start page" else WebAddress.pretty(url) }
}

/** A part of a page, and whether there is something around it that could be chosen instead. */
class Picked(val selector: String, val canGrow: Boolean)

/** Something the browser wants the screen to show or ask. */
sealed interface BrowserPrompt {
    data class Download(val request: com.khalsatorrent.amazedlr.core.DownloadRequest, val name: String) : BrowserPrompt
    data class Link(val link: String?, val image: String?) : BrowserPrompt
    data class OpenApp(val intent: android.content.Intent, val label: String) : BrowserPrompt
    class Login(val host: String, val answer: (user: String, password: String) -> Unit, val cancel: () -> Unit) : BrowserPrompt
}

class FullScreenVideo(val view: android.view.View, val close: () -> Unit)
