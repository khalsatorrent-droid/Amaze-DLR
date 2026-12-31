package com.khalsatorrent.amazedlr.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.ui.browser.BrowserScreen
import com.khalsatorrent.amazedlr.ui.components.AmazeBackground
import com.khalsatorrent.amazedlr.ui.components.AmazeDialog
import com.khalsatorrent.amazedlr.ui.screens.DownloadsScreen
import com.khalsatorrent.amazedlr.ui.screens.ProxiesScreen
import com.khalsatorrent.amazedlr.ui.screens.SettingsScreen
import com.khalsatorrent.amazedlr.ui.screens.SeveralActions
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Motion
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private enum class AmazeTab(val key: String, val label: String, val icon: ImageVector) {
    DOWNLOADS("downloads", "Downloads", Icons.Rounded.Download),
    BROWSER("browser", "Browser", Icons.Rounded.Language),
    PROXIES("proxies", "Proxies", Icons.Rounded.CloudQueue),
    SETTINGS("settings", "Settings", Icons.Rounded.Tune)
}

@Composable
fun AmazeApp(viewModel: AmazeViewModel) {
    val context = LocalContext.current
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val proxyScan by viewModel.proxyScan.collectAsStateWithLifecycle()
    val boostText by viewModel.boostText.collectAsStateWithLifecycle("")
    val logSize by viewModel.logSize.collectAsStateWithLifecycle()
    val update by viewModel.update.collectAsStateWithLifecycle()
    val siteLink by viewModel.siteLink.collectAsStateWithLifecycle()
    val copied by viewModel.copied.collectAsStateWithLifecycle()
    val hiddenOpen by viewModel.hiddenOpen.collectAsStateWithLifecycle()
    val chosen by viewModel.chosen.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.openHidden(false) }

    var tabKey by rememberSaveable { mutableStateOf(AmazeTab.DOWNLOADS.key) }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val activeTab = AmazeTab.entries.firstOrNull { it.key == tabKey } ?: AmazeTab.DOWNLOADS
    val activeCount = downloads.count { it.status.isActive }
    val kept = rememberSaveableStateHolder()
    val arrived = remember(activeTab) { Animatable(0f) }
    LaunchedEffect(arrived) { arrived.animateTo(1f, tween(Motion.BASE, easing = Motion.EaseOut)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }

    LaunchedEffect(Unit) {
        // The newest message replaces the one that is still shown.
        viewModel.messages.collectLatest { notice ->
            val message = notice.text
            if (message.startsWith("Download added") ||
                message.startsWith("Shared link added") ||
                message.startsWith("Opened link added")
            ) {
                tabKey = AmazeTab.DOWNLOADS.key
            }
            val answer = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = notice.action,
                withDismissAction = true,
                duration = if (notice.action == null) SnackbarDuration.Short else SnackbarDuration.Long
            )
            if (answer == SnackbarResult.ActionPerformed) notice.onAction()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.pages.collect { page ->
            viewModel.browser.newTab(page)
            tabKey = AmazeTab.BROWSER.key
        }
    }

    BackHandler(enabled = activeTab != AmazeTab.DOWNLOADS) {
        tabKey = AmazeTab.DOWNLOADS.key
    }
    BackHandler(enabled = activeTab == AmazeTab.DOWNLOADS && (chosen.isNotEmpty() || hiddenOpen)) {
        if (chosen.isNotEmpty()) viewModel.choose(emptySet()) else viewModel.openHidden(false)
    }

    AmazeBackground {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentColor = LocalAmazePalette.current.textPrimary,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    AmazeSnackbar(data)
                }
            },
            bottomBar = {
                AmazeBottomBar(
                    selected = activeTab,
                    onSelect = { tabKey = it.key },
                    activeCount = activeCount,
                    proxyCount = proxyScan.found.size,
                    updateReady = update.available != null
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .statusBarsPadding()
                    .graphicsLayer {
                        alpha = arrived.value
                        translationY = (1f - arrived.value) * 10.dp.toPx()
                    }
            ) {
                // Each part of the app comes back the way it was left.
                kept.SaveableStateProvider(activeTab.key) { when (activeTab) {
                    AmazeTab.DOWNLOADS -> DownloadsScreen(
                        downloads = downloads.filter { it.hidden == hiddenOpen },
                        hiddenOpen = hiddenOpen,
                        onCloseHidden = { viewModel.openHidden(false) },
                        settings = settings,
                        onPause = viewModel::pause,
                        onResume = viewModel::start,
                        onCancel = viewModel::cancel,
                        onRemove = { viewModel.forget(setOf(it)) },
                        onOpen = { viewModel.openDownload(it) },
                        onShare = viewModel::shareDownload,
                        actions = viewModel.actions,
                        onPauseAll = viewModel::pauseAll,
                        onResumeAll = viewModel::resumeAll,
                        onNewDownload = { showSheet = true },
                        onBrowse = { tabKey = AmazeTab.BROWSER.key },
                        onSort = { viewModel.updateSettings(settings.copy(listSort = it.key)) },
                        onForgetFinished = viewModel::forgetFinished,
                        chosen = chosen,
                        onChoose = viewModel::choose,
                        several = remember(viewModel) {
                            SeveralActions(viewModel::startAll, viewModel::pauseAll, viewModel::shareAll, viewModel::forget, viewModel::deleteAll)
                        }
                    )
                    AmazeTab.BROWSER -> BrowserScreen(
                        browser = viewModel.browser,
                        settings = settings,
                        downloads = viewModel.downloads,
                        onSettingsChange = viewModel::updateSettings,
                        onDownload = viewModel::enqueue,
                        onSite = viewModel::askPage,
                        onFiles = viewModel::enqueueFiles,
                        onShowDownloads = { tabKey = AmazeTab.DOWNLOADS.key }
                    )
                    AmazeTab.PROXIES -> ProxiesScreen(
                        settings = settings,
                        scan = proxyScan,
                        onScan = viewModel::scanProxyPool,
                        onUseProxies = { viewModel.updateSettings(settings.copy(useProxies = true)) }
                    )
                    AmazeTab.SETTINGS -> SettingsScreen(
                        settings = settings,
                        onSettingsChange = viewModel::updateSettings,
                        logSize = logSize,
                        onShareLog = viewModel::shareLog,
                        onClearLog = viewModel::clearLog,
                        update = update,
                        onCheckUpdate = viewModel::checkForUpdate,
                        onShowUpdate = viewModel::showUpdate,
                        onFolder = viewModel::chooseFolder,
                        onHidden = { unlocked ->
                            if (unlocked) {
                                viewModel.openHidden(true)
                                tabKey = AmazeTab.DOWNLOADS.key
                            } else {
                                viewModel.message("Set a screen lock on your phone first. It protects your hidden downloads.")
                            }
                        },
                        onSaveBackup = viewModel::saveBackup,
                        onRestoreBackup = viewModel::restoreBackup,
                        boostText = boostText
                    )
                } }
            }
        }
    }

    if (update.available != null && !update.postponed) {
        UpdateDialog(update, activeCount > 0, viewModel::installUpdate, viewModel::postponeUpdate)
    }

    // Android only lets an app read the clipboard while its window has the focus.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused) viewModel.lookAtClipboard() }
    copied?.let { link ->
        val palette = LocalAmazePalette.current
        AmazeDialog(
            onDismissRequest = viewModel::forgetCopied,
            title = { Text("Download the copied link?") },
            text = {
                Text(
                    text = link,
                    style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                TextButton({
                    viewModel.forgetCopied()
                    viewModel.enqueueAll(link, 0L)
                }) { Text("Download", color = palette.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(viewModel::forgetCopied) { Text("No", color = palette.textSecondary) }
            }
        )
    }

    siteLink?.let { link ->
        SiteSheet(
            label = link.site.label,
            progress = link.site.progress,
            load = { viewModel.load(link) },
            onDownload = { viewModel.download(link, it) },
            onBrowse = {
                viewModel.closeSite()
                viewModel.browser.newTab(it)
                tabKey = AmazeTab.BROWSER.key
                showSheet = false
            },
            onClose = viewModel::closeSite
        )
    }

    val closeSheet = {
        showSheet = false
        viewModel.closeDraft()
    }
    if (showSheet || draft != null) {
        NewDownloadSheet(
            settings = settings,
            start = draft.orEmpty(),
            onDismiss = closeSheet,
            linksIn = viewModel::linksIn,
            onSubmit = { text, startAt, useProxies ->
                if (viewModel.enqueueAll(text, startAt, useProxies)) {
                    closeSheet()
                    tabKey = AmazeTab.DOWNLOADS.key
                }
            }
        )
    }
}

/** Flat bottom navigation: all four labels stay visible, the selected tab has a tinted fill and bold label. */
@Composable
private fun AmazeBottomBar(
    selected: AmazeTab,
    onSelect: (AmazeTab) -> Unit,
    activeCount: Int,
    proxyCount: Int,
    updateReady: Boolean
) {
    val palette = LocalAmazePalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.navBackground)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            AmazeTab.entries.forEach { tab ->
                val isSelected = tab == selected
                val source = remember { MutableInteractionSource() }
                val badge: NavBadge? = when {
                    tab == AmazeTab.DOWNLOADS && activeCount > 0 -> NavBadge(
                        text = if (activeCount > 99) "99+" else activeCount.toString(),
                        background = palette.accent,
                        foreground = palette.onAccent,
                        description = "$activeCount active download${if (activeCount == 1) "" else "s"}"
                    )
                    tab == AmazeTab.PROXIES && proxyCount > 0 -> NavBadge(
                        text = if (proxyCount > 99) "99+" else proxyCount.toString(),
                        background = palette.download,
                        foreground = if (palette.isDark) Color(0xFF041A26) else Color.White,
                        description = "$proxyCount validated prox${if (proxyCount == 1) "y" else "ies"}"
                    )
                    tab == AmazeTab.SETTINGS && updateReady -> NavBadge(
                        text = "New",
                        background = palette.accent,
                        foreground = palette.onAccent,
                        description = "Update available"
                    )
                    else -> null
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(if (isSelected) palette.accent.copy(alpha = 0.10f) else Color.Transparent)
                        .selectable(
                            selected = isSelected,
                            interactionSource = source,
                            indication = LocalIndication.current,
                            role = Role.Tab,
                            onClick = { onSelect(tab) }
                        )
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = badge?.description,
                            tint = if (isSelected) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        if (badge != null) {
                            NavBadgePill(
                                badge = badge,
                                ringColor = palette.navBackground,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 10.dp, y = (-6).dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (isSelected) palette.accent else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Text badge for the bottom bar so counts and updates never rely on a coloured dot alone. */
private data class NavBadge(
    val text: String,
    val background: Color,
    val foreground: Color,
    val description: String
)

@Composable
private fun NavBadgePill(
    badge: NavBadge,
    ringColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(badge.background)
            .border(1.5.dp, ringColor, CircleShape)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = badge.text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.sp
            ),
            color = badge.foreground,
            maxLines = 1
        )
    }
}

@Composable
private fun AmazeSnackbar(data: SnackbarData) {
    val palette = LocalAmazePalette.current
    val scope = rememberCoroutineScope()
    val aside = remember(data) { Animatable(0f) }
    var width by remember { mutableIntStateOf(1) }
    Surface(
        modifier = Modifier
            .onSizeChanged { width = it.width }
            // Swiped away, it goes without doing what its button offers.
            .draggable(
                state = rememberDraggableState { by -> scope.launch { aside.snapTo(aside.value + by) } },
                orientation = Orientation.Horizontal,
                onDragStopped = { speed ->
                    if (abs(aside.value) > width * 0.3f || abs(speed) > width * 1.5f && speed * aside.value > 0f) {
                        aside.animateTo(if (aside.value > 0f) width.toFloat() else -width.toFloat(), tween(Motion.EXIT, easing = Motion.EaseOut))
                        data.dismiss()
                    } else {
                        aside.animateTo(0f, tween(Motion.FAST, easing = Motion.EaseOut))
                    }
                }
            )
            .graphicsLayer {
                translationX = aside.value
                alpha = 1f - (abs(aside.value) / size.width).coerceIn(0f, 1f)
            }
            .semantics { dismiss { data.dismiss(); true } }
            .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        shape = RoundedCornerShape(Radius.md),
        color = palette.surface,
        contentColor = palette.textPrimary,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, palette.border)
    ) {
        Row(
            modifier = Modifier.padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.xs, bottom = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
            )
            Spacer(Modifier.width(Spacing.md))
            Text(
                text = data.visuals.message,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f).padding(vertical = Spacing.md),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val actionLabel = data.visuals.actionLabel
            if (actionLabel != null) {
                Spacer(Modifier.width(Spacing.sm))
                Box(
                    modifier = Modifier
                        .heightIn(min = Spacing.touch)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(role = Role.Button, onClick = data::performAction)
                        .padding(horizontal = Spacing.md),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.accent,
                        maxLines = 1
                    )
                }
            } else {
                Spacer(Modifier.width(Spacing.md))
            }
        }
    }
}
