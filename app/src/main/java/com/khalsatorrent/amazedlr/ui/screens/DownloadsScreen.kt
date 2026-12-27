package com.khalsatorrent.amazedlr.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyScanState
import com.khalsatorrent.amazedlr.ui.components.AmazeCard
import com.khalsatorrent.amazedlr.ui.components.BrandMark
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.EmptyDownloadsArt
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.SpeedGraph
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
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
            .padding(horizontal = Spacing.lg)
    ) {
        if (hiddenOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Hidden downloads",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.violet,
                    modifier = Modifier.weight(1f)
                )
                SecondaryButton(text = "Close", onClick = onCloseHidden, height = 40.dp)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.md, bottom = Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandMark(size = 40.dp, glow = active.isNotEmpty())
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = buildAnnotatedString {
                        append("Amaze ")
                        withStyle(SpanStyle(color = palette.accent)) { append("DLR") }
                    },
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = palette.textPrimary
                )
                Text(
                    text = when {
                        active.isNotEmpty() -> "${active.size} downloading · ${Format.formatSpeed(totalSpeed)}"
                        downloads.isNotEmpty() -> "$completedCount done · ${downloads.size} in total"
                        else -> "Parallel downloads, fewer wasted lanes"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (active.isNotEmpty()) {
                CircleIconButton(
                    icon = Icons.Rounded.Pause,
                    contentDescription = "Pause all",
                    onClick = onPauseAll,
                    size = 40.dp
                )
                Spacer(Modifier.width(Spacing.sm))
            } else if (pausedCount + failedCount > 0) {
                CircleIconButton(
                    icon = Icons.Rounded.PlayArrow,
                    contentDescription = "Resume all",
                    onClick = onResumeAll,
                    size = 40.dp,
                    tint = palette.accent,
                    background = palette.accent.copy(alpha = 0.12f),
                    borderColor = palette.accent.copy(alpha = 0.32f)
                )
                Spacer(Modifier.width(Spacing.sm))
            }
            CircleIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "New download",
                onClick = onNewDownload,
                size = 44.dp,
                tint = palette.onAccent,
                background = palette.accent,
                borderColor = Color.Transparent,
                iconSize = 22.dp
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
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
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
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
                    AmazeCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No downloads match",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            text = "Nothing is in this filter right now. Show everything to see the full list.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Spacer(Modifier.height(Spacing.md))
                        PrimaryButton(
                            text = "Show all downloads",
                            onClick = { selectedFilter = "all" },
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
    val isActive = activeCount > 0
    val tileShape = RoundedCornerShape(Radius.md)
    AmazeCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(Spacing.lg)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isActive) palette.download else palette.textTertiary)
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = if (isActive) "Downloading now" else "Download speed",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isActive) palette.download else palette.textSecondary
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = Format.formatSpeed(totalSpeed),
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                    color = palette.textPrimary,
                    maxLines = 1
                )
                Spacer(Modifier.height(Spacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    if (isActive) {
                        StatusPill("$activeCount downloading", palette.download)
                        StatusPill("Gate ≥ ${Format.formatMbps(minProxySpeed)}", palette.warning)
                    } else {
                        StatusPill("Idle", palette.textSecondary)
                        StatusPill("$proxyFound fast proxies cached", palette.warning)
                    }
                }
            }
            Spacer(Modifier.width(Spacing.md))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(tileShape)
                    .background(if (isActive) palette.download.copy(alpha = 0.14f) else palette.surfaceRaised)
                    .border(1.dp, if (isActive) palette.download.copy(alpha = 0.32f) else palette.border, tileShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = if (isActive) palette.download else palette.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(Modifier.height(Spacing.md))
        SpeedGraph(
            samples = samples,
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            color = if (isActive) palette.download else palette.textTertiary.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(Spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
        Spacer(Modifier.height(Spacing.md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeroStat(
                value = (if (isActive) activeLanes else configuredLanes).toString(),
                label = if (isActive) "Lanes in use" else "Lanes ready",
                modifier = Modifier.weight(1f),
                valueColor = palette.accent
            )
            HeroDivider()
            HeroStat(
                value = (if (isActive) activeProxies else proxyFound).toString(),
                label = if (isActive) "Proxies in use" else "Proxies cached",
                modifier = Modifier.weight(1f),
                valueColor = palette.download
            )
            HeroDivider()
            HeroStat(
                value = if (isActive) Format.formatBytes(activeDownloaded) else completedCount.toString(),
                label = if (isActive) "Downloaded" else "Completed",
                modifier = Modifier.weight(1f),
                valueColor = palette.textPrimary
            )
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
            style = MaterialTheme.typography.labelSmall,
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
            .height(28.dp)
            .background(palette.border)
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
                .height(148.dp)
        )
        Spacer(Modifier.height(Spacing.md))
        Text(
            text = "Nothing downloading",
            style = MaterialTheme.typography.headlineSmall,
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = "Add a link and Amaze DLR opens more connections only while they add speed" +
                if (settings.useProxies) ", using free proxies when they are faster." else ".",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = Spacing.sm)
        )
        Spacer(Modifier.height(Spacing.md))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            StatusPill("${settings.connections} lanes", palette.accent)
            if (settings.useProxies) {
                StatusPill("Gate ≥ ${Format.formatMbps(settings.minProxySpeedMbps)}", palette.download)
            } else {
                StatusPill("Direct only", palette.download)
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        PrimaryButton(
            text = "Add download",
            onClick = onNewDownload,
            icon = Icons.Rounded.Add,
            modifier = Modifier.fillMaxWidth(),
            height = 52.dp
        )
        Spacer(Modifier.height(Spacing.sm))
        SecondaryButton(
            text = "Open proxy pool",
            onClick = onOpenProxies,
            icon = Icons.Rounded.Speed,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(Spacing.xl))

        AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "How lanes work",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$proxyFound cached",
                    style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                    color = palette.textTertiary
                )
            }
            Spacer(Modifier.height(Spacing.md))
            InfoRow(
                icon = Icons.Rounded.Bolt,
                title = "Lane 1 is always direct",
                subtitle = "The origin connection reads file info and downloads parts straight from the source.",
                tint = palette.accent
            )
            Spacer(Modifier.height(Spacing.md))
            InfoRow(
                icon = Icons.Rounded.CloudQueue,
                title = "Proxies have to earn a lane",
                subtitle = "Live Proxifly and IPLocate lists are speed-tested against this exact file. Only proxies that pass the gate join.",
                tint = palette.download
            )
            Spacer(Modifier.height(Spacing.md))
            InfoRow(
                icon = Icons.Rounded.CheckCircle,
                title = "No idle spare lanes",
                subtitle = if (settings.directFallback) {
                    "When few proxies pass, the remaining lanes switch to direct connections marked as fallback."
                } else {
                    "With direct fallback off, the download runs on lane 1 plus only the proxies that qualify."
                },
                tint = palette.warning
            )
        }
    }
}
