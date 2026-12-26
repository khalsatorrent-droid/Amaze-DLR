package com.khalsatorrent.amazedlr.ui.screens

import android.text.format.DateFormat
import android.content.Context
import android.app.TimePickerDialog
import android.app.Activity
import android.app.KeyguardManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.Links
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.sites.YtDlp
import com.khalsatorrent.amazedlr.ui.components.BrandMark
import com.khalsatorrent.amazedlr.ui.components.GlassCard
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.OutlinedActionButton
import com.khalsatorrent.amazedlr.ui.components.PillSelector
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.update.UpdateState
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = "Tune the lanes, proxy gate and look",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
            BrandMark(size = 40.dp)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            item(key = "lanes") {
                SettingsCard(kicker = "PARALLEL LANES", tint = palette.accentMint) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Connections per download",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "How many a download starts with. More direct ones open by themselves, up to 32, while each adds speed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        ValueBubble("${settings.connections} lanes", palette.accentMint)
                    }
                    Spacer(Modifier.height(14.dp))
                    LanePreview(count = settings.connections, palette = palette)
                    Spacer(Modifier.height(4.dp))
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
                    ScaleLabels("8 lanes", "12", "16 lanes", palette)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (settings.useProxies) "Up to ${settings.connections - 1} of them use a proxy when it is faster than a direct connection. More lanes help most with servers that limit each address." else "All of them are direct.",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp, lineHeight = 16.sp),
                        color = palette.textTertiary
                    )
                    Spacer(Modifier.height(12.dp))
                    ToggleRow(
                        title = "Use proxies",
                        subtitle = "Off downloads with direct connections only. You can also choose this for each download.",
                        checked = settings.useProxies,
                        onChange = { onSettingsChange(settings.copy(useProxies = it)) },
                        palette = palette
                    )
                }
            }

            if (settings.useProxies) item(key = "gate") {
                SettingsCard(kicker = "PROXY SPEED GATE", tint = palette.accentCyan) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Minimum proxy throughput",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "A proxy only earns a lane if it returns a valid HTTP 206 Range response and sustains this speed for 256 KiB against the real file.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        ValueBubble("≥ ${Format.formatMbps(settings.minProxySpeedMbps)}", palette.accentCyan)
                    }
                    Spacer(Modifier.height(8.dp))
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
                    ScaleLabels("500 Kbps", "5.0", "10 Mbps", palette)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Default is 1.0 Mbps. The 500 Kbps floor is an explicit opt-in if 1 Mbps yields too few free proxies — the app never lowers the gate on its own, and proxies below ${Format.formatMbps(settings.minProxySpeedMbps)} are never used.",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp, lineHeight = 16.sp),
                        color = palette.textTertiary
                    )
                }
            }

            if (settings.useProxies) item(key = "scan") {
                SettingsCard(kicker = "SCAN DEPTH", tint = palette.accentAmber) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Candidates per scan",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "Up to ${settings.scanLimit} entries from Proxifly and IPLocate are tried, 100 at a time. Scanning stops as soon as there are three good proxies for each proxy lane, and never takes longer than 45 seconds.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        ValueBubble("${settings.scanLimit}", palette.accentAmber)
                    }
                    Spacer(Modifier.height(8.dp))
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
                    ScaleLabels("100", "1,550", "3,000", palette)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "This is only an upper limit. Most scans stop well before it; a higher limit helps on days when few free proxies work.",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp, lineHeight = 16.sp),
                        color = palette.textTertiary
                    )
                }
            }

            item(key = "behavior") {
                SettingsCard(kicker = "LANE BEHAVIOR", tint = palette.accentViolet) {
                    if (settings.useProxies) {
                    ToggleRow(
                        title = "Direct fallback lanes",
                        subtitle = "Lanes without a proxy download directly, and more direct lanes open while they add speed. Off uses one direct lane and proxies only.",
                        checked = settings.directFallback,
                        onChange = { onSettingsChange(settings.copy(directFallback = it)) },
                        palette = palette
                    )
                    if (!settings.directFallback) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.accentAmber.copy(alpha = 0.10f))
                                .border(1.dp, palette.accentAmber.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(28.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentAmber)
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                text = "Proxies-only mode: with fallback off, a download runs on lane 1 plus only the proxies that pass. If none pass and you still expect ${settings.connections} lanes, expect fewer lanes.",
                                style = MaterialTheme.typography.labelSmall.copy(lineHeight = 15.sp, letterSpacing = 0.1.sp),
                                color = palette.accentAmber
                            )
                        }
                    }
                    Spacer(Modifier.height(13.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(palette.cardBorderTop)
                    )
                    Spacer(Modifier.height(13.dp))
                    }
                    ToggleRow(
                        title = "Wi-Fi only",
                        subtitle = "New downloads and resumes wait until Wi-Fi or Ethernet is connected. While waiting, the download shows a Waiting pill instead of using mobile data.",
                        checked = settings.wifiOnly,
                        onChange = { onSettingsChange(settings.copy(wifiOnly = it)) },
                        palette = palette
                    )
                    Spacer(Modifier.height(12.dp))
                    ToggleRow(
                        title = "Only while charging",
                        subtitle = "Downloads wait until the phone is plugged in, and stop when it is not.",
                        checked = settings.onlyCharging,
                        onChange = { onSettingsChange(settings.copy(onlyCharging = it)) },
                        palette = palette
                    )
                    Spacer(Modifier.height(12.dp))
                    ToggleRow(
                        title = "Download hours",
                        subtitle = if (settings.onlyHours) "Downloads run from ${clock(settings.hoursFrom)} to ${clock(settings.hoursUntil)}." else "Downloads only run at the time of day you choose, such as at night.",
                        checked = settings.onlyHours,
                        onChange = { onSettingsChange(settings.copy(onlyHours = it)) },
                        palette = palette
                    )
                    if (settings.onlyHours) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedActionButton("From ${clock(settings.hoursFrom)}", { pickMinute(context, settings.hoursFrom) { onSettingsChange(settings.copy(hoursFrom = it)) } }, height = 42.dp)
                            OutlinedActionButton("Until ${clock(settings.hoursUntil)}", { pickMinute(context, settings.hoursUntil) { onSettingsChange(settings.copy(hoursUntil = it)) } }, height = 42.dp)
                        }
                    }
                }
            }

            item(key = "boost") {
                SettingsCard(kicker = "BOOST", tint = palette.accentMint) {
                    ToggleRow(
                        title = "Wi-Fi and mobile data together",
                        subtitle = "Downloads get the speed of both. Mobile data only adds to Wi-Fi and stops at your limit, while roaming, on a VPN and with a saver on. It costs mobile data and battery.",
                        checked = settings.boost,
                        onChange = { onSettingsChange(settings.copy(boost = it)) },
                        palette = palette
                    )
                    if (settings.boost) {
                        Spacer(Modifier.height(12.dp))
                        Text("Mobile data limit", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        Spacer(Modifier.height(8.dp))
                        PillRow(listOf(256, 512, 1024, 2048, 5120, 10240, 0), settings.boostLimitMb, {
                            if (it == 0) "No limit" else if (it < 1024) "$it MB" else "${it / 1024} GB"
                        }) { onSettingsChange(settings.copy(boostLimitMb = it)) }
                        Spacer(Modifier.height(8.dp))
                        PillRow(listOf(false, true), settings.boostMonthly, { if (it) "per month" else "per day" }) { onSettingsChange(settings.copy(boostMonthly = it)) }
                        Spacer(Modifier.height(8.dp))
                        Text(boostText, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    }
                }
            }

            item(key = "appearance") {
                SettingsCard(kicker = "APPEARANCE", tint = palette.accentCyan) {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Midnight aurora is the signature look. Light keeps the same mint, cyan and amber accents on a brighter canvas; System follows your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(12.dp))
                    PillSelector(
                        options = listOf("dark" to "Dark", "light" to "Light", "system" to "System"),
                        selectedKey = settings.themeMode,
                        onSelect = { mode -> onSettingsChange(settings.copy(themeMode = mode)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item(key = "downloads") {
                SettingsCard(kicker = "DOWNLOADS", tint = palette.accentMint) {
                    Text("At the same time", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Spacer(Modifier.height(8.dp))
                    PillRow(listOf(1, 2, 3, 5, 10), settings.maxActive, { it.toString() }) { onSettingsChange(settings.copy(maxActive = it)) }
                    Spacer(Modifier.height(6.dp))
                    Text("More downloads wait in line and start by themselves.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(14.dp))
                    Text("Speed limit for all downloads", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Spacer(Modifier.height(8.dp))
                    PillRow(listOf(0, 256, 512, 1024, 2048, 5120, 10240), settings.speedLimitKb, {
                        if (it == 0) "None" else if (it < 1024) "$it KB/s" else "${it / 1024} MB/s"
                    }) { onSettingsChange(settings.copy(speedLimitKb = it)) }
                    Spacer(Modifier.height(14.dp))
                    ToggleRow(
                        title = "Try again automatically",
                        subtitle = "After an error, up to four more attempts over about 15 minutes, and as soon as the network is back.",
                        checked = settings.autoRetry,
                        onChange = { onSettingsChange(settings.copy(autoRetry = it)) },
                        palette = palette
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Save to", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Spacer(Modifier.height(3.dp))
                    Text(folderName(settings.folder), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedActionButton("Choose folder", { runCatching { folderPicker.launch(null) } }, height = 42.dp)
                        if (settings.folder != null) OutlinedActionButton("Use Downloads", { onSettingsChange(settings.copy(folder = null)) }, height = 42.dp)
                    }
                    Spacer(Modifier.height(14.dp))
                    ToggleRow(
                        title = "Offer copied links",
                        subtitle = "When you copy a link to a file and open the app, it asks whether to download it.",
                        checked = settings.watchClipboard,
                        onChange = { onSettingsChange(settings.copy(watchClipboard = it)) },
                        palette = palette
                    )
                    Spacer(Modifier.height(12.dp))
                    ToggleRow(
                        title = "Sort into folders",
                        subtitle = "Videos, music, pictures, documents, archives and apps each get their own folder.",
                        checked = settings.sortFolders,
                        onChange = { onSettingsChange(settings.copy(sortFolders = it)) },
                        palette = palette
                    )
                }
            }

            item(key = "hidden") {
                SettingsCard(kicker = "HIDDEN DOWNLOADS", tint = palette.accentViolet) {
                    Text("Hide a finished download from its menu. It moves into the app, where galleries and file managers do not see it, and opens with your screen lock. If you delete the app, hidden files are deleted too.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(10.dp))
                    OutlinedActionButton("Open hidden downloads", {
                        @Suppress("DEPRECATION")
                        val ask = context.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Hidden downloads", null)
                        if (ask == null) onHidden(false) else runCatching { unlock.launch(ask) }
                    }, height = 42.dp)
                }
            }

            item(key = "backup") {
                SettingsCard(kicker = "BACKUP", tint = palette.accentViolet) {
                    Text("Settings, bookmarks, history and the download list go into one file. Logins and the downloaded files are not in it.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedActionButton("Save backup", { runCatching { backupSaver.launch("AmazeDLR backup.json") } }, height = 42.dp)
                        OutlinedActionButton("Restore", { runCatching { backupPicker.launch(arrayOf("application/json", "application/octet-stream", "text/*")) } }, height = 42.dp)
                    }
                }
            }

            item(key = "log") {
                SettingsCard(kicker = "LOG", tint = palette.accentCyan) {
                    ToggleRow(
                        title = "Keep a log",
                        subtitle = "Records what every search and lane did, and why proxies failed. It stays on this phone unless you share it. It contains site names and proxy addresses, but no full links or file names.",
                        checked = settings.logging,
                        onChange = { onSettingsChange(settings.copy(logging = it)) },
                        palette = palette
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedActionButton(
                            text = "Share log",
                            onClick = onShareLog,
                            enabled = logSize > 0L,
                            contentColor = palette.accentCyan,
                            height = 42.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedActionButton(
                            text = "Clear",
                            onClick = onClearLog,
                            enabled = logSize > 0L,
                            height = 42.dp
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

            item(key = "about") {
                SettingsCard(kicker = "ABOUT", tint = palette.accentMint) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BrandMark(size = 44.dp)
                        Spacer(Modifier.width(12.dp))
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
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.accentMint.copy(alpha = 0.13f))
                                .border(1.dp, palette.accentMint.copy(alpha = 0.30f), CircleShape)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "8–16 LANES",
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.7.sp),
                                color = palette.accentMint
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val found = update.available
                        OutlinedActionButton(
                            text = if (found != null) "Update to ${found.version}" else "Check for updates",
                            onClick = if (found != null) onShowUpdate else onCheckUpdate,
                            enabled = !update.checking,
                            contentColor = palette.accentMint,
                            height = 42.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = when {
                                update.checking -> "Checking…"
                                update.error != null && found == null -> update.error
                                found != null -> "A new version is available"
                                update.checkedAt > 0L -> "Up to date"
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    ToggleRow(
                        title = "Look for updates",
                        subtitle = "Asks GitHub for a new version when the app starts, at most twice a day. Nothing is installed without your OK.",
                        checked = settings.checkUpdates,
                        onChange = { onSettingsChange(settings.copy(checkUpdates = it)) },
                        palette = palette
                    )
                    Spacer(Modifier.height(15.dp))
                    InfoRow(
                        icon = Icons.Rounded.FolderOpen,
                        title = "Parts written straight to the final file",
                        subtitle = "On Android 10+ files land in Downloads/AmazeDLR through MediaStore while pending. On Android 8–9 they use app-specific Downloads. No temp copies, no merge step.",
                        tint = palette.accentMint
                    )
                    Spacer(Modifier.height(12.dp))
                    val reader by YtDlp.version.collectAsStateWithLifecycle()
                    InfoRow(
                        icon = Icons.Rounded.OndemandVideo,
                        title = "Video reader: yt-dlp" + reader?.let { " $it" }.orEmpty(),
                        subtitle = "Finds the videos on Instagram, X, TikTok, Facebook and many other sites. While you use it, it gets its newest version from GitHub once a day (3 MB).",
                        tint = palette.accentAmber
                    )
                    Spacer(Modifier.height(12.dp))
                    InfoRow(
                        icon = Icons.Rounded.CloudQueue,
                        title = "Free proxies by Proxifly + IPLocate",
                        subtitle = "HTTP, SOCKS5 and SOCKS4 feeds come live from proxifly/free-proxy-list and iplocate/free-proxy-list; nothing is bundled with the app.",
                        tint = palette.accentCyan
                    )
                    Spacer(Modifier.height(12.dp))
                    InfoRow(
                        icon = Icons.Rounded.Speed,
                        title = "Built for real networks",
                        subtitle = "Dead proxies fall back to direct mid-download, interrupted parts are tracked per chunk, and pause or process restarts resume from the chunks already on disk.",
                        tint = palette.accentViolet
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedActionButton(
                            text = "Proxifly list",
                            onClick = { openUrl(Links.PROXIFLY_SOURCE) },
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            modifier = Modifier.weight(1f),
                            height = 46.dp
                        )
                        OutlinedActionButton(
                            text = "IPLocate list",
                            onClick = { openUrl(Links.IPLOCATE_SOURCE) },
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            modifier = Modifier.weight(1f),
                            height = 46.dp
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedActionButton(
                        text = "Project repo",
                        onClick = { openUrl(Links.PROJECT_REPO) },
                        icon = Icons.Rounded.Code,
                        modifier = Modifier.fillMaxWidth(),
                        height = 46.dp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSettingsChange(AppSettings()) }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Icon(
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

@Composable
private fun SettingsCard(
    kicker: String,
    tint: Color,
    content: @Composable () -> Unit
) {
    val palette = LocalAmazePalette.current
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(tint)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = kicker,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.25.sp),
                color = tint
            )
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun ValueBubble(text: String, color: Color) {
    val palette = LocalAmazePalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = if (palette.isDark) 0.14f else 0.11f))
            .border(1.dp, color.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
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
private fun LanePreview(count: Int, palette: AmazePalette) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (count > 12) 2.dp else 3.dp)
        ) {
            for (index in 0 until count) {
                val brush = if (index == 0) {
                    Brush.verticalGradient(palette.gradientPrimary)
                } else {
                    Brush.verticalGradient(
                        listOf(
                            palette.accentCyan.copy(alpha = 0.88f),
                            palette.accentViolet.copy(alpha = 0.82f)
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(brush)
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(palette.accentMint)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "Lane 1 direct",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
                color = palette.textSecondary
            )
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(palette.accentCyan)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "${count - 1} proxy-ready lanes",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
                color = palette.textSecondary
            )
        }
    }
}

@Composable
private fun ScaleLabels(start: String, middle: String, end: String, palette: AmazePalette) {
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
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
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
    onChange: (Boolean) -> Unit,
    palette: AmazePalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onChange(!checked) }
            .padding(vertical = 2.dp),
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
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onAccent,
                checkedTrackColor = palette.accentMint,
                checkedBorderColor = palette.accentMint,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.track,
                uncheckedBorderColor = palette.cardBorderTop
            )
        )
    }
}

@Composable
private fun sliderColors(palette: AmazePalette) = SliderDefaults.colors(
    thumbColor = palette.accentMint,
    activeTrackColor = palette.accentMint,
    inactiveTrackColor = palette.track,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
    disabledThumbColor = palette.textTertiary,
    disabledActiveTrackColor = palette.track
)
