package com.khalsatorrent.amazedlr.ui.screens

import android.app.Activity
import android.app.KeyguardManager
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.BoostLimit
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.Links
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.core.SettingsSearch
import com.khalsatorrent.amazedlr.core.SettingsSection
import com.khalsatorrent.amazedlr.sites.YtDlp
import com.khalsatorrent.amazedlr.ui.components.AmazeCard
import com.khalsatorrent.amazedlr.ui.components.AmazeDialog
import com.khalsatorrent.amazedlr.ui.components.BrandMark
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.PillSelector
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.components.amazeSwitchColors
import com.khalsatorrent.amazedlr.ui.components.amazeTextFieldColors
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import com.khalsatorrent.amazedlr.update.UpdateState
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    logSize: Long,
    onShareLog: () -> Unit,
    onClearLog: () -> Unit,
    update: UpdateState,
    onCheckUpdate: () -> Unit,
    onShowUpdate: () -> Unit,
    onFolder: (Uri) -> Unit,
    /** Called with true after unlocking, with false when the phone has no screen lock. */
    onHidden: (Boolean) -> Unit,
    onSaveBackup: (Uri) -> Unit,
    onRestoreBackup: (Uri) -> Unit,
    /** What Boost is doing and how much it has used. */
    boostText: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    val uriHandler = LocalUriHandler.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(onFolder) }
    val context = LocalContext.current
    val unlock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) onHidden(true) }
    val backupSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(onSaveBackup) }
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onRestoreBackup) }
    val openUrl: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }

    var search by rememberSaveable { mutableStateOf("") }
    var confirmReset by rememberSaveable { mutableStateOf(false) }

    val visible = SettingsSearch.visibleSections(search, settings.useProxies)
    val showConnections = SettingsSection.CONNECTIONS in visible
    val showGate = SettingsSection.SPEED_GATE in visible
    val showScan = SettingsSection.SCAN_DEPTH in visible
    val showBehavior = SettingsSection.LANE_BEHAVIOR in visible
    val showBoost = SettingsSection.BOOST in visible
    val showHours = SettingsSection.DOWNLOAD_HOURS in visible
    val showAppearance = SettingsSection.APPEARANCE in visible
    val showDownloads = SettingsSection.CONCURRENT_DOWNLOADS in visible
    val showSaving = SettingsSection.SAVING_AND_LINKS in visible
    val showHidden = SettingsSection.HIDDEN_DOWNLOADS in visible
    val showBackup = SettingsSection.BACKUP in visible
    val showLog = SettingsSection.LOG in visible
    val showAbout = SettingsSection.ABOUT in visible

    val showLanesGroup = showConnections || showGate || showScan || showBehavior
    val showNetworkGroup = showBoost || showHours
    val showDownloadsGroup = showDownloads || showSaving
    val showPrivacyGroup = showHidden || showBackup || showLog
    val anythingVisible = visible.isNotEmpty()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.lg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.md, bottom = Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = "Lanes, Boost, downloads and looks",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
            BrandMark(size = 40.dp)
        }

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Spacing.md),
            placeholder = { Text("Search settings", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
            },
            trailingIcon = if (search.isNotEmpty()) {
                {
                    IconButton(onClick = { search = "" }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(Radius.md),
            colors = amazeTextFieldColors()
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            if (!anythingVisible) {
                item(key = "no-matches") {
                    AmazeCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No settings match",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = if (!settings.useProxies) {
                                "Nothing matches \"$search\". Proxy settings stay hidden while Use proxies is off."
                            } else {
                                "Nothing matches \"$search\". Try a word like Boost, unlimited, proxy, theme or backup."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Spacer(Modifier.height(Spacing.md))
                        SecondaryButton(
                            text = "Clear search",
                            onClick = { search = "" },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (showLanesGroup) {
                item(key = "group-lanes") { GroupHeader("Lanes and proxies") }
            }

            if (showConnections) item(key = "lanes") {
                SettingsCard(title = "Parallel lanes", icon = Icons.Rounded.Tune, tint = palette.accent) {
                    Text(
                        text = "How many a download starts with. More direct ones open by themselves, up to 32, while each adds speed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Starting lanes",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        ValueBubble("${settings.connections} lanes", palette.accent)
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    LanePreview(count = settings.connections, useProxies = settings.useProxies, palette = palette)
                    Spacer(Modifier.height(Spacing.xs))
                    Slider(
                        value = settings.connections.toFloat(),
                        onValueChange = { raw ->
                            val value = raw.roundToInt().coerceIn(8, 16)
                            if (value != settings.connections) onSettingsChange(settings.copy(connections = value))
                        },
                        valueRange = 8f..16f,
                        steps = 7,
                        colors = sliderColors(palette)
                    )
                    ScaleLabels("8 lanes", "12", "16 lanes")
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = if (settings.useProxies) "Up to ${settings.connections - 1} of them use a proxy when it is faster than a direct connection. More lanes help most with servers that limit each address." else "All of them are direct.",
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                        color = palette.textTertiary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    DividerLine(palette)
                    Spacer(Modifier.height(Spacing.sm))
                    ToggleRow(
                        title = "Use proxies",
                        subtitle = "Off downloads with direct connections only. You can also choose this for each download.",
                        checked = settings.useProxies,
                        onChange = { onSettingsChange(settings.copy(useProxies = it)) }
                    )
                }
            }

            if (showGate) item(key = "gate") {
                SettingsCard(title = "Proxy speed gate", icon = Icons.Rounded.Speed, tint = palette.download) {
                    Text(
                        text = "A proxy only earns a lane if it returns a valid HTTP 206 Range response and sustains this speed for 256 KiB against the real file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Minimum proxy throughput",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        ValueBubble("≥ ${Format.formatMbps(settings.minProxySpeedMbps)}", palette.download)
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    Slider(
                        value = settings.minProxySpeedMbps.toFloat(),
                        onValueChange = { raw ->
                            val value = ProxyGate.sanitize(raw.toDouble())
                            if (value != settings.minProxySpeedMbps) onSettingsChange(settings.copy(minProxySpeedMbps = value))
                        },
                        valueRange = ProxyGate.MIN_MBPS.toFloat()..ProxyGate.MAX_MBPS.toFloat(),
                        steps = 18,
                        colors = sliderColors(palette)
                    )
                    ScaleLabels("500 Kbps", "5.0 Mbps", "10 Mbps")
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "Default is 1.0 Mbps. The 500 Kbps floor is an explicit opt-in if 1 Mbps yields too few free proxies — the app never lowers the gate on its own, and proxies below ${Format.formatMbps(settings.minProxySpeedMbps)} are never used.",
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                        color = palette.textTertiary
                    )
                }
            }

            if (showScan) item(key = "scan") {
                SettingsCard(title = "Candidates per scan", icon = Icons.Rounded.CloudQueue, tint = palette.warning) {
                    Text(
                        text = "Up to ${settings.scanLimit} entries from Proxifly and IPLocate are tried, 100 at a time. Scanning stops as soon as there are three good proxies for each proxy lane, and never takes longer than 45 seconds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Scan depth",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        ValueBubble("${settings.scanLimit}", palette.warning)
                    }
                    Spacer(Modifier.height(Spacing.xs))
                    Slider(
                        value = settings.scanLimit.toFloat(),
                        onValueChange = { raw ->
                            val value = ((raw / 100f).roundToInt() * 100).coerceIn(ProxyGate.MIN_SCAN_LIMIT, ProxyGate.MAX_SCAN_LIMIT)
                            if (value != settings.scanLimit) onSettingsChange(settings.copy(scanLimit = value))
                        },
                        valueRange = ProxyGate.MIN_SCAN_LIMIT.toFloat()..ProxyGate.MAX_SCAN_LIMIT.toFloat(),
                        steps = 28,
                        colors = sliderColors(palette)
                    )
                    ScaleLabels("100", "1,550", "3,000")
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "This is only an upper limit. Most scans stop well before it; a higher limit helps on days when few free proxies work.",
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                        color = palette.textTertiary
                    )
                }
            }

            if (showBehavior) item(key = "behavior") {
                SettingsCard(title = "Lane behavior", icon = Icons.Rounded.Shield, tint = palette.violet) {
                    ToggleRow(
                        title = "Direct fallback lanes",
                        subtitle = "Lanes without a proxy download directly, and more direct lanes open while they add speed. Off uses one direct lane and proxies only.",
                        checked = settings.directFallback,
                        onChange = { onSettingsChange(settings.copy(directFallback = it)) }
                    )
                    if (!settings.directFallback) {
                        Spacer(Modifier.height(Spacing.sm))
                        Callout(
                            text = "Proxies-only mode: with fallback off, a download runs on lane 1 plus only the proxies that pass. If none pass and you still expect ${settings.connections} lanes, expect fewer lanes.",
                            color = palette.warning
                        )
                    }
                }
            }

            if (showNetworkGroup) {
                item(key = "group-network") { GroupHeader("Network and Boost") }
            }

            if (showBoost) item(key = "boost") {
                SettingsCard(title = "Boost", icon = Icons.Rounded.Bolt, tint = palette.accent) {
                    ToggleRow(
                        title = "Wi-Fi and mobile data together",
                        subtitle = if (BoostLimit.isUnlimited(settings.boostLimitMb)) {
                            "Mobile data adds to Wi-Fi for more speed and has no cap. Boost still pauses while roaming, on a VPN, and with Data Saver or battery saver on. It uses mobile data and battery."
                        } else {
                            "Mobile data adds to Wi-Fi for more speed. Boost stops at your limit, while roaming, on a VPN and with Data Saver on. It uses mobile data and battery."
                        },
                        checked = settings.boost,
                        onChange = { onSettingsChange(settings.copy(boost = it)) }
                    )
                    if (settings.boost) {
                        Spacer(Modifier.height(Spacing.md))
                        DividerLine(palette)
                        Spacer(Modifier.height(Spacing.md))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Mobile data limit",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = if (BoostLimit.isUnlimited(settings.boostLimitMb)) {
                                        "Mobile data has no cap while Boost is on."
                                    } else {
                                        "Boost uses mobile data only up to this cap."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            Spacer(Modifier.width(Spacing.sm))
                            ValueBubble(BoostLimit.label(settings.boostLimitMb), palette.accent)
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        PillRow(
                            values = BoostLimit.options,
                            selected = settings.boostLimitMb,
                            label = BoostLimit::label,
                            onSelect = { onSettingsChange(settings.copy(boostLimitMb = it)) }
                        )
                        if (!BoostLimit.isUnlimited(settings.boostLimitMb)) {
                            Spacer(Modifier.height(Spacing.md))
                            Text(
                                text = "Limit resets",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary
                            )
                            Spacer(Modifier.height(Spacing.xs))
                            PillSelector(
                                options = listOf("day" to "Every day", "month" to "Every month"),
                                selectedKey = if (settings.boostMonthly) "month" else "day",
                                onSelect = { key -> onSettingsChange(settings.copy(boostMonthly = key == "month")) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = BoostLimit.note(settings.boostLimitMb, settings.boostMonthly),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        val statusLines = boostText.trim().lines().filter { it.isNotBlank() }
                        if (statusLines.isNotEmpty()) {
                            Spacer(Modifier.height(Spacing.md))
                            BoostStatusPanel(lines = statusLines, palette = palette)
                        }
                    }
                }
            }

            if (showHours) item(key = "hours") {
                SettingsCard(title = "When downloads run", icon = Icons.Rounded.Wifi, tint = palette.violet) {
                    ToggleRow(
                        title = "Wi-Fi only",
                        subtitle = "New downloads and resumes wait until Wi-Fi or Ethernet is connected. While waiting, the download shows a Waiting pill instead of using mobile data.",
                        checked = settings.wifiOnly,
                        onChange = { onSettingsChange(settings.copy(wifiOnly = it)) }
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    ToggleRow(
                        title = "Only while charging",
                        subtitle = "Downloads wait until the phone is plugged in, and stop when it is not.",
                        checked = settings.onlyCharging,
                        onChange = { onSettingsChange(settings.copy(onlyCharging = it)) }
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    ToggleRow(
                        title = "Download hours",
                        subtitle = if (settings.onlyHours) "Downloads run from ${clock(settings.hoursFrom)} to ${clock(settings.hoursUntil)}." else "Downloads only run at the time of day you choose, such as at night.",
                        checked = settings.onlyHours,
                        onChange = { onSettingsChange(settings.copy(onlyHours = it)) }
                    )
                    if (settings.onlyHours) {
                        Spacer(Modifier.height(Spacing.sm))
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            SecondaryButton(
                                text = "From ${clock(settings.hoursFrom)}",
                                onClick = { pickMinute(context, settings.hoursFrom) { onSettingsChange(settings.copy(hoursFrom = it)) } },
                                modifier = Modifier.weight(1f),
                                horizontalPadding = Spacing.md
                            )
                            SecondaryButton(
                                text = "Until ${clock(settings.hoursUntil)}",
                                onClick = { pickMinute(context, settings.hoursUntil) { onSettingsChange(settings.copy(hoursUntil = it)) } },
                                modifier = Modifier.weight(1f),
                                horizontalPadding = Spacing.md
                            )
                        }
                    }
                }
            }

            if (showDownloadsGroup) {
                item(key = "group-downloads") { GroupHeader("Downloads") }
            }

            if (showDownloads) item(key = "downloads") {
                SettingsCard(title = "At the same time", icon = Icons.Rounded.FolderOpen, tint = palette.accent) {
                    Text("How many downloads run together", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                    Spacer(Modifier.height(Spacing.sm))
                    PillRow(listOf(1, 2, 3, 5, 10), settings.maxActive, { it.toString() }) { onSettingsChange(settings.copy(maxActive = it)) }
                    Spacer(Modifier.height(Spacing.xs))
                    Text("More downloads wait in line and start by themselves.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(Spacing.md))
                    DividerLine(palette)
                    Spacer(Modifier.height(Spacing.md))
                    Text("Speed limit for all downloads", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                    Spacer(Modifier.height(Spacing.sm))
                    PillRow(listOf(0, 256, 512, 1024, 2048, 5120, 10240), settings.speedLimitKb, {
                        if (it == 0) "No limit" else if (it < 1024) "$it KB/s" else "${it / 1024} MB/s"
                    }) { onSettingsChange(settings.copy(speedLimitKb = it)) }
                    Spacer(Modifier.height(Spacing.xs))
                    Text("Applies to all downloads together.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(Spacing.md))
                    DividerLine(palette)
                    Spacer(Modifier.height(Spacing.sm))
                    ToggleRow(
                        title = "Try again automatically",
                        subtitle = "After an error, up to four more attempts over about 15 minutes, and as soon as the network is back.",
                        checked = settings.autoRetry,
                        onChange = { onSettingsChange(settings.copy(autoRetry = it)) }
                    )
                }
            }

            if (showSaving) item(key = "saving") {
                SettingsCard(title = "Saving and links", icon = Icons.Rounded.ContentCopy, tint = palette.download) {
                    Text("Save to", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                    Spacer(Modifier.height(2.dp))
                    Text(folderName(settings.folder), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(Spacing.sm))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SecondaryButton(
                            text = "Choose folder",
                            onClick = { runCatching { folderPicker.launch(null) } },
                            horizontalPadding = Spacing.md
                        )
                        if (settings.folder != null) {
                            SecondaryButton(
                                text = "Use Downloads",
                                onClick = { onSettingsChange(settings.copy(folder = null)) },
                                horizontalPadding = Spacing.md
                            )
                        }
                    }
                    Spacer(Modifier.height(Spacing.md))
                    DividerLine(palette)
                    Spacer(Modifier.height(Spacing.sm))
                    ToggleRow(
                        title = "Offer copied links",
                        subtitle = "When you copy a link to a file and open the app, it asks whether to download it.",
                        checked = settings.watchClipboard,
                        onChange = { onSettingsChange(settings.copy(watchClipboard = it)) }
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    ToggleRow(
                        title = "Sort into folders",
                        subtitle = "Videos, music, pictures, documents, archives and apps each get their own folder.",
                        checked = settings.sortFolders,
                        onChange = { onSettingsChange(settings.copy(sortFolders = it)) }
                    )
                }
            }

            if (showAppearance) {
                item(key = "group-appearance") { GroupHeader("Appearance") }
                item(key = "appearance") {
                    SettingsCard(title = "Theme", icon = Icons.Rounded.Tune, tint = palette.download) {
                        Text(
                            text = "Dark is a quiet near-black theme. Light keeps the same accent colours on a brighter canvas; System follows your device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Spacer(Modifier.height(Spacing.md))
                        PillSelector(
                            options = listOf("dark" to "Dark", "light" to "Light", "system" to "System"),
                            selectedKey = settings.themeMode,
                            onSelect = { mode -> onSettingsChange(settings.copy(themeMode = mode)) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (showPrivacyGroup) {
                item(key = "group-privacy") { GroupHeader("Privacy and data") }
            }

            if (showHidden) item(key = "hidden") {
                SettingsCard(title = "Hidden downloads", icon = Icons.Rounded.Lock, tint = palette.violet) {
                    Text(
                        text = "Hide a finished download from its menu. It moves into the app, where galleries and file managers do not see it, and opens with your screen lock. If you delete the app, hidden files are deleted too.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    SecondaryButton(
                        text = "Open hidden downloads",
                        onClick = {
                            @Suppress("DEPRECATION")
                            val ask = context.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Hidden downloads", null)
                            if (ask == null) onHidden(false) else runCatching { unlock.launch(ask) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (showBackup) item(key = "backup") {
                SettingsCard(title = "Backup", icon = Icons.Rounded.Shield, tint = palette.violet) {
                    Text(
                        text = "Settings, bookmarks, history and the download list go into one file. Logins and the downloaded files are not in it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SecondaryButton(
                            text = "Save backup",
                            onClick = { runCatching { backupSaver.launch("AmazeDLR backup.json") } },
                            modifier = Modifier.weight(1f),
                            horizontalPadding = Spacing.md
                        )
                        SecondaryButton(
                            text = "Restore",
                            onClick = { runCatching { backupPicker.launch(arrayOf("application/json", "application/octet-stream", "text/*")) } },
                            modifier = Modifier.weight(1f),
                            horizontalPadding = Spacing.md
                        )
                    }
                }
            }

            if (showLog) item(key = "log") {
                SettingsCard(title = "Log", icon = Icons.Rounded.Code, tint = palette.download) {
                    ToggleRow(
                        title = "Keep a log",
                        subtitle = "Records what every search and lane did, and why proxies failed. It stays on this phone unless you share it. It contains site names and proxy addresses, but no full links or file names.",
                        checked = settings.logging,
                        onChange = { onSettingsChange(settings.copy(logging = it)) }
                    )
                    Spacer(Modifier.height(Spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SecondaryButton(
                            text = "Share log",
                            onClick = onShareLog,
                            enabled = logSize > 0L,
                            contentColor = palette.download,
                            horizontalPadding = Spacing.md
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        SecondaryButton(
                            text = "Clear",
                            onClick = onClearLog,
                            enabled = logSize > 0L,
                            horizontalPadding = Spacing.md
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = if (logSize > 0L) Format.formatBytes(logSize) else "Empty",
                            style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                            color = palette.textTertiary
                        )
                    }
                }
            }

            if (showAbout) {
                item(key = "group-about") { GroupHeader("About") }
                item(key = "about") {
                    SettingsCard(title = null, icon = null, tint = palette.accent) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BrandMark(size = 44.dp)
                            Spacer(Modifier.width(Spacing.md))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Amaze DLR",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "Version ${BuildConfig.VERSION_NAME} · GPL-3.0 License",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            Spacer(Modifier.width(Spacing.sm))
                            StatusPill("8–16 lanes", palette.accent)
                        }
                        Spacer(Modifier.height(Spacing.md))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val found = update.available
                            SecondaryButton(
                                text = if (found != null) "Update to ${found.version}" else "Check for updates",
                                onClick = if (found != null) onShowUpdate else onCheckUpdate,
                                enabled = !update.checking,
                                contentColor = palette.accent,
                                horizontalPadding = Spacing.md
                            )
                            Spacer(Modifier.width(Spacing.md))
                            Text(
                                text = when {
                                    update.checking -> "Checking…"
                                    update.error != null && found == null -> update.error
                                    found != null -> "A new version is available"
                                    update.checkedAt > 0L -> "Up to date"
                                    else -> ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (update.error != null && found == null) palette.danger else palette.textSecondary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        ToggleRow(
                            title = "Look for updates",
                            subtitle = "Asks GitHub for a new version when the app starts, at most twice a day. Nothing is installed without your OK.",
                            checked = settings.checkUpdates,
                            onChange = { onSettingsChange(settings.copy(checkUpdates = it)) }
                        )
                        Spacer(Modifier.height(Spacing.md))
                        DividerLine(palette)
                        Spacer(Modifier.height(Spacing.md))
                        InfoRow(
                            icon = Icons.Rounded.FolderOpen,
                            title = "Parts written straight to the final file",
                            subtitle = "On Android 10+ files land in Downloads/AmazeDLR through MediaStore while pending. On Android 8–9 they use app-specific Downloads. No temp copies, no merge step.",
                            tint = palette.accent
                        )
                        Spacer(Modifier.height(Spacing.md))
                        val reader by YtDlp.version.collectAsStateWithLifecycle()
                        InfoRow(
                            icon = Icons.Rounded.OndemandVideo,
                            title = "Video reader: yt-dlp" + reader?.let { " $it" }.orEmpty(),
                            subtitle = "Finds the videos on Instagram, X, TikTok, Facebook and many other sites. While you use it, it gets its newest version from GitHub once a day (3 MB).",
                            tint = palette.warning
                        )
                        Spacer(Modifier.height(Spacing.md))
                        InfoRow(
                            icon = Icons.Rounded.CloudQueue,
                            title = "Free proxies by Proxifly + IPLocate",
                            subtitle = "HTTP, SOCKS5 and SOCKS4 feeds come live from proxifly/free-proxy-list and iplocate/free-proxy-list; nothing is bundled with the app.",
                            tint = palette.download
                        )
                        Spacer(Modifier.height(Spacing.md))
                        InfoRow(
                            icon = Icons.Rounded.Speed,
                            title = "Built for real networks",
                            subtitle = "Dead proxies fall back to direct mid-download, interrupted parts are tracked per chunk, and pause or process restarts resume from the chunks already on disk.",
                            tint = palette.violet
                        )
                        Spacer(Modifier.height(Spacing.lg))
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            SecondaryButton(
                                text = "Proxifly list",
                                onClick = { openUrl(Links.PROXIFLY_SOURCE) },
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                modifier = Modifier.weight(1f),
                                horizontalPadding = Spacing.sm
                            )
                            SecondaryButton(
                                text = "IPLocate list",
                                onClick = { openUrl(Links.IPLOCATE_SOURCE) },
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                modifier = Modifier.weight(1f),
                                horizontalPadding = Spacing.sm
                            )
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        SecondaryButton(
                            text = "Project repo",
                            onClick = { openUrl(Links.PROJECT_REPO) },
                            icon = Icons.Rounded.Code,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Spacing.touch)
                                .clip(RoundedCornerShape(Radius.md))
                                .clickable(role = Role.Button) { confirmReset = true }
                                .padding(vertical = Spacing.sm),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Reset all settings to defaults",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmReset) {
        AmazeDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset all settings?") },
            text = { Text("Every setting goes back to its default. Your downloads, bookmarks and files stay as they are.") },
            confirmButton = {
                TextButton({
                    confirmReset = false
                    onSettingsChange(AppSettings())
                }) { Text("Reset", color = palette.danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton({ confirmReset = false }) { Text("Keep my settings", color = palette.textSecondary) }
            }
        )
    }
}

@Composable
private fun GroupHeader(text: String) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xs, bottom = 2.dp, start = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
            color = palette.textTertiary
        )
        Spacer(Modifier.width(Spacing.sm))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(palette.border)
        )
    }
}

@Composable
private fun SettingsCard(
    title: String?,
    icon: ImageVector?,
    tint: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalAmazePalette.current
    AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(tint.copy(alpha = 0.14f))
                            .border(1.dp, tint.copy(alpha = 0.32f), RoundedCornerShape(Radius.sm)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Spacer(Modifier.width(Spacing.sm))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
            }
            Spacer(Modifier.height(Spacing.md))
        }
        content()
    }
}

@Composable
private fun DividerLine(palette: AmazePalette) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.border)
    )
}

@Composable
private fun Callout(text: String, color: Color) {
    val shape = RoundedCornerShape(Radius.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.32f), shape)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .width(3.dp)
                .height(16.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
            color = color
        )
    }
}

@Composable
private fun BoostStatusPanel(lines: List<String>, palette: AmazePalette) {
    val shape = RoundedCornerShape(Radius.md)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.inputBackground)
            .border(1.dp, palette.border, shape)
            .padding(Spacing.md)
    ) {
        Text(
            text = lines.first(),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = palette.textPrimary
        )
        if (lines.size > 1) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = lines.drop(1).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
    }
}

@Composable
private fun ValueBubble(text: String, color: Color) {
    val palette = LocalAmazePalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.sm))
            .background(color.copy(alpha = if (palette.isDark) 0.14f else 0.11f))
            .border(1.dp, color.copy(alpha = 0.34f), RoundedCornerShape(Radius.sm))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
            color = color,
            maxLines = 1
        )
    }
}

@Composable
private fun LanePreview(count: Int, useProxies: Boolean, palette: AmazePalette) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (count > 12) 2.dp else 3.dp)
        ) {
            for (index in 0 until count) {
                val color = if (index == 0 || !useProxies) palette.accent else palette.download
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(color)
                )
            }
        }
        Spacer(Modifier.height(Spacing.sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "Lane 1 direct",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = palette.textSecondary
            )
            Spacer(Modifier.weight(1f))
            if (useProxies) {
                Box(
                    modifier = Modifier
                        .width(8.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(palette.download)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "${count - 1} proxy-ready lanes",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = palette.textSecondary
                )
            } else {
                Text(
                    text = "All lanes direct",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = palette.textSecondary
                )
            }
        }
    }
}

@Composable
private fun ScaleLabels(start: String, middle: String, end: String) {
    val palette = LocalAmazePalette.current
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = start,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
            color = palette.textTertiary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = middle,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
            color = palette.textTertiary,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = end,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
            color = palette.textTertiary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Readable form of an address from Android's folder picker, such as "SD card/Films". */
private fun folderName(uri: String?): String {
    if (uri == null) return "Downloads/AmazeDLR"
    val id = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(uri)) }.getOrNull() ?: return "Another folder"
    val place = id.substringAfter(':', "")
    val volume = if (id.startsWith("primary:")) "Phone" else if (Regex("[0-9A-F]{4}-[0-9A-F]{4}:.*").matches(id)) "SD card" else return place.ifEmpty { "Another folder" }
    return if (place.isEmpty()) volume else "$volume/$place"
}

@Composable
private fun <T> PillRow(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        values.forEach { value -> FilterPill(label(value), value == selected, { onSelect(value) }) }
    }
}

private fun clock(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)

private fun pickMinute(context: Context, now: Int, onPicked: (Int) -> Unit) =
    TimePickerDialog(context, { _, hour, minute -> onPicked(hour * 60 + minute) }, now / 60, now % 60, DateFormat.is24HourFormat(context)).show()

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(Radius.md))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
        Spacer(Modifier.width(Spacing.md))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = amazeSwitchColors()
        )
    }
}

@Composable
private fun sliderColors(palette: AmazePalette) = SliderDefaults.colors(
    thumbColor = palette.accent,
    activeTrackColor = palette.accent,
    inactiveTrackColor = palette.track,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
    disabledThumbColor = palette.textTertiary,
    disabledActiveTrackColor = palette.track
)
