@file:OptIn(ExperimentalLayoutApi::class)

package com.khalsatorrent.amazedlr.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.FileKind
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.WaitReason
import com.khalsatorrent.amazedlr.ui.components.AmazeCard
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.FileKindBadge
import com.khalsatorrent.amazedlr.ui.components.FileThumb
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Motion
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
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
    /** Whether this one is chosen, or null when nothing is being chosen. */
    chosen: Boolean? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    // Nothing is lost when nothing has arrived yet.
    val delete: () -> Unit = { if (item.downloadedBytes > 0L) askDelete = true else onCancel() }
    val accent = statusColor(item, palette)
    val statusLabel = statusLabel(item)
    val kind = remember(item.fileName) { Format.fileKind(item.fileName) }
    if (item.status == DownloadStatus.COMPLETED) {
        FinishedCard(item, kind, onRemove, onOpen, onShare, actions, chosen, modifier)
        return
    }

    AmazeCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(Spacing.lg),
        onClick = { if (chosen != null) actions.select(item.id) else expanded = !expanded },
        onLongClick = { actions.select(item.id) },
        onLongClickLabel = "Select",
        borderColor = if (chosen == true) palette.accent else palette.border
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (chosen == null) FileKindBadge(kind = kind, size = 44.dp) else ChosenBadge(chosen, item.fileName)
            Spacer(Modifier.width(Spacing.md))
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
                    Spacer(Modifier.width(Spacing.sm))
                    StatusPill(text = statusLabel, color = accent)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = listOf(Format.hostOf(item.url), statusDetail(item)).filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(Spacing.md))
        ProgressSection(item = item, accent = accent, palette = palette)

        // Lanes that stand still say nothing. They are in the details.
        if (item.lanes.size > 1 && item.status.isActive) {
            Spacer(Modifier.height(Spacing.md))
            LaneStrip(item = item, palette = palette)
        }

        if (item.status == DownloadStatus.FAILED && !item.error.isNullOrBlank()) {
            Spacer(Modifier.height(Spacing.sm))
            ErrorBanner(message = item.error, palette = palette)
        } else if (item.status == DownloadStatus.WAITING) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = waitText(item),
                style = MaterialTheme.typography.bodySmall,
                color = palette.warning
            )
        } else if (item.status == DownloadStatus.PAUSED && !item.statusMessage.isNullOrBlank()) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = item.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = palette.warning
            )
        }

        if (chosen == null) {
            Spacer(Modifier.height(Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    val pausing = item.statusMessage == "Pausing…"
                    when (item.status) {
                        DownloadStatus.PROBING,
                        DownloadStatus.SCANNING,
                        DownloadStatus.QUEUED,
                        DownloadStatus.DOWNLOADING -> {
                            SecondaryButton(
                                text = if (pausing) "Pausing…" else "Pause",
                                onClick = onPause,
                                icon = Icons.Rounded.Pause,
                                enabled = !pausing,
                                height = 44.dp,
                                horizontalPadding = Spacing.md
                            )
                            CircleIconButton(
                                icon = Icons.Rounded.Close,
                                contentDescription = "Cancel download",
                                onClick = delete,
                                size = 38.dp,
                                tint = palette.danger,
                                background = palette.danger.copy(alpha = 0.12f),
                                borderColor = palette.danger.copy(alpha = 0.34f)
                            )
                        }
                        DownloadStatus.PAUSED, DownloadStatus.WAITING -> {
                            PrimaryButton(
                                text = if (item.status == DownloadStatus.WAITING) "Start now" else "Resume",
                                onClick = onResume,
                                icon = Icons.Rounded.PlayArrow,
                                height = 44.dp,
                                horizontalPadding = Spacing.md
                            )
                            CircleIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete download",
                                onClick = delete,
                                size = 38.dp,
                                tint = palette.danger,
                                background = palette.danger.copy(alpha = 0.12f),
                                borderColor = palette.danger.copy(alpha = 0.34f)
                            )
                        }
                        DownloadStatus.FAILED -> {
                            PrimaryButton(
                                text = "Retry",
                                onClick = onResume,
                                icon = Icons.Rounded.Refresh,
                                height = 44.dp,
                                horizontalPadding = Spacing.md
                            )
                            CircleIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete download",
                                onClick = delete,
                                size = 38.dp,
                                tint = palette.danger,
                                background = palette.danger.copy(alpha = 0.12f),
                                borderColor = palette.danger.copy(alpha = 0.34f)
                            )
                        }
                        DownloadStatus.COMPLETED -> Unit
                    }
                    DownloadMenu(item, actions)
                }
                Spacer(Modifier.width(Spacing.xs))
                DetailsToggle(
                    expanded = expanded,
                    label = if (expanded) "Hide" else if (item.lanes.size > 1) "Lanes" else "Details",
                    onClick = { expanded = !expanded }
                )
            }
        }

        AnimatedVisibility(
            visible = expanded && chosen == null,
            enter = expandVertically(animationSpec = tween(Motion.BASE, easing = Motion.EaseOut)) +
                fadeIn(animationSpec = tween(Motion.FAST, easing = Motion.EaseOut)),
            exit = shrinkVertically(animationSpec = tween(Motion.FAST, easing = Motion.EaseOut)) +
                fadeOut(animationSpec = tween(Motion.EXIT))
        ) {
            ExpandedDetails(item = item, palette = palette)
        }
    }

    if (askDelete) DeleteDialog(item, onClose = { askDelete = false }, onDelete = onCancel)
}

