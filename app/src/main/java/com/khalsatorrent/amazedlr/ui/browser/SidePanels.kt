package com.khalsatorrent.amazedlr.ui.browser

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.browser.Browser
import com.khalsatorrent.amazedlr.browser.BrowserTab
import com.khalsatorrent.amazedlr.browser.IconStore
import com.khalsatorrent.amazedlr.browser.MediaKind
import com.khalsatorrent.amazedlr.browser.MediaLink
import com.khalsatorrent.amazedlr.browser.SavedPage
import com.khalsatorrent.amazedlr.browser.SavedPages
import com.khalsatorrent.amazedlr.browser.WebAddress
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.FileKind
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.ui.components.AmazeDialog
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.amazeTextFieldColors
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** What is on the page, what is downloading, and every open tab as it looks. */
@Composable
internal fun OverviewPanel(
    browser: Browser,
    downloads: StateFlow<List<DownloadItem>>,
    onClose: () -> Unit,
    onFiles: (List<DownloadRequest>) -> Unit,
    onAllFiles: () -> Unit,
    onShowDownloads: () -> Unit
) {
    val tab = browser.current
    val all by downloads.collectAsStateWithLifecycle()
    val running = all.filter { it.status.isActive && !it.hidden }
    LaunchedEffect(tab.id, tab.url) {
        if (tab.isStart) return@LaunchedEffect
        browser.scanForMedia(tab)
        browser.lookForFiles(tab)
    }
    LaunchedEffect(tab.id, tab.offers.size) { browser.inspectMedia(tab) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        // Room for a message at the bottom.
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, bottom = 84.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        wide("head") { PanelHead("Overview", onClose) }
        if (!tab.isStart) wide("page") { OnThisPage(browser, tab, onFiles, onAllFiles) }
        if (running.isNotEmpty()) wide("running") { Running(running, onShowDownloads) }
        wide("tabs") {
            Column {
                Heading(if (browser.tabs.size == 1) "1 tab" else "${browser.tabs.size} tabs")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    PrimaryButton("New tab", { browser.newTab(); onClose() }, Modifier.weight(1f), Icons.Rounded.Add, height = 44.dp, horizontalPadding = Spacing.sm)
                    SecondaryButton("Private", { if (browser.newTab(private = true) != null) onClose() }, Modifier.weight(1f), Icons.Rounded.VisibilityOff, horizontalPadding = Spacing.sm)
                }
            }
        }
        items(browser.tabs.toList(), key = { it.id }) { item ->
            TabCard(
                tab = item,
                icons = browser.icons,
                selected = item === tab,
                onClick = { browser.select(browser.tabs.indexOf(item)); onClose() },
                onClose = { browser.dismiss(listOf(item)) },
                modifier = Modifier.animateItem()
            )
        }
        if (browser.tabs.size > 1) wide("all") {
            TextButton({ browser.dismiss(browser.tabs.toList()); onClose() }, Modifier.heightIn(min = 44.dp)) {
                Text("Close all tabs", style = MaterialTheme.typography.labelLarge, color = LocalAmazePalette.current.textSecondary)
            }
        }
    }
}

