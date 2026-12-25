package com.khalsatorrent.amazedlr.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.WaitReason
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.FileKindBadge
import com.khalsatorrent.amazedlr.ui.components.GlassCard
import com.khalsatorrent.amazedlr.ui.components.GradientButton
import com.khalsatorrent.amazedlr.ui.components.OutlinedActionButton
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun DownloadCard(
    item: DownloadItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    actions: DownloadActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val accent = statusColor(item, palette)
    val statusLabel = statusLabel(item)
    val kind = remember(item.fileName) { Format.fileKind(item.fileName) }

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        contentPadding = PaddingValues(16.dp),
        onClick = { expanded = !expanded }
    ) {
        Row(verticalAlignment = Alignment.Top) {
            FileKindBadge(kind = kind, size = 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(text = statusLabel, color = accent)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${Format.hostOf(item.url)} · ${statusDetail(item)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(13.dp))
        ProgressSection(item = item, accent = accent, palette = palette)

        if (item.lanes.size > 1) {
            Spacer(Modifier.height(12.dp))
            LaneStrip(item = item, palette = palette)
        }

        if (item.status == DownloadStatus.FAILED && !item.error.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            ErrorBanner(message = item.error, palette = palette)
        } else if (item.status == DownloadStatus.WAITING) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = waitText(item),
                style = MaterialTheme.typography.bodySmall,
                color = palette.accentAmber
            )
        } else if (item.status == DownloadStatus.PAUSED && !item.statusMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = palette.accentAmber
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val pausing = item.statusMessage == "Pausing…"
            when (item.status) {
                DownloadStatus.PROBING,
                DownloadStatus.SCANNING,
                DownloadStatus.QUEUED,
                DownloadStatus.DOWNLOADING -> {
                    OutlinedActionButton(
                        text = if (pausing) "Pausing…" else "Pause",
                        onClick = onPause,
                        icon = Icons.Rounded.Pause,
                        enabled = !pausing,
                        height = 42.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    CircleIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Cancel download",
                        onClick = onCancel,
                        size = 42.dp,
                        tint = palette.accentRed,
                        background = palette.accentRed.copy(alpha = 0.12f),
                        borderColor = palette.accentRed.copy(alpha = 0.28f)
                    )
                }
                DownloadStatus.PAUSED, DownloadStatus.WAITING -> {
                    GradientButton(
                        text = if (item.status == DownloadStatus.WAITING) "Start now" else "Resume",
                        onClick = onResume,
                        icon = Icons.Rounded.PlayArrow,
                        height = 42.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    CircleIconButton(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove download",
                        onClick = onCancel,
                        size = 42.dp,
                        tint = palette.accentRed,
                        background = palette.accentRed.copy(alpha = 0.12f),
                        borderColor = palette.accentRed.copy(alpha = 0.28f)
                    )
                }
                DownloadStatus.FAILED -> {
                    GradientButton(
                        text = "Retry",
                        onClick = onResume,
                        icon = Icons.Rounded.Refresh,
                        height = 42.dp,
                        colors = palette.gradientWarm
                    )
                    Spacer(Modifier.width(8.dp))
                    CircleIconButton(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove download",
                        onClick = onCancel,
                        size = 42.dp,
                        tint = palette.accentRed,
                        background = palette.accentRed.copy(alpha = 0.12f),
                        borderColor = palette.accentRed.copy(alpha = 0.28f)
                    )
                }
                DownloadStatus.COMPLETED -> {
                    OutlinedActionButton(
                        text = "Open",
                        onClick = onOpen,
                        icon = Icons.Rounded.FolderOpen,
                        contentColor = palette.accentMint,
                        height = 42.dp
                    )
                    Spacer(Modifier.width(7.dp))
                    CircleIconButton(
                        icon = Icons.Rounded.Share,
                        contentDescription = "Share file",
                        onClick = onShare,
                        size = 42.dp,
                        tint = palette.accentCyan,
                        background = palette.accentCyan.copy(alpha = 0.10f),
                        borderColor = palette.accentCyan.copy(alpha = 0.26f)
                    )
                    Spacer(Modifier.width(7.dp))
                    CircleIconButton(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove from list",
                        onClick = onRemove,
                        size = 42.dp,
                        tint = palette.textSecondary
                    )
                }
            }
            Spacer(Modifier.width(7.dp))
            DownloadMenu(item, actions)
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (expanded) "Hide" else if (item.lanes.size > 1) "Lanes" else "Details",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    maxLines = 1
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Hide details" else "Show details",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            ExpandedDetails(item = item, palette = palette)
        }
    }
}

