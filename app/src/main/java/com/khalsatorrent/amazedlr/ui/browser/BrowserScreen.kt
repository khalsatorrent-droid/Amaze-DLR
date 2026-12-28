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
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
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
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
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
        } else if (browser.picking) {
            PickBar(tab, onGrow = browser::growPicked, onHide = browser::hidePicked, onClose = browser::stopPicking)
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
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.md),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Sites.of(tab.url)?.let { site ->
                    PrimaryButton(
                        text = "Download from ${site.label}",
                        onClick = { onSite(tab.url) },
                        icon = Icons.Rounded.Download,
                        height = 46.dp
                    )
                }
                if (found > 0) {
                    PrimaryButton(
                        text = if (found == 1) "1 file found" else "$found files found",
                        onClick = {
                            browser.scanForMedia()
                            panel = BrowserPanel.MEDIA
                        },
                        icon = Icons.Rounded.Download,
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
    val fieldShape = RoundedCornerShape(Radius.md)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(46.dp)
                .clip(fieldShape)
                .background(palette.inputBackground)
                .border(1.dp, if (editing) palette.accent else palette.controlBorder, fieldShape)
                .padding(start = Spacing.md, end = 2.dp),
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
                tint = when {
                    tab.private -> palette.violet
                    secure || tab.isStart || editing -> palette.textSecondary
                    else -> palette.warning
                },
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(Spacing.sm))
            Box(Modifier.weight(1f)) {
                if (shown.text.isEmpty()) {
                    Text(
                        text = "Search or type a web address",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                    cursorBrush = SolidColor(palette.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = {
                        val typed = text.text
                        focus.clearFocus()
                        keyboard?.hide()
                        editing = false
                        onOpen(typed)
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Web address" }
                        .onFocusChanged { state ->
                            if (state.isFocused && !editing) {
                                text = TextFieldValue(tab.url, TextRange(0, tab.url.length))
                                focusedAt = SystemClock.uptimeMillis()
                            }
                            editing = state.isFocused
                        }
                )
            }
            if (editing && text.text.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(Spacing.touch)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "Clear address"
                        ) { text = TextFieldValue("") },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Spacer(Modifier.width(Spacing.xs))
        TabsButton(count = tabCount, private = tab.private, onClick = onTabs)
        CircleIconButton(
            icon = Icons.Rounded.MoreVert,
            contentDescription = "Browser menu",
            onClick = onMenu,
            size = 38.dp,
            tint = palette.textSecondary,
            background = Color.Transparent,
            borderColor = Color.Transparent
        )
    }
}

@Composable
private fun TabsButton(count: Int, private: Boolean, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.sm)
    Box(
        modifier = Modifier
            .size(Spacing.touch)
            .clip(shape)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                onClickLabel = "Show tabs, $count open",
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(shape)
                .background(if (private) palette.violet.copy(alpha = 0.14f) else palette.surfaceRaised)
                .border(1.dp, if (private) palette.violet else palette.controlBorder, shape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = count.coerceAtMost(99).toString(),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                color = if (private) palette.violet else palette.textPrimary
            )
        }
    }
}

@Composable
private fun FindBar(tab: BrowserTab, onFind: (String) -> Unit, onNext: (Boolean) -> Unit, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    var words by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val fieldShape = RoundedCornerShape(Radius.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(46.dp)
                .clip(fieldShape)
                .background(palette.inputBackground)
                .border(1.dp, palette.controlBorder, fieldShape)
                .padding(horizontal = Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(Spacing.sm))
            Box(Modifier.weight(1f)) {
                if (words.isEmpty()) {
                    Text(
                        text = "Find in page",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textTertiary,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = words,
                    onValueChange = {
                        words = it
                        onFind(it)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                    cursorBrush = SolidColor(palette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onNext(true) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                )
            }
            if (words.isNotEmpty()) {
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    text = "${tab.found.first}/${tab.found.second}",
                    style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                    color = palette.textSecondary
                )
            }
        }
        CircleIconButton(
            icon = Icons.Rounded.KeyboardArrowUp,
            contentDescription = "Previous match",
            onClick = { onNext(false) },
            size = 38.dp,
            tint = palette.textSecondary,
            background = Color.Transparent,
            borderColor = Color.Transparent
        )
        CircleIconButton(
            icon = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Next match",
            onClick = { onNext(true) },
            size = 38.dp,
            tint = palette.textSecondary,
            background = Color.Transparent,
            borderColor = Color.Transparent
        )
        CircleIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "Close search",
            onClick = onClose,
            size = 38.dp,
            tint = palette.textSecondary,
            background = Color.Transparent,
            borderColor = Color.Transparent
        )
    }
}