private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key, span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun OnThisPage(browser: Browser, tab: BrowserTab, onFiles: (List<DownloadRequest>) -> Unit, onAllFiles: () -> Unit) {
    val palette = LocalAmazePalette.current
    val offers = tab.offers
    val files = tab.files.orEmpty()
    val pictures = remember(files) { files.filter { Format.fileKind(it.name) == FileKind.IMAGE } }
    val others = files.size - pictures.size
    Column {
        Heading("On this page")
        offers.take(3).forEach { link ->
            val detail = tab.details[link.url]
            ChoiceRow(
                icon = if (link.kind == MediaKind.AUDIO) Icons.Rounded.MusicNote else Icons.Rounded.Movie,
                title = link.name,
                detail = describe(link, detail),
                enabled = detail?.problem == null
            ) { browser.offer(tab, link) }
        }
        if (pictures.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.xs))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                items(pictures.take(40), key = { it.url }) { picture -> PictureTile(browser, tab, picture) }
            }
        }
        if (files.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (pictures.size > 1) SecondaryButton(
                    text = "Save ${pictures.size} pictures",
                    onClick = { onFiles(pictures.map { browser.request(tab, it.url, it.name) }) },
                    icon = Icons.Rounded.Download,
                    horizontalPadding = Spacing.md
                )
                if (files.size > 1 || others > 0) SecondaryButton(if (others == 0) "Choose" else if (files.size == 1) "1 file" else "All ${files.size} files", onAllFiles, horizontalPadding = Spacing.md)
            }
        }
        if (offers.isEmpty() && files.isEmpty()) Text(
            text = if (tab.files == null) "Looking…" else "No videos, pictures or files here yet. A video often shows up once it plays.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary
        )
    }
}

@Composable
private fun PictureTile(browser: Browser, tab: BrowserTab, link: MediaLink) {
    val palette = LocalAmazePalette.current
    val picture by produceState<Bitmap?>(null, link.url) { value = browser.pictures.ofFile(browser.request(tab, link.url), 160) }
    val shape = RoundedCornerShape(Radius.md)
    Box(
        modifier = Modifier
            .size(84.dp)
            .clip(shape)
            .background(palette.surfaceRaised)
            .border(1.dp, palette.border, shape)
            .clickable(role = Role.Button, onClickLabel = "Download") { browser.offer(tab, link) }
            .semantics { contentDescription = "Picture ${link.name}" },
        contentAlignment = Alignment.Center
    ) {
        val shown = picture
        if (shown != null) Image(remember(shown) { shown.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.Image, null, tint = palette.textTertiary, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun Running(items: List<DownloadItem>, onShow: () -> Unit) {
    val palette = LocalAmazePalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .clickable(role = Role.Button, onClickLabel = "Show downloads", onClick = onShow)
    ) {
        Heading(if (items.size > 3) "Downloading now: ${items.size}" else "Downloading now")
        items.take(3).forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    text = listOfNotNull(
                        if (item.totalBytes > 0L) "${(item.progressFraction * 100).toInt()}%" else null,
                        if (item.speedBps > 0L) Format.formatSpeed(item.speedBps) else null
                    ).joinToString(" · ").ifEmpty { "Starting" },
                    style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                    color = palette.textSecondary,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(6.dp))
            AmazeProgressBar(item.progressFraction, Modifier.fillMaxWidth(), height = 4.dp, indeterminate = item.isIndeterminate)
            Spacer(Modifier.height(Spacing.md))
        }
    }
}

@Composable
private fun TabCard(tab: BrowserTab, icons: IconStore, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val palette = LocalAmazePalette.current
    val shape = RoundedCornerShape(Radius.lg)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.surfaceRaised)
            .border(if (selected) 2.dp else 1.dp, if (selected) palette.accent else palette.border, shape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
    ) {
        Row(Modifier.padding(start = Spacing.sm).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tab.private) Icon(Icons.Rounded.VisibilityOff, "Private", tint = palette.violet, modifier = Modifier.size(18.dp))
            else SiteIcon(icons, tab.url, tab.name, 20.dp, live = tab.icon)
            Text(
                text = tab.name,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
            )
            CircleIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Close tab",
                onClick = onClose,
                size = 32.dp,
                tint = palette.textSecondary,
                background = Color.Transparent,
                borderColor = Color.Transparent,
                iconSize = 17.dp
            )
        }
        Box(Modifier.fillMaxWidth().aspectRatio(1.12f).background(palette.background), contentAlignment = Alignment.Center) {
            val preview = tab.preview
            if (preview != null) {
                Image(remember(preview) { preview.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            } else {
                SiteIcon(icons, tab.url, tab.name, 44.dp, live = tab.icon)
            }
        }
    }
}