@Composable
private fun ProgressSection(
    item: DownloadItem,
    accent: Color,
    palette: AmazePalette
) {
    when (item.status) {
        DownloadStatus.PROBING, DownloadStatus.QUEUED -> {
            Column {
                AmazeProgressBar(
                    progress = 0f,
                    modifier = Modifier.fillMaxWidth(),
                    height = 8.dp,
                    colors = palette.gradientPrimary,
                    indeterminate = true
                )
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.statusMessage ?: "Preparing download…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.totalBytes > 0L) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = Format.formatBytes(item.totalBytes),
                            style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                            color = palette.textTertiary
                        )
                    }
                }
            }
        }

        DownloadStatus.SCANNING -> {
            val total = item.scanTotal
            val fraction = if (total > 0) item.scanTested.toFloat() / total.toFloat() else 0f
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.statusMessage ?: "Hunting fast free proxies…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (total > 0) "${item.scanTested}/$total" else "${item.scanTested} tested",
                        style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                        color = palette.accentAmber
                    )
                }
                Spacer(Modifier.height(7.dp))
                AmazeProgressBar(
                    progress = fraction,
                    modifier = Modifier.fillMaxWidth(),
                    height = 8.dp,
                    colors = palette.gradientWarm,
                    indeterminate = total <= 0
                )
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!item.useProxies) {
                        StatusPill("Without proxies", palette.accentMint)
                    } else {
                        StatusPill("≥ ${Format.formatMbps(item.minProxySpeedMbps)} gate", palette.accentAmber)
                        StatusPill("${item.proxiesFound} found", palette.accentMint)
                    }
                    if (item.directFallback && item.useProxies) {
                        StatusPill("Direct fallback", palette.textSecondary)
                    }
                }
            }
        }

        DownloadStatus.DOWNLOADING -> {
            Column {
                val fraction = if (item.totalBytes > 0L) item.progressFraction else 0f
                AmazeProgressBar(
                    progress = fraction,
                    modifier = Modifier.fillMaxWidth(),
                    height = 9.dp,
                    colors = palette.gradientAurora,
                    indeterminate = item.totalBytes <= 0L
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (item.totalBytes > 0L) {
                            "${(item.progressFraction * 100f).roundToInt()}% · ${Format.formatBytes(item.downloadedBytes)} of ${Format.formatBytes(item.totalBytes)}"
                        } else {
                            "${Format.formatBytes(item.downloadedBytes)} downloaded"
                        },
                        style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.speedBps > 0L) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(palette.accentMint)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = Format.formatSpeed(item.speedBps),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                            color = palette.accentMint,
                            maxLines = 1
                        )
                    }
                }
                if (item.totalBytes > 0L && item.speedBps > 0L) {
                    val remaining = (item.totalBytes - item.downloadedBytes).coerceAtLeast(0L)
                    val eta = remaining / item.speedBps
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "ETA ${Format.formatEta(eta)} · ${Format.formatBytes(remaining)} left",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                        color = palette.textTertiary,
                        maxLines = 1
                    )
                }
                if (!item.statusMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = item.statusMessage,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                        color = palette.accentCyan,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        DownloadStatus.PAUSED, DownloadStatus.WAITING, DownloadStatus.FAILED, DownloadStatus.COMPLETED -> {
            val colors = when (item.status) {
                DownloadStatus.COMPLETED -> palette.gradientPrimary
                DownloadStatus.PAUSED, DownloadStatus.WAITING -> palette.gradientWarm
                else -> listOf(palette.accentRed, palette.accentRed.copy(alpha = 0.72f))
            }
            Column {
                if (item.totalBytes > 0L) {
                    AmazeProgressBar(
                        progress = item.progressFraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = 8.dp,
                        colors = colors
                    )
                    Spacer(Modifier.height(8.dp))
                }
                val summary = when {
                    item.status == DownloadStatus.COMPLETED ->
                        "${Format.formatBytes(item.totalBytes)} · ${Format.formatDate(item.completedAt ?: item.createdAt)}"
                    item.totalBytes > 0L ->
                        "${Format.formatBytes(item.downloadedBytes)} of ${Format.formatBytes(item.totalBytes)} · ${(item.progressFraction * 100f).roundToInt()}%"
                    item.downloadedBytes > 0L ->
                        "${Format.formatBytes(item.downloadedBytes)} downloaded"
                    else -> if (item.status == DownloadStatus.FAILED) "No bytes were written" else "Ready to resume"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val pills = when (item.status) {
                        DownloadStatus.COMPLETED -> {
                            val used = item.lanes.sumOf { it.proxiesUsed }
                            if (used > 0) "${item.proxyPercent}% via $used proxies" else null
                        }
                        else -> null
                    }
                    if (pills != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = pills,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textTertiary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LaneStrip(item: DownloadItem, palette: AmazePalette) {
    val lanes = item.lanes
    val hasDirect = lanes.any { it.isDirect && !it.isFallback }
    val hasProxy = lanes.any { !it.isDirect && !it.isFallback && !it.waiting }
    val hasFallback = lanes.any { it.isFallback }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "LANES · ${lanes.size}",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.0.sp),
                color = palette.textTertiary
            )
            Spacer(Modifier.weight(1f))
            if (hasDirect) LegendDot("Direct", palette.accentMint)
            if (hasProxy) {
                if (hasDirect) Spacer(Modifier.width(8.dp))
                LegendDot("Proxy", palette.accentCyan)
            }
            if (hasFallback) {
                if (hasDirect || hasProxy) Spacer(Modifier.width(8.dp))
                LegendDot("Fallback", palette.accentAmber)
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (lanes.size > 10) 2.dp else 3.dp)
        ) {
            lanes.forEach { lane ->
                val color = laneColor(lane, palette)
                val target = laneFraction(lane, item)
                val fraction by animateFloatAsState(
                    targetValue = target,
                    animationSpec = tween(420),
                    label = "lane_fill_${lane.index}"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(7.dp)
                        .clip(CircleShape)
                        .background(palette.track)
                ) {
                    if (fraction > 0.001f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .clip(CircleShape)
                                .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.70f), color)))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    val palette = LocalAmazePalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
            color = palette.textSecondary
        )
    }
}

