package com.khalsatorrent.amazedlr.ui.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.browser.Browser
import com.khalsatorrent.amazedlr.browser.BrowserPrompt
import com.khalsatorrent.amazedlr.browser.BrowserTab
import com.khalsatorrent.amazedlr.browser.FullScreenVideo
import com.khalsatorrent.amazedlr.browser.MediaDetail
import com.khalsatorrent.amazedlr.browser.MediaFinder
import com.khalsatorrent.amazedlr.browser.MediaKind
import com.khalsatorrent.amazedlr.browser.MediaLink
import com.khalsatorrent.amazedlr.browser.SearchEngine
import com.khalsatorrent.amazedlr.browser.WebAddress
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.FileKind
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.download.DownloadControl
import com.khalsatorrent.amazedlr.network.DirectProbe
import com.khalsatorrent.amazedlr.stream.StreamFetcher
import com.khalsatorrent.amazedlr.stream.StreamQuality
import com.khalsatorrent.amazedlr.ui.components.AmazeDialog
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.SheetHandle
import com.khalsatorrent.amazedlr.ui.components.SheetShape
import com.khalsatorrent.amazedlr.ui.components.amazeSwitchColors
import com.khalsatorrent.amazedlr.ui.components.amazeTextFieldColors
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BrowserPanels(
    browser: Browser,
    tab: BrowserTab,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    panel: BrowserPanel?,
    show: (BrowserPanel?) -> Unit,
    onFiles: (List<DownloadRequest>) -> Unit,
    onSite: (String) -> Unit,
    onFind: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalAmazePalette.current
    val data by browser.store.data.collectAsStateWithLifecycle()
    val close = { show(null) }
    when (panel) {
        null -> Unit
        BrowserPanel.TABS -> Sheet("Tabs", close) {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                itemsIndexed(browser.tabs, key = { _, item -> item.id }) { index, item ->
                    TabRow(item, item === tab, onClick = { browser.select(index); close() }, onClose = { browser.close(item) })
                }
            }
            Spacer(Modifier.height(Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                PrimaryButton(
                    text = "New tab",
                    onClick = { browser.newTab(); close() },
                    icon = Icons.Rounded.Add,
                    modifier = Modifier.weight(1f),
                    height = 44.dp,
                    horizontalPadding = Spacing.sm
                )
                SecondaryButton(
                    text = "Private",
                    onClick = { if (browser.newTab(private = true) != null) close() },
                    icon = Icons.Rounded.VisibilityOff,
                    modifier = Modifier.weight(1f),
                    height = 44.dp,
                    horizontalPadding = Spacing.sm
                )
                TextButton(
                    onClick = { browser.closeAll(); close() },
                    modifier = Modifier.heightIn(min = 44.dp),
                    contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = 0.dp)
                ) {
                    Text(
                        text = "Close all",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        maxLines = 1
                    )
                }
            }
        }
        BrowserPanel.MENU -> Sheet(null, close) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!tab.isStart) {
                    val saved = data.bookmarks.any { it.url == tab.url }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        QuickAction(Icons.AutoMirrored.Rounded.ArrowForward, "Forward", tab.canGoForward) { browser.forward(); close() }
                        QuickAction(if (tab.progress < 1f) Icons.Rounded.Close else Icons.Rounded.Refresh, if (tab.progress < 1f) "Stop" else "Reload") { browser.reload(); close() }
                        QuickAction(if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, if (saved) "Saved" else "Save") { browser.store.toggleBookmark(tab.url, tab.name) }
                        QuickAction(Icons.Rounded.Share, "Share") { share(context, WebAddress.clean(tab.url)); close() }
                        QuickAction(Icons.Rounded.Home, "Start") { browser.goToStart(); close() }
                    }
                    Spacer(Modifier.height(Spacing.sm))
                }
                MenuRow(Icons.Rounded.Add, "New tab") { browser.newTab(); close() }
                MenuRow(Icons.Rounded.VisibilityOff, "New private tab") { if (browser.newTab(private = true) != null) close() }
                MenuRow(Icons.Rounded.Bookmark, "Bookmarks") { show(BrowserPanel.BOOKMARKS) }
                MenuRow(Icons.Rounded.History, "History") { show(BrowserPanel.HISTORY) }
                if (!tab.isStart) {
                    MenuRow(Icons.Rounded.Movie, "Videos and music on this page") { browser.scanForMedia(); show(BrowserPanel.MEDIA) }
                    MenuRow(Icons.Rounded.OndemandVideo, "Look for the video with yt-dlp", detail = "Works on many sites where no file shows up") { close(); onSite(tab.url) }
                    MenuRow(Icons.Rounded.Download, "All files on this page") { show(BrowserPanel.FILES) }
                    MenuRow(Icons.Rounded.Search, "Find in page") { close(); onFind() }
                    MenuRow(Icons.Rounded.DesktopWindows, "Desktop site", checked = tab.desktop) { browser.toggleDesktop(); close() }
                    if (settings.blockAds) {
                        MenuRow(Icons.Rounded.Shield, "Block ads on this site", detail = if (tab.blocked > 0) "${tab.blocked} blocked on this page" else null, checked = !browser.adsAllowedHere()) {
                            browser.toggleAdsForSite(); close()
                        }
                        if (browser.canPick) MenuRow(Icons.Rounded.TouchApp, "Hide something on this page", detail = "Tap it, and it stays away") { close(); browser.startPicking() }
                        val count = browser.hiddenHere()
                        if (count > 0) MenuRow(Icons.Rounded.Visibility, "Show what you hid here", detail = "$count hidden on this site") { browser.showHidden(); close() }
                    }
                    MenuRow(Icons.Rounded.ContentCopy, "Copy link") { copy(context, WebAddress.clean(tab.url)); close() }
                    MenuRow(Icons.Rounded.PictureAsPdf, "Print or save as PDF") { close(); browser.print() }
                }
                MenuRow(Icons.Rounded.Tune, "Browser settings") { show(BrowserPanel.SETTINGS) }
            }
        }
        BrowserPanel.BOOKMARKS -> Sheet("Bookmarks", close) {
            if (data.bookmarks.isEmpty()) Hint("No bookmarks yet. Open the menu on a page and tap Save.")
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(data.bookmarks.reversed(), key = { it.url }) { page ->
                    PageRow(page, Icons.Rounded.Bookmark, onClick = { browser.open(page.url); close() }, onRemove = { browser.store.toggleBookmark(page.url, page.title) })
                }
            }
        }
        BrowserPanel.HISTORY -> Sheet("History", close) {
            var words by remember { mutableStateOf("") }
            if (data.history.isEmpty()) {
                Hint("Pages you visit appear here. Private tabs are never listed.")
            } else {
                OutlinedTextField(
                    value = words,
                    onValueChange = { words = it },
                    singleLine = true,
                    placeholder = { Text("Search history") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(Radius.md),
                    colors = amazeTextFieldColors()
                )
                Spacer(Modifier.height(Spacing.xs))
                val matches = data.history.filter { it.title.contains(words, true) || it.url.contains(words, true) }
                if (matches.isEmpty()) {
                    Hint("No history matches \"$words\".")
                } else {
                    LazyColumn(Modifier.heightIn(max = 440.dp)) {
                        items(matches, key = { it.url }) { page ->
                            PageRow(page, Icons.Rounded.History, onClick = { browser.open(page.url); close() }, onRemove = {
                                browser.store.change { all -> all.copy(history = all.history.filterNot { it.url == page.url }) }
                            })
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.xs))
                SecondaryButton("Clear history", { browser.clearData(history = true, siteData = false) })
            }
        }
        BrowserPanel.MEDIA -> Sheet("Found on this page", close) {
            val offers = tab.offers
            LaunchedEffect(offers.size) { browser.inspectMedia(tab) }
            if (offers.isEmpty()) Hint("Nothing found yet. Start the video or music on the page, then look again.")
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(offers, key = { it.url }) { link ->
                    val detail = tab.details[link.url]
                    ChoiceRow(
                        icon = if (link.kind == MediaKind.AUDIO) Icons.Rounded.MusicNote else Icons.Rounded.Movie,
                        title = link.name,
                        detail = describe(link, detail),
                        enabled = detail?.problem == null
                    ) {
                        browser.offer(tab, link)
                        close()
                    }
                }
            }
        }
        BrowserPanel.FILES -> Sheet("Files on this page", close) {
            PageFiles(browser, tab) { files ->
                onFiles(files.map { browser.request(tab, it.url, it.name) })
                close()
            }
        }
        BrowserPanel.SETTINGS -> Sheet("Browser settings", close) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Search with",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(Spacing.xs))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    SearchEngine.entries.forEach { engine ->
                        FilterPill(engine.label, settings.searchEngine == engine.key, { onSettingsChange(settings.copy(searchEngine = engine.key)) })
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
                val listsFrom = data.blockListAt.takeIf { it > 0L }?.let { ", updated " + Format.formatDate(it) }.orEmpty()
                MenuRow(Icons.Rounded.Shield, "Block ads and trackers", detail = "${"%,d".format(browser.filter.size)} rules$listsFrom", checked = settings.blockAds) {
                    onSettingsChange(settings.copy(blockAds = !settings.blockAds))
                }
                if (settings.blockAds) {
                    MenuRow(Icons.Rounded.Cookie, "Hide cookie banners", detail = "Closes most \"We use cookies\" messages. A few sites may need them.", checked = settings.hideCookieNotices) {
                        onSettingsChange(settings.copy(hideCookieNotices = !settings.hideCookieNotices))
                    }
                }
                MenuRow(Icons.AutoMirrored.Rounded.OpenInNew, "Block pop-ups", checked = settings.blockPopups) { onSettingsChange(settings.copy(blockPopups = !settings.blockPopups)) }
                Spacer(Modifier.height(Spacing.md))
                SecondaryButton("Clear history", { browser.clearData(history = true, siteData = false) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(Spacing.sm))
                SecondaryButton("Clear cookies and cache", { browser.clearData(history = false, siteData = true) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(Spacing.xs))
                Hint("Clearing cookies signs you out of websites.")
            }
        }
    }
}

