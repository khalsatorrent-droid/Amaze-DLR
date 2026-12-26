package com.khalsatorrent.amazedlr.ui.browser

import android.app.Activity
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.browser.Browser
import com.khalsatorrent.amazedlr.browser.BrowserTab
import com.khalsatorrent.amazedlr.browser.SavedPage
import com.khalsatorrent.amazedlr.browser.WebAddress
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.sites.Sites
import com.khalsatorrent.amazedlr.ui.components.GradientButton
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle

internal enum class BrowserPanel { TABS, MENU, BOOKMARKS, HISTORY, MEDIA, FILES, SETTINGS }

@Composable
fun BrowserScreen(
    browser: Browser,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onDownload: (DownloadRequest) -> Unit,
    onSite: (String) -> Unit,
    onFiles: (List<DownloadRequest>) -> Unit
) {
    val activity = LocalActivity.current
    val tab = browser.current
    var panel by remember { mutableStateOf<BrowserPanel?>(null) }
    var finding by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        waiting?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        waiting = null
    }

    DisposableEffect(activity) {
        if (activity != null) browser.attach(activity)
        browser.openSite = onSite
        browser.chooseFiles = { params, callback ->
            waiting?.onReceiveValue(null)
            waiting = callback
            runCatching { picker.launch(params.createIntent()) }.onFailure {
                waiting = null
                callback.onReceiveValue(null)
            }
            true
        }
        onDispose { browser.detach() }
    }

    BackHandler(enabled = !tab.isStart || browser.fullScreen != null || finding) {
        if (finding) {
            browser.find("")
            finding = false
        } else {
            browser.back()
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (finding) {
            FindBar(tab, onFind = browser::find, onNext = browser::findNext, onClose = {
                browser.find("")
                finding = false
            })
        } else {
            AddressBar(
                tab = tab,
                tabCount = browser.tabs.size,
                onOpen = browser::open,
                onTabs = { panel = BrowserPanel.TABS },
                onMenu = { panel = BrowserPanel.MENU }
            )
        }
        LoadingLine(tab)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab.isStart) StartPage(browser, onOpen = browser::open) else PageView(browser, tab)
            val found = tab.offers.size
            Column(
                modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Sites.of(tab.url)?.let { site ->
                    GradientButton("Download from ${site.label}", { onSite(tab.url) }, icon = Icons.Rounded.Download, height = 46.dp)
                }
                if (found > 0) {
                    GradientButton(
                        text = if (found == 1) "1 file found" else "$found files found",
                        icon = Icons.Rounded.Download,
                        onClick = {
                            browser.scanForMedia()
                            panel = BrowserPanel.MEDIA
                        },
                        height = 46.dp
                    )
                }
            }
        }
    }

    BrowserPanels(browser, tab, settings, onSettingsChange, panel, show = { panel = it }, onFiles = onFiles, onSite = onSite, onFind = { finding = true })
    BrowserPrompts(browser, onDownload)
    browser.fullScreen?.let { FullScreen(it, activity) }
}

@Composable
private fun PageView(browser: Browser, tab: BrowserTab) {
    // The key also changes when a page crashed and has to be made again.
    val key = tab.id to browser.crashes
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { FrameLayout(it) },
        update = { frame ->
            if (frame.tag != key || frame.getChildAt(0) !== tab.webOrNull()) {
                val page = browser.pageOf(tab)
                (page.parent as? ViewGroup)?.removeView(page)
                frame.removeAllViews()
                frame.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                frame.tag = key
            }
        },
        onRelease = { it.removeAllViews() }
    )
}

private fun BrowserTab.webOrNull() = web

