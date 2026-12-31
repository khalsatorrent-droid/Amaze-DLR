package com.khalsatorrent.amazedlr.ui.browser

import android.app.Activity
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.textclassifier.TextClassifier
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.browser.Browser
import com.khalsatorrent.amazedlr.browser.BrowserTab
import com.khalsatorrent.amazedlr.browser.SavedPage
import com.khalsatorrent.amazedlr.browser.SavedPages
import com.khalsatorrent.amazedlr.browser.WebAddress
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.SwipeAction
import com.khalsatorrent.amazedlr.sites.Sites
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Motion
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlin.math.abs
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal enum class BrowserPanel { MENU, HISTORY, MEDIA, FILES, SETTINGS }

@Composable
fun BrowserScreen(
    browser: Browser,
    settings: AppSettings,
    downloads: StateFlow<List<DownloadItem>>,
    onSettingsChange: (AppSettings) -> Unit,
    onDownload: (DownloadRequest) -> Unit,
    onSite: (String) -> Unit,
    onFiles: (List<DownloadRequest>) -> Unit,
    onShowDownloads: () -> Unit
) {
    val activity = LocalActivity.current
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val drawer = remember { SideDrawerState(scope).also { it.onBegin = browser::takePicture } }
    drawer.toLeft = SwipeAction.of(settings.swipeLeft, SwipeAction.BOOKMARKS)
    drawer.toRight = SwipeAction.of(settings.swipeRight, SwipeAction.OVERVIEW)
    val covered = drawer.showing != null
    /** What is typed in the address field, null when nobody is typing. */
    var typed by remember { mutableStateOf<String?>(null) }
    val hidden = covered || typed != null
    SideEffect { browser.covered = hidden }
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

    BackHandler(enabled = !tab.isStart || browser.fullScreen != null || finding || typed != null) {
        if (typed != null) {
            focus.clearFocus()
        } else if (finding) {
            browser.find("")
            finding = false
        } else {
            browser.back()
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { drawer.width = minOf(it.width * 0.88f, with(density) { 380.dp.toPx() }) }) {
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
                onTabs = { focus.clearFocus(); drawer.show(SwipeAction.OVERVIEW) },
                onMenu = { panel = BrowserPanel.MENU },
                onTyping = { typed = it },
                canStep = { browser.currentIndex + it in browser.tabs.indices },
                onStepBegins = browser::takePicture,
                onStep = { browser.select(browser.currentIndex + it) }
            )
        }
        LoadingLine(tab)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab.isStart) StartPage(browser, drawer, onOpen = browser::open) else PageView(browser, tab, drawer, covered)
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
            typed?.let { Suggestions(browser, it, onDone = { focus.clearFocus() }) }
        }
    }
    SideDrawer(drawer, title = { it.label }) { action ->
        if (action == SwipeAction.BOOKMARKS) {
            BookmarksPanel(browser, onClose = drawer::close)
        } else {
            OverviewPanel(
                browser = browser,
                downloads = downloads,
                onClose = drawer::close,
                onFiles = onFiles,
                onAllFiles = { panel = BrowserPanel.FILES },
                onShowDownloads = onShowDownloads
            )
        }
    }
    }

    BrowserPanels(browser, tab, settings, downloads, onSettingsChange, panel, show = { panel = it }, onFiles = onFiles, onSite = onSite, onFind = { finding = true }, onBookmarks = { drawer.show(SwipeAction.BOOKMARKS) })
    BrowserPrompts(browser, onDownload)
    browser.fullScreen?.let { FullScreen(it, activity) }
}

@Composable
private fun PageView(browser: Browser, tab: BrowserTab, drawer: SideDrawerState, covered: Boolean) {
    // The key also changes when a page crashed and has to be made again.
    val key = tab.id to browser.crashes
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            SwipeFrame(context).also {
                it.drawer = drawer
                browser.onFreeSwipe = it::pageAllows
            }
        },
        update = { frame ->
            // TalkBack must not read the page behind an open panel.
            frame.importantForAccessibility = if (covered) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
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

/** The address. A swipe on it goes to the tab beside this one. */
@Composable
private fun AddressBar(
    tab: BrowserTab,
    tabCount: Int,
    onOpen: (String) -> Unit,
    onTabs: () -> Unit,
    onMenu: () -> Unit,
    onTyping: (String?) -> Unit,
    canStep: (Int) -> Boolean,
    onStepBegins: () -> Unit,
    onStep: (Int) -> Unit
) {
    val palette = LocalAmazePalette.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember(tab.id) { mutableStateOf(false) }
    var text by remember(tab.id) { mutableStateOf(TextFieldValue("")) }
    var focusedAt by remember { mutableLongStateOf(0L) }
    val shown = if (editing) text else TextFieldValue(if (tab.isStart) "" else WebAddress.pretty(tab.url))
    val fieldShape = RoundedCornerShape(Radius.md)
    val scope = rememberCoroutineScope()
    val aside = remember { Animatable(0f) }
    val now by rememberUpdatedState(Triple(canStep, onStepBegins, onStep))
    LaunchedEffect(editing, text.text) { onTyping(if (!editing) null else if (text.text == tab.url) "" else text.text) }
    DisposableEffect(Unit) { onDispose { onTyping(null) } }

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
                .pointerInput(editing) {
                    if (editing) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var taken = false
                        var way = 0f
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            way = change.position.x - down.position.x
                            if (!taken && abs(way) > viewConfiguration.touchSlop * 1.5f && abs(way) > 1.5f * abs(change.position.y - down.position.y)) {
                                taken = true
                                now.second()
                            }
                            if (!taken && !change.pressed) break
                            if (!taken) continue
                            // Where there is no tab, the field gives way only a little.
                            val shift = way * if (now.first(if (way < 0f) 1 else -1)) 0.5f else 0.12f
                            scope.launch { aside.snapTo(shift) }
                            change.consume()
                            if (!change.pressed) break
                        }
                        if (!taken) return@awaitEachGesture
                        val step = if (way < 0f) 1 else -1
                        if (abs(way) > 56.dp.toPx() && now.first(step)) now.third(step)
                        scope.launch { aside.animateTo(0f, tween(Motion.BASE, easing = Motion.EaseOut)) }
                    }
                }
                .graphicsLayer {
                    translationX = aside.value
                    alpha = 1f - (abs(aside.value) / size.width).coerceIn(0f, 0.6f)
                }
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