/** Takes the place of the address while the user chooses what to hide. */
@Composable
private fun PickBar(tab: BrowserTab, onGrow: () -> Unit, onHide: () -> Unit, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    val picked = tab.picked
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .padding(start = Spacing.md, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = if (picked == null) "Tap what you want to hide" else "Hide the marked part?",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textPrimary,
            maxLines = 2,
            modifier = Modifier.weight(1f)
        )
        if (picked != null) {
            if (picked.canGrow) SecondaryButton("Bigger", onGrow, height = 44.dp, horizontalPadding = Spacing.md)
            PrimaryButton("Hide", onHide, height = 44.dp, horizontalPadding = Spacing.md)
        }
        CircleIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "Stop choosing",
            onClick = onClose,
            size = 38.dp,
            tint = palette.textSecondary,
            background = Color.Transparent,
            borderColor = Color.Transparent
        )
    }
}

@Composable
private fun LoadingLine(tab: BrowserTab) {
    val palette = LocalAmazePalette.current
    Box(Modifier.fillMaxWidth().height(2.dp)) {
        if (tab.progress < 1f && !tab.isStart) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(tab.progress.coerceIn(0.03f, 1f))
                    .background(palette.accent)
            )
        }
    }
}

@Composable
private fun StartPage(browser: Browser, onOpen: (String) -> Unit) {
    val palette = LocalAmazePalette.current
    val data by browser.store.data.collectAsStateWithLifecycle()
    val private = browser.current.private
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        item {
            Spacer(Modifier.height(Spacing.md))
            Text(
                text = if (private) "Private tab" else "Browse and download",
                style = MaterialTheme.typography.headlineSmall,
                color = palette.textPrimary
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = if (private) {
                    "Pages you open here are not kept in the history, and cookies are deleted when you close the last private tab. Files you download stay."
                } else {
                    "Open a site and tap its download link. Videos and music on the page are found for you. Press and hold a link or picture for more."
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
            Spacer(Modifier.height(Spacing.md))
        }
        if (data.bookmarks.isNotEmpty()) {
            item { StartHeading("Bookmarks") }
            items(data.bookmarks.takeLast(12).reversed(), key = { "b" + it.url }) { PageRow(it, Icons.Rounded.Bookmark, onClick = { onOpen(it.url) }) }
        }
        if (!private && data.history.isNotEmpty()) {
            item { StartHeading("Recent") }
            items(data.history.take(8), key = { "h" + it.url }) { PageRow(it, Icons.Rounded.History, onClick = { onOpen(it.url) }) }
        }
        item { Spacer(Modifier.height(Spacing.lg)) }
    }
}

@Composable
private fun StartHeading(text: String) {
    val palette = LocalAmazePalette.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = palette.textTertiary,
        modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.xs, start = 2.dp)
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
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick
            )
            .padding(start = Spacing.sm, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = palette.download, modifier = Modifier.size(18.dp))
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
        if (onRemove != null) {
            Spacer(Modifier.width(Spacing.xs))
            CircleIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Remove",
                onClick = onRemove,
                size = 34.dp,
                tint = palette.textTertiary,
                background = Color.Transparent,
                borderColor = Color.Transparent,
                iconSize = 18.dp
            )
        }
    }
}