@Composable
private fun AddressBar(tab: BrowserTab, tabCount: Int, onOpen: (String) -> Unit, onTabs: () -> Unit, onMenu: () -> Unit) {
    val palette = LocalAmazePalette.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember(tab.id) { mutableStateOf(false) }
    var text by remember(tab.id) { mutableStateOf(TextFieldValue("")) }
    var focusedAt by remember { mutableLongStateOf(0L) }
    val shown = if (editing) text else TextFieldValue(if (tab.isStart) "" else WebAddress.pretty(tab.url))

    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.inputBackground)
                .border(1.dp, if (editing) palette.accentMint else palette.cardBorderTop, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val secure = tab.url.startsWith("https://")
            Icon(
                imageVector = when {
                    tab.private -> Icons.Rounded.VisibilityOff
                    tab.isStart || editing -> Icons.Rounded.Search
                    secure -> Icons.Rounded.Lock
                    else -> Icons.Rounded.LockOpen
                },
                contentDescription = when {
                    tab.private -> "Private tab"
                    tab.isStart || editing -> null
                    secure -> "Encrypted connection"
                    else -> "Not encrypted"
                },
                tint = if (tab.private) palette.accentViolet else if (secure || tab.isStart || editing) palette.textSecondary else palette.accentAmber,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(9.dp))
            Box(Modifier.weight(1f)) {
                if (shown.text.isEmpty()) {
                    Text("Search or type a web address", style = MaterialTheme.typography.bodyMedium, color = palette.textTertiary, maxLines = 1)
                }
                BasicTextField(
                    value = shown,
                    onValueChange = { value ->
                        // The tap that opens the field also places the cursor. The address stays selected
                        // instead, so that typing replaces it.
                        val onlyCursor = value.text == text.text || value.text == WebAddress.pretty(tab.url)
                        if (!(onlyCursor && SystemClock.uptimeMillis() - focusedAt < 400)) text = value
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                    cursorBrush = SolidColor(palette.accentMint),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = {
                        val typed = text.text
                        focus.clearFocus()
                        keyboard?.hide()
                        editing = false
                        onOpen(typed)
                    }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Web address" }.onFocusChanged { state ->
                        if (state.isFocused && !editing) {
                            text = TextFieldValue(tab.url, TextRange(0, tab.url.length))
                            focusedAt = SystemClock.uptimeMillis()
                        }
                        editing = state.isFocused
                    }
                )
            }
            if (editing && text.text.isNotEmpty()) {
                Icon(
                    Icons.Rounded.Close, "Clear", tint = palette.textSecondary,
                    modifier = Modifier.clip(CircleShape).clickable { text = TextFieldValue("") }.padding(4.dp).size(18.dp)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.7.dp, if (tab.private) palette.accentViolet else palette.textSecondary, RoundedCornerShape(10.dp))
                .clickable(onClickLabel = "Show tabs", onClick = onTabs),
            contentAlignment = Alignment.Center
        ) {
            Text(tabCount.coerceAtMost(99).toString(), style = MaterialTheme.typography.labelMedium.merge(TnumStyle), color = palette.textPrimary)
        }
        IconButton(onClick = onMenu) { Icon(Icons.Rounded.MoreVert, "Browser menu", tint = palette.textSecondary) }
    }
}

@Composable
private fun FindBar(tab: BrowserTab, onFind: (String) -> Unit, onNext: (Boolean) -> Unit, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    var words by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).height(46.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) {
            if (words.isEmpty()) Text("Find in page", style = MaterialTheme.typography.bodyMedium, color = palette.textTertiary)
            BasicTextField(
                value = words,
                onValueChange = {
                    words = it
                    onFind(it)
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                cursorBrush = SolidColor(palette.accentMint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext(true) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        }
        if (words.isNotEmpty()) {
            Text("${tab.found.first}/${tab.found.second}", style = MaterialTheme.typography.labelMedium.merge(TnumStyle), color = palette.textSecondary)
        }
        IconButton(onClick = { onNext(false) }) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match", tint = palette.textSecondary) }
        IconButton(onClick = { onNext(true) }) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match", tint = palette.textSecondary) }
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close search", tint = palette.textSecondary) }
    }
}

@Composable
private fun LoadingLine(tab: BrowserTab) {
    val palette = LocalAmazePalette.current
    Box(Modifier.fillMaxWidth().height(2.dp)) {
        if (tab.progress < 1f && !tab.isStart) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(tab.progress.coerceIn(0.03f, 1f))
                    .background(Brush.horizontalGradient(palette.gradientPrimary))
            )
        }
    }
}

@Composable
private fun StartPage(browser: Browser, onOpen: (String) -> Unit) {
    val palette = LocalAmazePalette.current
    val data by browser.store.data.collectAsStateWithLifecycle()
    val private = browser.current.private
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (private) "Private tab" else "Browse and download",
                style = MaterialTheme.typography.headlineSmall,
                color = palette.textPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (private) {
                    "Pages you open here are not kept in the history, and cookies are deleted when you close the last private tab. Files you download stay."
                } else {
                    "Open a site and tap its download link. Videos and music on the page are found for you. Press and hold a link or picture for more."
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
            Spacer(Modifier.height(10.dp))
        }
        if (data.bookmarks.isNotEmpty()) {
            item { StartHeading("BOOKMARKS") }
            items(data.bookmarks.takeLast(12).reversed(), key = { "b" + it.url }) { PageRow(it, Icons.Rounded.Bookmark, onClick = { onOpen(it.url) }) }
        }
        if (!private && data.history.isNotEmpty()) {
            item { StartHeading("RECENT") }
            items(data.history.take(8), key = { "h" + it.url }) { PageRow(it, Icons.Rounded.History, onClick = { onOpen(it.url) }) }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun StartHeading(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = LocalAmazePalette.current.textTertiary,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
    )
}

@Composable
internal fun PageRow(
    page: SavedPage,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null
) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = palette.accentCyan, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                page.title.ifBlank { WebAddress.pretty(page.url) }, style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                WebAddress.pretty(page.url), style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove", tint = palette.textTertiary, modifier = Modifier.size(18.dp)) }
        }
    }
}
