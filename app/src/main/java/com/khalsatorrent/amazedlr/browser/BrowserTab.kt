package com.khalsatorrent.amazedlr.browser

import android.graphics.Bitmap
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One tab. An empty [url] is the start page. The page itself is only created when the tab is shown. */
class BrowserTab(val id: Long, val private: Boolean, url: String = "", title: String = "") {
    var url by mutableStateOf(url)
        internal set
    var title by mutableStateOf(title)
        internal set
    var icon by mutableStateOf<Bitmap?>(null)
        internal set

    /** 0..1 while loading, 1 when done. */
    var progress by mutableFloatStateOf(1f)
        internal set
    var canGoForward by mutableStateOf(false)
        internal set
    var desktop by mutableStateOf(false)
        internal set
    var blocked by mutableIntStateOf(0)
        internal set
    val media = mutableStateListOf<MediaLink>()

    /** Matches of "find in page": current (from 1) to total. */
    var found by mutableStateOf(0 to 0)
        internal set

    internal var web: WebView? = null

    /** Host of the page, readable from the network thread. */
    @Volatile
    internal var host: String = WebAddress.hostOf(url)

    /** Opened by a page rather than by the user. */
    internal var popup = false

    val isStart: Boolean get() = url.isEmpty()
    val name: String get() = title.ifBlank { if (isStart) "Start page" else WebAddress.pretty(url) }
}

/** Something the browser wants the screen to show or ask. */
sealed interface BrowserPrompt {
    data class Download(val request: com.khalsatorrent.amazedlr.core.DownloadRequest, val name: String) : BrowserPrompt
    data class Link(val link: String?, val image: String?) : BrowserPrompt
    data class OpenApp(val intent: android.content.Intent, val label: String) : BrowserPrompt
    class Login(val host: String, val answer: (user: String, password: String) -> Unit, val cancel: () -> Unit) : BrowserPrompt
}

class FullScreenVideo(val view: android.view.View, val close: () -> Unit)