@Composable
private fun ErrorBanner(message: String, palette: AmazePalette) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.accentRed.copy(alpha = 0.10f))
            .border(1.dp, palette.accentRed.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = palette.accentRed,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = palette.accentRed,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ExpandedDetails(item: DownloadItem, palette: AmazePalette) {
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(13.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.cardBorderTop)
        )
        Spacer(Modifier.height(13.dp))
        Text(
            text = "LANE BREAKDOWN",
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
            color = palette.textTertiary
        )
        Spacer(Modifier.height(9.dp))
        if (item.lanes.isEmpty()) {
            Text(
                text = "Lane details appear as soon as parts start moving.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        } else {
            item.lanes.forEachIndexed { index, lane ->
                LaneDetailRow(item = item, lane = lane, palette = palette)
                if (index < item.lanes.lastIndex) Spacer(Modifier.height(9.dp))
            }
        }
        if (item.multipart && !item.stream) {
            Spacer(Modifier.height(11.dp))
            Text(
                text = "Chunk ${Format.formatBytes(item.chunkSize)} · ${item.completedChunks.size}/${item.totalChunks} parts written directly to the final file · speed gate ≥ ${Format.formatMbps(item.minProxySpeedMbps)}",
                style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                color = palette.textSecondary
            )
        }
        if (item.status == DownloadStatus.COMPLETED) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = "Saved in Downloads/AmazeDLR",
                style = MaterialTheme.typography.bodySmall,
                color = palette.accentMint
            )
        }
        Spacer(Modifier.height(9.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.chip.copy(alpha = 0.55f))
                .border(1.dp, palette.cardBorderTop, RoundedCornerShape(12.dp))
                .padding(horizontal = 11.dp, vertical = 9.dp)
        ) {
            Text(
                text = item.resolvedUrl ?: item.url,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LaneDetailRow(item: DownloadItem, lane: LaneInfo, palette: AmazePalette) {
    val color = laneColor(lane, palette)
    val subtitle = buildString {
        when {
            lane.label.endsWith("Closed") -> append("DIRECT · no longer added speed")
            lane.isFallback -> append("DIRECT · fallback lane")
            lane.isDirect -> append("DIRECT · origin lane")
            lane.waiting -> append("starts as soon as one passes the speed test")
            else -> {
                append(Format.protocolLabel(lane.protocol))
                lane.country?.takeIf { it.isNotBlank() }?.let { append(" · ${Format.countryLabel(it)}") }
                if (!lane.alive) append(" · offline")
            }
        }
        if (lane.proxiesUsed > 1 || (lane.proxiesUsed == 1 && lane.isDirect)) {
            append(" · ${lane.proxiesUsed} prox${if (lane.proxiesUsed == 1) "y" else "ies"} used")
        }
    }
    val primaryMetric = when {
        !lane.alive -> "Offline"
        item.status == DownloadStatus.DOWNLOADING && lane.speedBps > 0L -> Format.formatSpeed(lane.speedBps)
        lane.waiting -> "Searching"
        lane.speedMbps > 0.0 -> Format.formatMbps(lane.speedMbps)
        lane.isFallback -> "Fallback"
        else -> "Direct"
    }
    val secondaryMetric = if (item.multipart) {
        "${lane.chunksCompleted} parts · ${Format.formatBytes(lane.bytesDownloaded)}"
    } else {
        Format.formatBytes(lane.bytesDownloaded)
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f))
                .border(1.dp, color.copy(alpha = 0.32f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = (lane.index + 1).toString(),
                style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                color = color
            )
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = lane.label,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = primaryMetric,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                color = if (lane.alive) color else palette.accentRed,
                maxLines = 1
            )
            Text(
                text = secondaryMetric,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
                color = palette.textTertiary,
                maxLines = 1
            )
        }
    }
}