/** A finished file: one tap opens it, everything else is in its menu. */
@Composable
private fun FinishedCard(
    item: DownloadItem,
    kind: FileKind,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    actions: DownloadActions,
    chosen: Boolean?,
    modifier: Modifier
) {
    val palette = LocalAmazePalette.current
    var details by rememberSaveable(item.id) { mutableStateOf(false) }
    AmazeCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = Spacing.md, end = Spacing.xs, top = 10.dp, bottom = 10.dp),
        onClick = { if (chosen != null) actions.select(item.id) else onOpen() },
        onClickLabel = if (chosen != null) "Select" else "Open",
        onLongClick = { actions.select(item.id) },
        onLongClickLabel = "Select",
        borderColor = if (chosen == true) palette.accent else palette.border
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (chosen == null) FileThumb(item, kind, 48.dp) else ChosenBadge(chosen, item.fileName, 48.dp)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, "Done", tint = palette.success, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = listOf(statusDetail(item), Format.hostOf(item.url)).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (chosen == null) DownloadMenu(
                item, actions,
                onShare = onShare,
                detailsOpen = details,
                onDetails = { details = !details },
                // Nothing but this list leads to a hidden file, so it cannot stay behind.
                onRemove = onRemove.takeUnless { item.hidden }
            )
        }
        AnimatedVisibility(
            visible = details && chosen == null,
            enter = expandVertically(animationSpec = tween(Motion.BASE, easing = Motion.EaseOut)) + fadeIn(animationSpec = tween(Motion.FAST)),
            exit = shrinkVertically(animationSpec = tween(Motion.FAST, easing = Motion.EaseOut)) + fadeOut(animationSpec = tween(Motion.EXIT))
        ) {
            Box(Modifier.padding(end = Spacing.sm)) { ExpandedDetails(item = item, palette = palette) }
        }
    }
}

