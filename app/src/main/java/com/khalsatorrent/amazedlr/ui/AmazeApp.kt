package com.khalsatorrent.amazedlr.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.ui.components.AuroraBackground
import com.khalsatorrent.amazedlr.ui.browser.BrowserScreen
import com.khalsatorrent.amazedlr.ui.screens.DownloadsScreen
import com.khalsatorrent.amazedlr.ui.screens.ProxiesScreen
import com.khalsatorrent.amazedlr.ui.screens.SettingsScreen
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle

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
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.openHidden(false) }

    var tabKey by rememberSaveable { mutableStateOf(AmazeTab.DOWNLOADS.key) }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val activeTab = AmazeTab.entries.firstOrNull { it.key == tabKey } ?: AmazeTab.DOWNLOADS
    val activeCount = downloads.count { it.status.isActive }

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
        viewModel.messages.collect { message ->
            if (message.startsWith("Download added") ||
                message.startsWith("Shared link added") ||
                message.startsWith("Opened link added")
            ) {
                tabKey = AmazeTab.DOWNLOADS.key
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message,
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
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

    AuroraBackground {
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
            ) {
                when (activeTab) {
                    AmazeTab.DOWNLOADS -> DownloadsScreen(
                        downloads = downloads.filter { it.hidden == hiddenOpen },
                        hiddenOpen = hiddenOpen,
                        onCloseHidden = { viewModel.openHidden(false) },
                        settings = settings,
                        proxyScan = proxyScan,
                        onPause = viewModel::pause,
                        onResume = viewModel::start,
                        onCancel = viewModel::cancel,
                        onRemove = viewModel::removeRecord,
                        onOpen = { viewModel.openDownload(it) },
                        onShare = viewModel::shareDownload,
                        actions = viewModel.actions,
                        onPauseAll = viewModel::pauseAll,
                        onResumeAll = viewModel::resumeAll,
                        onNewDownload = { showSheet = true },
                        onOpenProxies = { tabKey = AmazeTab.PROXIES.key }
                    )
                    AmazeTab.BROWSER -> BrowserScreen(
                        browser = viewModel.browser,
                        settings = settings,
                        onSettingsChange = viewModel::updateSettings,
                        onDownload = viewModel::enqueue,
                        onSite = viewModel::askPage,
                        onFiles = viewModel::enqueueFiles
                    )
                    AmazeTab.PROXIES -> ProxiesScreen(
                        settings = settings,
                        scan = proxyScan,
                        onScan = viewModel::scanProxyPool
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
                }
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
        AlertDialog(
            onDismissRequest = viewModel::forgetCopied,
            title = { Text("Download the copied link?") },
            text = { Text(link, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton({
                    viewModel.forgetCopied()
                    viewModel.enqueueAll(link, 0L)
                }) { Text("Download") }
            },
            dismissButton = { TextButton(viewModel::forgetCopied) { Text("No") } },
            containerColor = LocalAmazePalette.current.cardBottom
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

    if (showSheet) {
        NewDownloadSheet(
            settings = settings,
            onDismiss = { showSheet = false },
            linksIn = viewModel::linksIn,
            onSubmit = { text, startAt, useProxies ->
                if (viewModel.enqueueAll(text, startAt, useProxies)) {
                    showSheet = false
                    tabKey = AmazeTab.DOWNLOADS.key
                }
            }
        )
    }
}

@Composable
private fun AmazeBottomBar(
    selected: AmazeTab,
    onSelect: (AmazeTab) -> Unit,
    activeCount: Int,
    proxyCount: Int,
    updateReady: Boolean
) {
    val palette = LocalAmazePalette.current
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp, top = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(palette.navBackground)
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(listOf(palette.navBorder, palette.cardBorderBottom)),
                    shape = shape
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AmazeTab.entries.forEach { tab ->
                val isSelected = tab == selected
                Row(
                    modifier = Modifier
                        .weight(if (isSelected) 1.9f else 1f)
                        .clip(RoundedCornerShape(20.dp))
                        .then(
                            if (isSelected) {
                                Modifier.background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            palette.accentMint.copy(alpha = 0.17f),
                                            palette.accentCyan.copy(alpha = 0.09f)
                                        )
                                    )
                                )
                            } else {
                                Modifier
                            }
                        )
                        .clickable { onSelect(tab) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (isSelected) palette.accentMint else palette.textTertiary,
                            modifier = Modifier.size(21.dp)
                        )
                        if (tab == AmazeTab.DOWNLOADS && activeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 8.dp, y = (-6).dp)
                                    .size(15.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentMint),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = activeCount.coerceAtMost(9).toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.sp
                                    ).merge(TnumStyle),
                                    color = palette.onAccent,
                                    maxLines = 1
                                )
                            }
                        } else if ((tab == AmazeTab.PROXIES && proxyCount > 0) || (tab == AmazeTab.SETTINGS && updateReady)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 8.dp, y = (-5).dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentCyan)
                                    .border(1.5.dp, palette.navBackground, CircleShape)
                            )
                        }
                    }
                    // Four names do not fit next to their icons, so only the selected one shows.
                    if (isSelected) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun AmazeSnackbar(data: SnackbarData) {
    val palette = LocalAmazePalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.cardTop,
        contentColor = palette.textPrimary,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, palette.cardBorderTop)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(palette.accentMint)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = data.visuals.message,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val actionLabel = data.visuals.actionLabel
            if (actionLabel != null) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = palette.accentMint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { data.performAction() }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}