private fun laneFraction(lane: LaneInfo, item: DownloadItem): Float {
    if (item.status == DownloadStatus.COMPLETED) return 1f
    if (!lane.alive) return 0f
    val byBytes = if (item.totalBytes > 0L) lane.bytesDownloaded.toFloat() / item.totalBytes.toFloat() else 0f
    val byChunks = if (item.multipart && item.totalChunks > 0) lane.chunksCompleted.toFloat() / item.totalChunks.toFloat() else 0f
    return max(byBytes, byChunks).coerceIn(0f, 1f)
}

private fun laneColor(lane: LaneInfo, palette: AmazePalette): Color = when {
    !lane.alive -> palette.accentRed
    lane.waiting -> palette.textTertiary
    lane.isFallback -> palette.accentAmber
    lane.isDirect -> palette.accentMint
    else -> palette.accentCyan
}

private fun waitText(item: DownloadItem): String = when (item.wait) {
    WaitReason.TIME -> "Starts ${Format.formatDate(item.startAt)}"
    WaitReason.WIFI -> "Starts when Wi-Fi is connected"
    WaitReason.CHARGING -> "Starts when the phone charges"
    WaitReason.HOURS -> "Starts in your download hours"
    WaitReason.RETRY -> "${item.error ?: "Interrupted"} · trying again shortly (attempt ${item.retries + 1})"
    WaitReason.TURN, null -> "Starts when another download is done"
}

private fun statusLabel(item: DownloadItem): String = when (item.status) {
    DownloadStatus.PROBING -> "Probing"
    DownloadStatus.SCANNING -> "Scanning"
    DownloadStatus.QUEUED -> "Queued"
    DownloadStatus.DOWNLOADING -> "Downloading"
    DownloadStatus.PAUSED -> "Paused"
    DownloadStatus.WAITING -> if (item.wait == WaitReason.TIME) "Scheduled" else "Waiting"
    DownloadStatus.COMPLETED -> "Done"
    DownloadStatus.FAILED -> "Failed"
}

private fun statusColor(item: DownloadItem, palette: AmazePalette): Color = when (item.status) {
    DownloadStatus.PROBING, DownloadStatus.QUEUED -> palette.accentCyan
    DownloadStatus.SCANNING -> palette.accentAmber
    DownloadStatus.DOWNLOADING -> palette.accentMint
    DownloadStatus.PAUSED, DownloadStatus.WAITING -> palette.accentAmber
    DownloadStatus.COMPLETED -> palette.accentGreen
    DownloadStatus.FAILED -> palette.accentRed
}

private fun statusDetail(item: DownloadItem): String = when (item.status) {
    DownloadStatus.PROBING -> "Reading file info"
    DownloadStatus.SCANNING -> "Hunting proxies ≥ ${Format.formatMbps(item.minProxySpeedMbps)}"
    DownloadStatus.QUEUED -> "Starting lanes"
    DownloadStatus.DOWNLOADING -> if (item.totalBytes > 0L) {
        "${(item.progressFraction * 100f).roundToInt()}% · ${Format.formatBytes(item.downloadedBytes)} of ${Format.formatBytes(item.totalBytes)}"
    } else {
        "${Format.formatBytes(item.downloadedBytes)} downloaded"
    }
    DownloadStatus.PAUSED, DownloadStatus.WAITING -> if (item.totalBytes > 0L) {
        "${(item.progressFraction * 100f).roundToInt()}% · ${Format.formatBytes(item.downloadedBytes)} of ${Format.formatBytes(item.totalBytes)}"
    } else {
        "${Format.formatBytes(item.downloadedBytes)} downloaded"
    }
    DownloadStatus.COMPLETED -> "${Format.formatBytes(item.totalBytes)} · ${Format.formatDate(item.completedAt ?: item.createdAt)}"
    DownloadStatus.FAILED -> if (item.totalBytes > 0L) {
        "${Format.formatBytes(item.downloadedBytes)} of ${Format.formatBytes(item.totalBytes)}"
    } else {
        "Needs attention"
    }
}
