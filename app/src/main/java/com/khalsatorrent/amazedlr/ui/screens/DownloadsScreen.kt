package com.khalsatorrent.amazedlr.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyScanState
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.BrandMark
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.EmptyDownloadsArt
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.GlassCard
import com.khalsatorrent.amazedlr.ui.components.GradientButton
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.SpeedGraph
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle

@Composable
fun DownloadsScreen(
    downloads: List<DownloadItem>,
    settings: AppSettings,
    proxyScan: ProxyScanState,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRemove: (String) -> Unit,
    onOpen: (DownloadItem) -> Unit,
    onShare: (DownloadItem) -> Unit,
    actions: DownloadActions,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onNewDownload: () -> Unit,
    onOpenProxies: () -> Unit,
    hiddenOpen: Boolean = false,
    onCloseHidden: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    val active = downloads.filter { it.status.isActive }
    val completedCount = downloads.count { it.status == DownloadStatus.COMPLETED }
    val pausedCount = downloads.count { it.status == DownloadStatus.PAUSED }
    val failedCount = downloads.count { it.status == DownloadStatus.FAILED }
    val totalSpeed = active.sumOf { it.speedBps }
    val activeLanes = active.sumOf { item -> item.lanes.count { it.alive && !it.waiting } }
    val activeProxies = active.sumOf { item -> item.lanes.count { it.proxyUrl != null && it.alive } }
    val activeDownloaded = active.sumOf { it.downloadedBytes }

    var samples by remember { mutableStateOf(List(36) { 0L }) }
    LaunchedEffect(totalSpeed, active.isEmpty()) {
        if (active.isEmpty()) {
            samples = List(36) { 0L }
        } else {
            samples = (samples + totalSpeed).takeLast(36)
        }
    }

    var selectedFilter by rememberSaveable { mutableStateOf("all") }
    val filtered = remember(downloads, selectedFilter) {
        val ordered = downloads.sortedWith(
            compareBy<DownloadItem> { item ->
                when (item.status) {
                    DownloadStatus.PROBING, DownloadStatus.SCANNING, DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> 0
                    DownloadStatus.WAITING, DownloadStatus.PAUSED, DownloadStatus.FAILED -> 1
                    DownloadStatus.COMPLETED -> 2
                }
            }.thenByDescending { it.createdAt }
        )
        when (selectedFilter) {
            "active" -> ordered.filter { it.status.isActive || it.status == DownloadStatus.WAITING }
            "paused" -> ordered.filter { it.status == DownloadStatus.PAUSED }
            "failed" -> ordered.filter { it.status == DownloadStatus.FAILED }
            "done" -> ordered.filter { it.status == DownloadStatus.COMPLETED }
            else -> ordered
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp)
    ) {
        if (hiddenOpen) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hidden downloads", style = MaterialTheme.typography.titleMedium, color = palette.accentViolet, modifier = Modifier.weight(1f))
                TextButton(onCloseHidden) { Text("Close") }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandMark(size = 44.dp, glow = active.isNotEmpty())
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = buildAnnotatedString {
                        append("Amaze ")
                        withStyle(SpanStyle(color = palette.accentMint)) { append("DLR") }
                    },
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = palette.textPrimary
                )
                Text(
                    text = when {
                        active.isNotEmpty() -> "${active.size} active · ${Format.formatSpeed(totalSpeed)}"
                        downloads.isNotEmpty() -> "$completedCount completed · ${downloads.size} total"
                        else -> "Parallel downloader · 8–16 lanes"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1
                )
            }
            if (active.isNotEmpty()) {
                CircleIconButton(
                    icon = Icons.Rounded.Pause,
                    contentDescription = "Pause all",
                    onClick = onPauseAll,
                    size = 40.dp
                )
                Spacer(Modifier.width(8.dp))
            } else if (pausedCount + failedCount > 0) {
                CircleIconButton(
                    icon = Icons.Rounded.PlayArrow,
                    contentDescription = "Resume all",
                    onClick = onResumeAll,
                    size = 40.dp,
                    tint = palette.accentMint,
                    background = palette.accentMint.copy(alpha = 0.12f),
                    borderColor = palette.accentMint.copy(alpha = 0.30f)
                )
                Spacer(Modifier.width(8.dp))
            }
            CircleIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "New download",
                onClick = onNewDownload,
                size = 42.dp,
                tint = palette.onAccent,
                background = palette.accentMint,
                borderColor = Color.Transparent,
                iconSize = 23.dp
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            item(key = "hero") {
                HeroSpeedCard(
                    activeCount = active.size,
                    totalSpeed = totalSpeed,
                    samples = samples,
                    activeLanes = activeLanes,
                    activeProxies = activeProxies,
                    activeDownloaded = activeDownloaded,
                    configuredLanes = settings.connections,
                    proxyFound = proxyScan.found.size,
                    completedCount = completedCount,
                    minProxySpeed = settings.minProxySpeedMbps
                )
            }

            if (downloads.isNotEmpty()) {
                item(key = "filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterPill("All", selectedFilter == "all", { selectedFilter = "all" }, count = downloads.size)
                        FilterPill("Active", selectedFilter == "active", { selectedFilter = "active" }, count = active.size)
                        FilterPill("Paused", selectedFilter == "paused", { selectedFilter = "paused" }, count = pausedCount)
                        FilterPill("Failed", selectedFilter == "failed", { selectedFilter = "failed" }, count = failedCount)
                        FilterPill("Done", selectedFilter == "done", { selectedFilter = "done" }, count = completedCount)
                    }
                }
            }

            if (downloads.isEmpty()) {
                item(key = "empty") {
                    EmptyDownloadsState(
                        settings = settings,
                        proxyFound = proxyScan.found.size,
                        onNewDownload = onNewDownload,
                        onOpenProxies = onOpenProxies
                    )
                }
            } else if (filtered.isEmpty()) {
                item(key = "empty-filter") {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Nothing here yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "No downloads match this filter right now.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Spacer(Modifier.height(12.dp))
                        GradientButton(
                            text = "Show all downloads",
                            onClick = { selectedFilter = "all" },
                            height = 44.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                items(items = filtered, key = { it.id }) { item ->
                    DownloadCard(
                        item = item,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onCancel = { onCancel(item.id) },
                        onRemove = { onRemove(item.id) },
                        onOpen = { onOpen(item) },
                        onShare = { onShare(item) },
                        actions = actions
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroSpeedCard(
    activeCount: Int,
    totalSpeed: Long,
    samples: List<Long>,
    activeLanes: Int,
    activeProxies: Int,
    activeDownloaded: Long,
    configuredLanes: Int,
    proxyFound: Int,
    completedCount: Int,
    minProxySpeed: Double
) {
    val palette = LocalAmazePalette.current
    val shape = RoundedCornerShape(28.dp)
    val isActive = activeCount > 0
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(palette.heroTop, palette.heroBottom)))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(palette.cardBorderTop, palette.cardBorderBottom)
                ),
                shape = shape
            )
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val center = Offset(w * 0.92f, 0f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.accentMint.copy(alpha = 0.16f), Color.Transparent),
                    center = center,
                    radius = w * 0.72f
                ),
                radius = w * 0.72f,
                center = center
            )
        }
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isActive) palette.accentMint else palette.textTertiary)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (isActive) "LIVE THROUGHPUT" else "READY WHEN YOU ARE",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.3.sp),
                            color = if (isActive) palette.accentMint else palette.textTertiary
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = Format.formatSpeed(totalSpeed),
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 34.sp,
                            lineHeight = 38.sp
                        ).merge(TnumStyle),
                        color = palette.textPrimary,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isActive) {
                            StatusPill("$activeCount active", palette.accentMint)
                            StatusPill("≥ ${Format.formatMbps(minProxySpeed)} proxies", palette.accentCyan)
                        } else {
                            StatusPill("Idle", palette.accentCyan)
                            StatusPill("$proxyFound fast proxies cached", palette.accentAmber)
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(palette.gradientPrimary)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            SpeedGraph(
                samples = samples,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp),
                color = if (isActive) palette.accentMint else palette.textTertiary.copy(alpha = 0.65f)
            )
            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeroStat(
                    value = (if (isActive) activeLanes else configuredLanes).toString(),
                    label = if (isActive) "LANES PULLING" else "LANES READY",
                    modifier = Modifier.weight(1f),
                    valueColor = palette.accentMint
                )
                HeroDivider()
                HeroStat(
                    value = (if (isActive) activeProxies else proxyFound).toString(),
                    label = if (isActive) "PROXIES IN USE" else "PROXIES CACHED",
                    modifier = Modifier.weight(1f),
                    valueColor = palette.accentCyan
                )
                HeroDivider()
                HeroStat(
                    value = if (isActive) Format.formatBytes(activeDownloaded) else completedCount.toString(),
                    label = if (isActive) "PULLED THIS RUN" else "COMPLETED",
                    modifier = Modifier.weight(1f),
                    valueColor = palette.textPrimary
                )
            }
        }
    }
}