@Composable
internal fun BrowserPrompts(browser: Browser, onDownload: (DownloadRequest) -> Unit) {
    val context = LocalContext.current
    val palette = LocalAmazePalette.current
    val close = { browser.prompt = null }
    when (val prompt = browser.prompt) {
        null -> Unit
        is BrowserPrompt.Download -> Sheet("Download this file?", close) {
            var name by remember(prompt) { mutableStateOf(prompt.name) }
            var bytes by remember(prompt) { mutableLongStateOf(prompt.request.bytes) }
            val stream = prompt.request.stream || MediaFinder.kindOf(prompt.request.url) == MediaKind.STREAM
            var qualities by remember(prompt) { mutableStateOf(emptyList<StreamQuality>()) }
            var chosen by remember(prompt) { mutableIntStateOf(0) }
            LaunchedEffect(prompt) {
                if (stream) {
                    qualities = withContext(Dispatchers.IO) {
                        runCatching { StreamFetcher(prompt.request.headers, DownloadControl()).qualities(prompt.request.url) }.getOrDefault(emptyList())
                    }.distinctBy { it.label }
                } else if (bytes <= 0L) {
                    bytes = withContext(Dispatchers.IO) {
                        runCatching { DirectProbe.probe(prompt.request.url, prompt.request.headers).totalBytes }.getOrDefault(-1L)
                    }
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("File name") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Radius.md),
                colors = amazeTextFieldColors()
            )
            Spacer(Modifier.height(Spacing.sm))
            Hint("${WebAddress.hostOf(prompt.request.url)} · ${if (stream) "video stream, saved as a video file" else if (bytes > 0L) Format.formatBytes(bytes) else "size not known"}")
            if (qualities.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    qualities.forEachIndexed { index, quality -> FilterPill(quality.label, chosen == index, { chosen = index }) }
                }
            }
            Spacer(Modifier.height(Spacing.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                PrimaryButton(
                    text = "Download",
                    onClick = {
                        // An unchanged name is only a guess from the link; the server may know better.
                        val height = qualities.getOrNull(chosen)?.height ?: 0
                        val typed = name.trim().takeIf { it.isNotEmpty() && (it != prompt.name || prompt.request.fileName != null) }
                        onDownload(prompt.request.copy(fileName = typed, stream = stream, streamHeight = height))
                        close()
                    },
                    icon = Icons.Rounded.Download,
                    height = 48.dp,
                    horizontalPadding = Spacing.md
                )
                SecondaryButton(
                    text = "Copy link",
                    onClick = { copy(context, prompt.request.url); close() },
                    height = 48.dp,
                    horizontalPadding = Spacing.md
                )
            }
        }
        is BrowserPrompt.Link -> Sheet(null, close) {
            val link = prompt.link?.takeIf { it.startsWith("http") }
            if (link != null) {
                Hint(WebAddress.pretty(link))
                MenuRow(Icons.Rounded.Add, "Open in new tab") { browser.newTab(link, browser.current.private); close() }
                MenuRow(Icons.AutoMirrored.Rounded.OpenInNew, "Open in background") { browser.newTab(link, browser.current.private, show = false); close() }
                MenuRow(Icons.Rounded.Download, "Download link") { browser.offer(browser.current, link) }
                MenuRow(Icons.Rounded.ContentCopy, "Copy link") { copy(context, WebAddress.clean(link)); close() }
                MenuRow(Icons.Rounded.Share, "Share link") { share(context, WebAddress.clean(link)); close() }
            }
            prompt.image?.let { image -> MenuRow(Icons.Rounded.Image, "Download picture") { browser.offer(browser.current, image) } }
            if (link == null && prompt.image == null) Hint("Nothing to do with this link")
        }
        is BrowserPrompt.OpenApp -> AmazeDialog(
            onDismissRequest = close,
            title = { Text("Open another app?") },
            text = { Text("${browser.current.host} wants to open a ${prompt.label} link in another app.") },
            confirmButton = {
                TextButton({
                    runCatching { context.startActivity(prompt.intent) }
                    close()
                }) { Text("Open", color = palette.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(close) { Text("Stay here", color = palette.textSecondary) }
            }
        )
        is BrowserPrompt.Login -> {
            var user by remember(prompt) { mutableStateOf("") }
            var password by remember(prompt) { mutableStateOf("") }
            AmazeDialog(
                onDismissRequest = { prompt.cancel(); close() },
                title = { Text("Sign in to ${prompt.host}") },
                text = {
                    Column {
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it },
                            singleLine = true,
                            label = { Text("User name") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Radius.md),
                            colors = amazeTextFieldColors()
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            singleLine = true,
                            label = { Text("Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Radius.md),
                            colors = amazeTextFieldColors()
                        )
                    }
                },
                confirmButton = {
                    TextButton({ prompt.answer(user, password); close() }) {
                        Text("Sign in", color = palette.accent, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton({ prompt.cancel(); close() }) {
                        Text("Cancel", color = palette.textSecondary)
                    }
                }
            )
        }
    }
}

/** Everything the page links to that is a file, to choose from by kind. */
@Composable
private fun PageFiles(browser: Browser, tab: BrowserTab, onDownload: (List<MediaLink>) -> Unit) {
    val palette = LocalAmazePalette.current
    var files by remember { mutableStateOf<List<MediaLink>?>(null) }
    var kind by remember { mutableStateOf<FileKind?>(null) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(tab.id) { browser.filesOnPage(tab) { files = it } }
    val all = files
    if (all == null) {
        Hint("Looking…")
        return
    }
    if (all.isEmpty()) {
        Hint("This page does not link to any files.")
        return
    }
    val kinds = remember(all) { all.groupingBy { Format.fileKind(it.name) }.eachCount() }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        modifier = Modifier.horizontalScroll(rememberScrollState())
    ) {
        FilterPill("All ${all.size}", kind == null, { kind = null })
        kinds.forEach { (value, count) -> FilterPill("${kindName(value)} $count", kind == value, { kind = value }) }
    }
    val shown = all.filter { kind == null || Format.fileKind(it.name) == kind }
    val allChosen = shown.all { it.url in chosen }
    TextButton(
        onClick = { chosen = if (allChosen) chosen - shown.map { it.url }.toSet() else chosen + shown.map { it.url } },
        modifier = Modifier.heightIn(min = 44.dp),
        contentPadding = PaddingValues(horizontal = Spacing.xs, vertical = 0.dp)
    ) {
        Text(
            text = if (allChosen) "Choose none" else "Choose all",
            style = MaterialTheme.typography.labelLarge,
            color = palette.accent
        )
    }
    LazyColumn(Modifier.heightIn(max = 400.dp)) {
        items(shown, key = { it.url }) { file ->
            val pick = { chosen = if (file.url in chosen) chosen - file.url else chosen + file.url }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(Radius.md))
                    .toggleable(value = file.url in chosen, role = Role.Checkbox, onValueChange = { pick() })
                    .padding(horizontal = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = file.url in chosen,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedBoxColor = palette.accent,
                        checkedCheckmarkColor = palette.onAccent,
                        checkedBorderColor = palette.accent,
                        uncheckedBoxColor = palette.inputBackground,
                        uncheckedBorderColor = palette.controlBorder
                    )
                )
                Spacer(Modifier.width(Spacing.xs))
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(WebAddress.hostOf(file.url), style = MaterialTheme.typography.labelSmall, color = palette.textTertiary, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(Spacing.md))
    PrimaryButton(
        text = "Download ${chosen.size} ${if (chosen.size == 1) "file" else "files"}",
        onClick = { onDownload(all.filter { it.url in chosen }) },
        enabled = chosen.isNotEmpty(),
        icon = Icons.Rounded.Download,
        modifier = Modifier.fillMaxWidth(),
        height = 48.dp
    )
}

private fun kindName(kind: FileKind) = when (kind) {
    FileKind.VIDEO -> "Videos"
    FileKind.AUDIO -> "Music"
    FileKind.IMAGE -> "Pictures"
    FileKind.DOCUMENT -> "Documents"
    FileKind.ARCHIVE -> "Archives"
    FileKind.APK -> "Apps"
    FileKind.OTHER -> "Other"
}

private fun describe(link: MediaLink, detail: MediaDetail?): String {
    detail?.problem?.let { return it }
    val seconds = detail?.seconds?.takeIf { it > 0 } ?: link.seconds
    val heights = detail?.heights.orEmpty()
    return listOfNotNull(
        link.kind.label,
        when {
            heights.size > 1 -> "${heights.last()}p to ${heights.first()}p"
            heights.size == 1 -> "${heights.first()}p"
            link.height > 0 -> "${link.height}p"
            else -> null
        },
        if (seconds > 0) Format.formatEta(seconds.toLong()) else null,
        detail?.bytes?.takeIf { it > 0L }?.let(Format::formatBytes),
        WebAddress.hostOf(link.url)
    ).joinToString(" · ")
}

/** A video that the page shows in full screen. */
@Composable
internal fun FullScreen(video: FullScreenVideo, activity: Activity?) {
    Dialog(onDismissRequest = video.close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (androidx.compose.ui.platform.LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(video) {
            val before = activity?.requestedOrientation
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
            window?.let {
                WindowCompat.getInsetsController(it, it.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
                it.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose { if (before != null) activity.requestedOrientation = before }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            factory = { context ->
                FrameLayout(context).apply {
                    (video.view.parent as? ViewGroup)?.removeView(video.view)
                    addView(video.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            onRelease = { it.removeAllViews() }
        )
    }
}

// -------------------------------------------------------------------- small parts

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String?, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalAmazePalette.current
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
        tonalElevation = 0.dp,
        scrimColor = palette.scrim.copy(alpha = 0.65f),
        shape = SheetShape,
        dragHandle = { SheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.xl)
        ) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    CircleIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Close",
                        onClick = onClose,
                        size = 36.dp
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
            }
            content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    val palette = LocalAmazePalette.current
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = palette.textSecondary,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(vertical = Spacing.xs)
    )
}

@Composable
private fun MenuRow(icon: ImageVector, text: String, detail: String? = null, checked: Boolean? = null, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    val shape = RoundedCornerShape(Radius.md)
    val base = Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
        .clip(shape)
    val interactive = if (checked != null) {
        base.toggleable(value = checked, role = Role.Switch, onValueChange = { onClick() })
    } else {
        base.clickable(role = Role.Button, onClick = onClick)
    }
    Row(
        modifier = interactive.padding(horizontal = Spacing.sm, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked == true) palette.accent else palette.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.textPrimary
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary
                )
            }
        }
        if (checked != null) {
            Spacer(Modifier.width(Spacing.sm))
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = amazeSwitchColors()
            )
        }
    }
}

@Composable
private fun QuickAction(icon: ImageVector, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) palette.download else palette.textTertiary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) palette.textSecondary else palette.textTertiary,
            maxLines = 1
        )
    }
}