/** Takes the place of the file's picture while downloads are being chosen. */
@Composable
private fun ChosenBadge(chosen: Boolean, name: String, size: Dp = 44.dp) {
    val palette = LocalAmazePalette.current
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = if (chosen) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = if (chosen) "$name is selected" else "$name is not selected",
            tint = if (chosen) palette.accent else palette.textTertiary,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
private fun DetailsToggle(expanded: Boolean, label: String, onClick: () -> Unit) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .heightIn(min = Spacing.touch)
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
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
                    height = 6.dp,
                    color = palette.download,
                    indeterminate = true
                )
                Spacer(Modifier.height(Spacing.sm))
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
                        Spacer(Modifier.width(Spacing.sm))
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
                    Spacer(Modifier.width(Spacing.sm))
                    Text(
                        text = if (total > 0) "${item.scanTested}/$total" else "${item.scanTested} tested",
                        style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                        color = palette.warning
                    )
                }
                Spacer(Modifier.height(Spacing.sm))
                AmazeProgressBar(
                    progress = fraction,
                    modifier = Modifier.fillMaxWidth(),
                    height = 6.dp,
                    color = palette.warning,
                    indeterminate = total <= 0
                )
                Spacer(Modifier.height(Spacing.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    if (!item.useProxies) {
                        StatusPill("Without proxies", palette.accent)
                    } else {
                        StatusPill("≥ ${Format.formatMbps(item.minProxySpeedMbps)} gate", palette.warning)
                        StatusPill("${item.proxiesFound} found", palette.accent)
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
                    height = 7.dp,
                    color = palette.download,
                    indeterminate = item.totalBytes <= 0L
                )
                Spacer(Modifier.height(Spacing.sm))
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
                        Spacer(Modifier.width(Spacing.sm))
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(palette.accent)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = Format.formatSpeed(item.speedBps),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                            color = palette.accent,
                            maxLines = 1
                        )
                    }
                }
                val left = if (item.totalBytes > 0L && item.speedBps > 0L) {
                    "${Format.formatEta((item.totalBytes - item.downloadedBytes).coerceAtLeast(0L) / item.speedBps)} left"
                } else null
                val note = listOfNotNull(left, item.statusMessage?.takeIf(String::isNotBlank)).joinToString(" · ")
                if (note.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        DownloadStatus.COMPLETED -> Unit

        DownloadStatus.PAUSED, DownloadStatus.WAITING, DownloadStatus.FAILED -> {
            Column {
                if (item.totalBytes > 0L) {
                    AmazeProgressBar(
                        progress = item.progressFraction,
                        modifier = Modifier.fillMaxWidth(),
                        height = 6.dp,
                        color = accent
                    )
                    Spacer(Modifier.height(Spacing.sm))
                }
                val summary = when {
                    item.totalBytes > 0L ->
                        "${(item.progressFraction * 100f).roundToInt()}% · ${Format.formatBytes(item.downloadedBytes)} of ${Format.formatBytes(item.totalBytes)}"
                    item.downloadedBytes > 0L ->
                        "${Format.formatBytes(item.downloadedBytes)} downloaded"
                    else -> if (item.status == DownloadStatus.FAILED) "No bytes were written" else "Ready to resume"
                }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
                text = "Lanes · ${lanes.size}",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary
            )
            Spacer(Modifier.weight(1f))
            if (hasDirect) LegendDot("Direct", palette.accent)
            if (hasProxy) {
                if (hasDirect) Spacer(Modifier.width(Spacing.sm))
                LegendDot("Proxy", palette.download)
            }
            if (hasFallback) {
                if (hasDirect || hasProxy) Spacer(Modifier.width(Spacing.sm))
                LegendDot("Fallback", palette.warning)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (lanes.size > 10) 2.dp else 3.dp)
        ) {
            lanes.forEach { lane ->
                val color = laneColor(lane, palette)
                val target = laneFraction(lane, item)
                val fraction by animateFloatAsState(
                    targetValue = target,
                    animationSpec = tween(durationMillis = Motion.BASE, easing = Motion.EaseOut),
                    label = "lane_fill_${lane.index}"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(palette.track)
                ) {
                    if (fraction > 0.001f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .clip(CircleShape)
                                .background(color)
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
        Spacer(Modifier.width(Spacing.xs))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = palette.textSecondary
        )
    }
}

@Composable
private fun ErrorBanner(message: String, palette: AmazePalette) {
    val shape = RoundedCornerShape(Radius.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.danger.copy(alpha = 0.10f))
            .border(1.dp, palette.danger.copy(alpha = 0.32f), shape)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = palette.danger,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = palette.danger,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ExpandedDetails(item: DownloadItem, palette: AmazePalette) {
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(Spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
        Spacer(Modifier.height(Spacing.md))
        // What one wants to know of a finished download comes before its lanes, of which there can be many.
        val finished = item.status == DownloadStatus.COMPLETED
        if (finished) {
            Text(
                text = when {
                    item.hidden -> "Hidden inside the app"
                    item.savedTo != null -> "Saved in ${item.savedTo}"
                    else -> "Saved on this phone"
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.success
            )
            if (item.averageSpeedBps > 0L) {
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = "Took ${Format.formatDuration(item.activeMs.coerceAtLeast(1_000L))} · ${Format.formatSpeed(item.averageSpeedBps)} on average",
                    style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                    color = palette.textSecondary
                )
            }
        }
        val proxiesUsed = item.lanes.sumOf { it.proxiesUsed }
        if (finished && proxiesUsed > 0) {
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "${item.proxyPercent}% came through $proxiesUsed ${if (proxiesUsed == 1) "proxy" else "proxies"}",
                style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                color = palette.textSecondary
            )
        }
        if (item.mobileBytes > 0L) {
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = "Boost: ${Format.formatBytes(item.mobileBytes)} came over mobile data",
                style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                color = palette.download
            )
        }
        if (finished || item.mobileBytes > 0L) Spacer(Modifier.height(Spacing.md))
        if (!finished || item.lanes.isNotEmpty()) {
            Text(
                text = "Lane breakdown",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                color = palette.textTertiary
            )
            Spacer(Modifier.height(Spacing.sm))
            if (item.lanes.isEmpty()) {
                Text(
                    text = "Lane details appear as soon as parts start moving.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            } else {
                item.lanes.forEachIndexed { index, lane ->
                    LaneDetailRow(item = item, lane = lane, palette = palette)
                    if (index < item.lanes.lastIndex) Spacer(Modifier.height(Spacing.sm))
                }
            }
        }
        if (item.multipart && !item.stream) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = "Chunk ${Format.formatBytes(item.chunkSize)} · ${item.completedChunks.size}/${item.totalChunks} parts written directly to the final file · speed gate ≥ ${Format.formatMbps(item.minProxySpeedMbps)}",
                style = MaterialTheme.typography.bodySmall.merge(TnumStyle),
                color = palette.textSecondary
            )
        }
        if (item.url.isNotBlank()) Spacer(Modifier.height(Spacing.sm))
        if (item.url.isNotBlank()) Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.md))
                .background(palette.inputBackground)
                .border(1.dp, palette.border, RoundedCornerShape(Radius.md))
                .padding(horizontal = Spacing.md, vertical = Spacing.sm)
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
        "${lane.chunksCompleted} ${if (lane.chunksCompleted == 1) "part" else "parts"} · ${Format.formatBytes(lane.bytesDownloaded)}"
    } else {
        Format.formatBytes(lane.bytesDownloaded)
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f))
                .border(1.dp, color.copy(alpha = 0.34f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = (lane.index + 1).toString(),
                style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                color = color
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        Column(Modifier.weight(1f)) {
            Text(
                text = lane.label,
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = primaryMetric,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                color = if (lane.alive) color else palette.danger,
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
    !lane.alive -> palette.danger
    lane.waiting -> palette.textTertiary
    lane.isFallback -> palette.warning
    lane.isDirect -> palette.accent
    else -> palette.download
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
    DownloadStatus.PROBING, DownloadStatus.QUEUED -> palette.accent
    DownloadStatus.SCANNING -> palette.warning
    DownloadStatus.DOWNLOADING -> palette.download
    DownloadStatus.PAUSED, DownloadStatus.WAITING -> palette.warning
    DownloadStatus.COMPLETED -> palette.success
    DownloadStatus.FAILED -> palette.danger
}

private fun statusDetail(item: DownloadItem): String = when (item.status) {
    DownloadStatus.PROBING -> "Reading file info"
    DownloadStatus.SCANNING -> "Hunting proxies ≥ ${Format.formatMbps(item.minProxySpeedMbps)}"
    DownloadStatus.QUEUED -> "Starting lanes"
    // The line below the bar tells how far these are.
    DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED, DownloadStatus.WAITING, DownloadStatus.FAILED -> ""
    DownloadStatus.COMPLETED -> "${Format.formatBytes(item.totalBytes)} · ${Format.formatDate(item.completedAt ?: item.createdAt)}"
}