/** What may be meant by the text in the address field. Covers the page while somebody types. */
@Composable
private fun Suggestions(browser: Browser, typed: String, onDone: () -> Unit) {
    val palette = LocalAmazePalette.current
    val context = LocalContext.current
    val data by browser.store.data.collectAsStateWithLifecycle()
    val tab = browser.current
    val others = browser.tabs.filter { it !== tab && !it.isStart && it.private == tab.private }
    val found = remember(typed, data, others.size) { SavedPages.suggest(typed, others.map { SavedPage(it.url, it.title) }, data.bookmarks, data.history) }
    val copied = remember { linkIsCopied(context) }
    if (found.isEmpty() && !(copied && typed.isBlank())) return
    LazyColumn(Modifier.fillMaxSize().background(palette.background).imePadding().padding(horizontal = Spacing.md)) {
        if (copied && typed.isBlank()) item("copied") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(Radius.md))
                    .clickable(role = Role.Button) {
                        val text = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                        Format.normalizeUrl(text)?.let(browser::open)
                        onDone()
                    }
                    .padding(horizontal = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.ContentPaste, null, tint = palette.accent, modifier = Modifier.padding(3.dp).size(22.dp))
                Spacer(Modifier.width(Spacing.md))
                Text("Open the link you copied", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
            }
        }
        items(found, key = { it.page.url }) { hit ->
            PageRow(
                page = hit.page,
                icons = browser.icons,
                note = when (hit.origin) {
                    SavedPages.Origin.TAB -> "Open tab"
                    SavedPages.Origin.BOOKMARK -> "Bookmark"
                    SavedPages.Origin.HISTORY -> null
                },
                onClick = {
                    val at = browser.tabs.indexOfFirst { it !== tab && it.url == hit.page.url }
                    if (hit.origin == SavedPages.Origin.TAB && at >= 0) browser.select(at) else browser.open(hit.page.url)
                    onDone()
                }
            )
        }
    }
}

/** Whether there seems to be a link in the clipboard. Android tells the user when an app reads it, so newer versions are only asked what it is. */
private fun linkIsCopied(context: Context): Boolean = runCatching {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val about = clipboard.primaryClipDescription ?: return false
    if (!about.hasMimeType("text/*")) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        about.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE && about.getConfidenceScore(TextClassifier.TYPE_URL) >= 0.5f
    } else {
        Format.normalizeUrl(clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()) != null
    }
}.getOrDefault(false)

@Composable
private fun StartPage(browser: Browser, drawer: SideDrawerState, onOpen: (String) -> Unit) {
    val palette = LocalAmazePalette.current
    val data by browser.store.data.collectAsStateWithLifecycle()
    val private = browser.current.private
    LazyColumn(
        modifier = Modifier.fillMaxSize().opensSideDrawer(drawer).padding(horizontal = Spacing.lg),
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
            val left = drawer.toLeft
            val right = drawer.toRight
            val hint = listOfNotNull(
                if (left == SwipeAction.NOTHING) null else "left for ${left.label.lowercase()}",
                if (right == SwipeAction.NOTHING) null else "right for ${if (right == SwipeAction.OVERVIEW) "tabs, downloads and what is on the page" else right.label.lowercase()}"
            )
            if (hint.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.xs))
                Text("Swipe ${hint.joinToString(", ")}.", style = MaterialTheme.typography.bodySmall, color = palette.accent)
            }
            Spacer(Modifier.height(Spacing.md))
        }
        if (data.bookmarks.isNotEmpty()) {
            item { StartHeading("Bookmarks") }
            items(data.bookmarks.takeLast(8).reversed().chunked(4), key = { row -> "b" + row.first().url }) { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { SiteTile(browser, it, Modifier.weight(1f)) { onOpen(it.url) } }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (!private && data.history.isNotEmpty()) {
            item { StartHeading("Recent") }
            items(data.history.take(8), key = { "h" + it.url }) { PageRow(it, browser.icons, onClick = { onOpen(it.url) }) }
        }
        item { Spacer(Modifier.height(Spacing.lg)) }
    }
}

@Composable
private fun SiteTile(browser: Browser, page: SavedPage, modifier: Modifier, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(Radius.md))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SiteIcon(browser.icons, page.url, page.title, 48.dp)
        Spacer(Modifier.height(6.dp))
        Text(
            text = page.title.ifBlank { WebAddress.pretty(page.url) },
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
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