@Composable
private fun HeroStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color
) {
    val palette = LocalAmazePalette.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
            color = valueColor,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, letterSpacing = 0.7.sp),
            color = palette.textTertiary,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun HeroDivider() {
    val palette = LocalAmazePalette.current
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(30.dp)
            .background(palette.cardBorderTop)
    )
}

@Composable
private fun EmptyDownloadsState(
    settings: AppSettings,
    proxyFound: Int,
    onNewDownload: () -> Unit,
    onOpenProxies: () -> Unit
) {
    val palette = LocalAmazePalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        EmptyDownloadsArt(
            modifier = Modifier
                .fillMaxWidth()
                .height(208.dp)
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Downloads, accelerated.",
            style = MaterialTheme.typography.headlineMedium,
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Paste a direct link and Amaze DLR pulls it through up to ${settings.connections} parallel lanes — lane 1 direct, the rest via free Proxifly and IPLocate proxies speed-tested at ${Format.formatMbps(settings.minProxySpeedMbps)} or faster.",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill("${settings.connections} lanes", palette.accentMint)
            StatusPill("≥ ${Format.formatMbps(settings.minProxySpeedMbps)}", palette.accentCyan)
            StatusPill(if (settings.directFallback) "Direct fallback on" else "Proxies only", palette.accentAmber)
        }
        Spacer(Modifier.height(18.dp))
        GradientButton(
            text = "Start a download",
            onClick = onNewDownload,
            icon = Icons.Rounded.Add,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(18.dp))

        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "HOW THE LANES WORK",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                    color = palette.accentMint,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$proxyFound cached",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary
                )
            }
            Spacer(Modifier.height(14.dp))
            InfoRow(
                icon = Icons.Rounded.Bolt,
                title = "Lane 1 is always direct",
                subtitle = "The origin connection reads metadata and pulls file parts straight from the source.",
                tint = palette.accentMint
            )
            Spacer(Modifier.height(13.dp))
            InfoRow(
                icon = Icons.Rounded.CloudQueue,
                title = "Proxies must earn their lane",
                subtitle = "Live Proxifly and IPLocate feeds are speed-tested against this exact file. Only proxies sustaining the speed gate join.",
                tint = palette.accentCyan
            )
            Spacer(Modifier.height(13.dp))
            InfoRow(
                icon = Icons.Rounded.CheckCircle,
                title = "No spare lanes stay idle",
                subtitle = if (settings.directFallback) {
                    "If the free lists are short on fast proxies, remaining lanes switch to clearly-labelled direct fallbacks."
                } else {
                    "With direct fallback off, the download runs on lane 1 plus only the proxies that qualify."
                },
                tint = palette.accentAmber
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.chip.copy(alpha = 0.65f))
                    .border(1.dp, palette.cardBorderTop, RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenProxies)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Speed,
                    contentDescription = null,
                    tint = palette.accentCyan,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Inspect or scan the proxy pool",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = palette.textTertiary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