/** Bookmarks in their folders, and the page that is open to add to them. */
@Composable
internal fun BookmarksPanel(browser: Browser, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    val data by browser.store.data.collectAsStateWithLifecycle()
    val tab = browser.current
    var words by rememberSaveable { mutableStateOf("") }
    var opened by rememberSaveable { mutableStateOf("") }
    var changing by remember { mutableStateOf<SavedPage?>(null) }
    val folders = remember(data.bookmarks) { SavedPages.folders(data.bookmarks) }
    // The last bookmark of a folder takes the folder with it.
    val folder = if (folders.any { it.first == opened }) opened else ""
    val searching = words.isNotBlank()
    val shown = remember(data.bookmarks, words, folder) {
        if (searching) SavedPages.search(data.bookmarks.reversed(), words) else SavedPages.inFolder(data.bookmarks, folder)
    }
    BackHandler(folder.isNotEmpty() || searching) { if (searching) words = "" else opened = "" }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, bottom = 84.dp)
    ) {
        item("head") { PanelHead(folder.ifEmpty { "Bookmarks" }, onClose, onBack = if (folder.isEmpty()) null else ({ opened = "" })) }
        if (!tab.isStart) item("this") {
            val saved = data.bookmarks.any { it.url == tab.url }
            SecondaryButton(
                text = if (saved) "This page is saved" else if (folder.isEmpty()) "Save this page" else "Save this page here",
                onClick = { browser.store.toggleBookmark(tab.url, tab.name, folder) },
                modifier = Modifier.fillMaxWidth(),
                icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                contentColor = if (saved) palette.accent else palette.textPrimary
            )
            Spacer(Modifier.height(Spacing.sm))
        }
        if (data.bookmarks.size > 7) item("search") {
            OutlinedTextField(
                value = words,
                onValueChange = { words = it },
                singleLine = true,
                placeholder = { Text("Search bookmarks") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Radius.md),
                colors = amazeTextFieldColors()
            )
            Spacer(Modifier.height(Spacing.sm))
        }
        if (!searching && folder.isEmpty()) items(folders, key = { "folder " + it.first }) { (name, count) ->
            FolderRow(name, count) { opened = name }
        }
        items(shown, key = { it.url }) { page ->
            PageRow(
                page = page,
                icons = browser.icons,
                onClick = { browser.open(page.url); onClose() },
                onLongClick = { browser.newTab(page.url, tab.private); onClose() },
                action = Icons.Rounded.MoreVert to "Change ${page.title}",
                onAction = { changing = page },
                modifier = Modifier.animateItem()
            )
        }
        if (shown.isEmpty()) item("none") {
            Text(
                text = when {
                    searching -> "No bookmark matches \"$words\"."
                    folders.isNotEmpty() -> ""
                    tab.isStart -> "No bookmarks yet. Open a page, swipe left and save it here."
                    else -> "No bookmarks yet. Save this page to begin."
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                modifier = Modifier.padding(vertical = Spacing.sm)
            )
        }
    }
    changing?.let { page -> BookmarkDialog(browser, page, folders.map { it.first }) { changing = null } }
}

@Composable
private fun FolderRow(name: String, count: Int, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(role = Role.Button, onClickLabel = "Open folder", onClick = onClick)
            .padding(horizontal = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Folder, null, tint = palette.warning, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(Spacing.md))
        Text(name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(count.toString(), style = MaterialTheme.typography.labelMedium.merge(TnumStyle), color = palette.textTertiary, modifier = Modifier.padding(end = Spacing.sm))
    }
}