@Composable
private fun ChoiceRow(icon: ImageVector, title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) palette.accent else palette.textTertiary,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) palette.textPrimary else palette.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 2
            )
        }
        if (enabled) {
            Spacer(Modifier.width(Spacing.sm))
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = "Download",
                tint = palette.accent,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun TabRow(tab: BrowserTab, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    val shape = RoundedCornerShape(Radius.md)
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.12f) else palette.surfaceRaised)
            .border(1.dp, if (selected) palette.accent.copy(alpha = 0.55f) else palette.border, shape)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(start = Spacing.md, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (tab.private) {
            Icon(
                imageVector = Icons.Rounded.VisibilityOff,
                contentDescription = "Private",
                tint = palette.violet,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(Spacing.sm))
        }
        Column(Modifier.weight(1f).padding(vertical = Spacing.sm)) {
            Text(
                text = tab.name,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!tab.isStart) {
                Text(
                    text = tab.host,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary,
                    maxLines = 1
                )
            }
        }
        CircleIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "Close tab",
            onClick = onClose,
            size = 34.dp,
            tint = palette.textSecondary,
            background = Color.Transparent,
            borderColor = Color.Transparent,
            iconSize = 18.dp
        )
    }
}

private fun copy(context: Context, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Amaze DLR", text))

private fun share(context: Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
    runCatching { context.startActivity(Intent.createChooser(send, "Share link")) }
}