@Composable
private fun BookmarkDialog(browser: Browser, page: SavedPage, folders: List<String>, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    var title by remember(page) { mutableStateOf(page.title) }
    var folder by remember(page) { mutableStateOf(page.folder) }
    AmazeDialog(
        onDismissRequest = onClose,
        title = { Text("Bookmark") },
        text = {
            Column {
                OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Radius.md), colors = amazeTextFieldColors())
                Spacer(Modifier.height(Spacing.sm))
                OutlinedTextField(folder, { folder = it }, singleLine = true, label = { Text("Folder") }, placeholder = { Text("None") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Radius.md), colors = amazeTextFieldColors())
                if (folders.isNotEmpty()) {
                    Spacer(Modifier.height(Spacing.sm))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        folders.forEach { name -> FilterPill(name, name == folder, { folder = if (name == folder) "" else name }) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                browser.store.change { it.copy(bookmarks = SavedPages.changed(it.bookmarks, page.url, title, folder)) }
                onClose()
            }) { Text("Save", color = palette.accent, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton({ browser.store.toggleBookmark(page.url, page.title); onClose() }) { Text("Remove", color = palette.danger) }
            TextButton(onClose) { Text("Cancel", color = palette.textSecondary) }
        }
    )
}

// -------------------------------------------------------------------- small parts

@Composable
private fun PanelHead(title: String, onClose: () -> Unit, onBack: (() -> Unit)? = null) {
    val palette = LocalAmazePalette.current
    Row(Modifier.fillMaxWidth().padding(top = Spacing.sm, bottom = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "All bookmarks", onBack, size = 36.dp)
            Spacer(Modifier.width(Spacing.sm))
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        CircleIconButton(Icons.Rounded.Close, "Close", onClose, size = 36.dp)
    }
}

@Composable
internal fun Heading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = LocalAmazePalette.current.textTertiary,
        modifier = Modifier.padding(top = Spacing.xs, bottom = Spacing.sm, start = 2.dp)
    )
}

/** The picture of a website, or its first letter when there is none. */
@Composable
internal fun SiteIcon(icons: IconStore, url: String, name: String, size: Dp, modifier: Modifier = Modifier, live: Bitmap? = null) {
    val palette = LocalAmazePalette.current
    val changes = icons.changes
    val stored by produceState(icons.ready(url), url, changes) { value = icons.ready(url) ?: withContext(Dispatchers.IO) { icons.read(url) } }
    val icon = live ?: stored
    val shape = RoundedCornerShape(size * 0.24f)
    if (icon != null) {
        // Many icons are dark and expect a light page behind them.
        Box(modifier.size(size).clip(shape).background(if (palette.isDark) Color(0xFFE9EDF3) else palette.surfaceRaised), contentAlignment = Alignment.Center) {
            Image(remember(icon) { icon.asImageBitmap() }, null, Modifier.size(size * 0.78f), contentScale = ContentScale.Fit)
        }
    } else {
        Box(modifier.size(size).clip(shape).background(palette.download.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            val letter = (WebAddress.hostOf(url).removePrefix("www.").ifEmpty { name }).firstOrNull()?.uppercase() ?: "•"
            Text(letter, fontSize = (size.value * 0.5f).sp, lineHeight = (size.value * 0.6f).sp, fontWeight = FontWeight.Bold, color = palette.download)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PageRow(
    page: SavedPage,
    icons: IconStore,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    note: String? = null,
    action: Pair<androidx.compose.ui.graphics.vector.ImageVector, String>? = null,
    onAction: () -> Unit = {}
) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .combinedClickable(role = Role.Button, onLongClickLabel = if (onLongClick != null) "Open in new tab" else null, onLongClick = onLongClick, onClick = onClick)
            .padding(start = Spacing.sm, end = if (action != null) 0.dp else Spacing.sm, top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SiteIcon(icons, page.url, page.title, 28.dp)
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                text = page.title.ifBlank { WebAddress.pretty(page.url) },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = WebAddress.pretty(page.url),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (note != null) Text(note, style = MaterialTheme.typography.labelSmall, color = palette.accent, modifier = Modifier.padding(start = Spacing.sm))
        if (action != null) CircleIconButton(
            icon = action.first,
            contentDescription = action.second,
            onClick = onAction,
            size = 34.dp,
            tint = palette.textTertiary,
            background = Color.Transparent,
            borderColor = Color.Transparent,
            iconSize = 18.dp
        )
    }
}
