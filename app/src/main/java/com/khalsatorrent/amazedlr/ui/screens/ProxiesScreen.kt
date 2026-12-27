package com.khalsatorrent.amazedlr.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.Links
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.ProxyScanState
import com.khalsatorrent.amazedlr.ui.components.AmazeCard
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.ProxyRadar
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.SectionTitle
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlin.math.max

@Composable
fun ProxiesScreen(
    settings: AppSettings,
    scan: ProxyScanState,
    onScan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    val uriHandler = LocalUriHandler.current
    val found = scan.found.sortedByDescending { it.speedMbps }
    val bestSpeed = scan.bestSpeedMbps
    val maxSpeed = max(found.maxOfOrNull { it.speedMbps } ?: 0.0, settings.minProxySpeedMbps * 1.25)
    val gate = settings.minProxySpeedMbps
    val openUrl: (String) -> Unit = { url ->
        try {
            uriHandler.openUri(url)
        } catch (_: Exception) {
            // No browser available; the URLs are also visible in Settings and README.
        }
    }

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
                    text = "Proxy pool",
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = "Proxifly + IPLocate live feeds, speed-tested before every use",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(Spacing.sm))
            StatusPill("≥ ${Format.formatMbps(gate)} gate", palette.warning)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            item(key = "scanner") {
                ScannerHeroCard(
                    scan = scan,
                    gate = gate,
                    onScan = onScan,
                    palette = palette
                )
            }

            item(key = "stats") {
                ScanStatsCard(
                    foundCount = found.size,
                    bestSpeed = bestSpeed,
                    gate = gate,
                    palette = palette
                )
            }

            item(key = "validated_header") {
                SectionTitle(
                    title = "Validated proxies",
                    subtitle = if (found.isEmpty()) {
                        "Proxies appear here only after they pass the speed gate"
                    } else {
                        "Sorted by measured speed · cached up to 20 minutes, always re-tested"
                    },
                    modifier = Modifier.padding(top = Spacing.xs)
                )
            }

            if (found.isEmpty()) {
                item(key = "validated_empty") {
                    EmptyProxyCard(
                        scan = scan,
                        gate = gate,
                        onScan = onScan,
                        palette = palette
                    )
                }
            } else {
                items(items = found, key = { it.url }) { proxy ->
                    ProxyCard(
                        proxy = proxy,
                        maxSpeed = maxSpeed,
                        gate = gate,
                        palette = palette
                    )
                }
            }

            item(key = "how") {
                AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
                    Text(
                        text = "How the gate works",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.CloudQueue,
                        title = "1 · Live Proxifly + IPLocate feeds",
                        subtitle = "Proxifly contributes HTTP, HTTPS, SOCKS5 and SOCKS4 entries with anonymity ratings; IPLocate adds a larger HTTP, SOCKS5 and SOCKS4 pool refreshed every 30 minutes. Each scan tries every kind of proxy and quickly shifts towards the lists that are working best right now.",
                        tint = palette.accent
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.Bolt,
                        title = "2 · Real Range speed test",
                        subtitle = "The app knocks at 100 addresses at a time. Those that answer must then deliver a real part of your file at ${Format.formatMbps(gate)} or more. Test and download are one, so nothing is wasted.",
                        tint = palette.download
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.Shield,
                        title = "3 · Freshness and diversity",
                        subtitle = "Proxies are remembered for a day with the speed they really delivered, and tried first. Slow ones make room for faster ones during a download. Lanes are spread across different /16 subnets so one flaky host cannot take down several lanes at once.",
                        tint = palette.violet
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.CheckCircle,
                        title = "4 · Honest fallback",
                        subtitle = "Free proxies are volatile. When fewer than ${(settings.connections - 1)} qualify, unused lanes become amber direct-fallback lanes instead of pretending a slow proxy is fast.",
                        tint = palette.warning
                    )
                    Spacer(Modifier.height(Spacing.md))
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
                }
            }
        }
    }
}

@Composable
private fun ScannerHeroCard(
    scan: ProxyScanState,
    gate: Double,
    onScan: () -> Unit,
    palette: AmazePalette
) {
    val foundCount = scan.found.size
    val title = when {
        scan.active && scan.phase.isNotBlank() -> scan.phase
        scan.phase == "Warm pool" -> "Warm pool on standby"
        scan.phase == "Ready" -> "Fast proxies ready"
        scan.phase == "No fast proxies" -> "None passed the gate"
        scan.phase == "Feed unavailable" -> "Proxy feeds unreachable"
        scan.phase == "Scan failed" -> "Scan failed"
        scan.found.isNotEmpty() -> "Fast proxies ready"
        scan.finishedAt != null -> "Scan complete"
        else -> "Find fast proxies"
    }
    val message = scan.message ?: if (scan.active) {
        "Running parallel Range speed tests — any proxy below ${Format.formatMbps(gate)} is dropped the moment it fails."
    } else if (foundCount > 0) {
        "$foundCount validated prox${if (foundCount == 1) "y" else "ies"} ready. Each one clears the ${Format.formatMbps(gate)} gate and is re-tested before a download uses it."
    } else {
        "Pull free proxies from Proxifly and IPLocate and keep only the ones that sustain ${Format.formatMbps(gate)} on a real file."
    }

    AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Proxy scanner",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    StatusPill(
                        text = if (scan.active) "Scanning" else if (foundCount > 0) "Ready" else "Idle",
                        color = if (scan.active) palette.warning else if (foundCount > 0) palette.accent else palette.textSecondary
                    )
                }
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.textPrimary
                )
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(Spacing.sm))
            ProxyRadar(
                modifier = Modifier.size(112.dp),
                active = scan.active,
                foundCount = max(foundCount, if (scan.active) 1 else 0)
            )
        }

        if (scan.active || scan.totalCandidates > 0 || scan.tested > 0) {
            Spacer(Modifier.height(Spacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Tested ${scan.tested}/${if (scan.totalCandidates > 0) scan.totalCandidates.toString() else "…"}",
                    style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "found $foundCount${if (scan.target > 0) "/${scan.target}" else ""} · ${Format.formatDuration(scan.elapsedMs)}",
                    style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                    color = if (foundCount > 0) palette.accent else palette.warning,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(Spacing.sm))
            AmazeProgressBar(
                progress = if (scan.totalCandidates > 0) scan.tested.toFloat() / scan.totalCandidates.toFloat() else 0f,
                modifier = Modifier.fillMaxWidth(),
                height = 6.dp,
                color = if (scan.active) palette.warning else palette.download,
                indeterminate = scan.active && scan.totalCandidates <= 0
            )
        }

        Spacer(Modifier.height(Spacing.md))
        PrimaryButton(
            text = if (scan.active) "Scanning…" else "Scan now",
            onClick = onScan,
            icon = Icons.Rounded.Refresh,
            enabled = !scan.active,
            height = 48.dp,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ScanStatsCard(
    foundCount: Int,
    bestSpeed: Double,
    gate: Double,
    palette: AmazePalette
) {
    AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProxyStat(
                value = foundCount.toString(),
                label = "QUALIFYING",
                color = palette.accent,
                modifier = Modifier.weight(1f)
            )
            StatDivider(palette)
            ProxyStat(
                value = if (bestSpeed > 0.0) Format.formatMbps(bestSpeed) else "—",
                label = "BEST MEASURED",
                color = palette.download,
                modifier = Modifier.weight(1.2f)
            )
            StatDivider(palette)
            ProxyStat(
                value = "≥ ${Format.formatMbps(gate)}",
                label = "SPEED GATE",
                color = palette.warning,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ProxyStat(
    value: String,
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
            color = color,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, letterSpacing = 0.6.sp),
            color = palette.textTertiary,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun StatDivider(palette: AmazePalette) {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(28.dp)
            .background(palette.border)
    )
}

@Composable
private fun EmptyProxyCard(
    scan: ProxyScanState,
    gate: Double,
    onScan: () -> Unit,
    palette: AmazePalette
) {
    AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ProxyRadar(
                modifier = Modifier.size(124.dp),
                active = scan.active,
                foundCount = 0
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = if (scan.active) "Listening for fast proxies…" else "No qualifying proxies yet",
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = scan.message ?: "Free proxies churn constantly and most cannot hold ${Format.formatMbps(gate)}. Amaze DLR never lowers the bar — amber direct-fallback lanes keep downloads moving when the free lists come up short.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                textAlign = TextAlign.Center
            )
            if (!scan.active) {
                Spacer(Modifier.height(Spacing.md))
                PrimaryButton(
                    text = "Run a fresh scan",
                    onClick = onScan,
                    icon = Icons.Rounded.Refresh,
                    height = 48.dp
                )
            }
        }
    }
}

@Composable
private fun ProxyCard(
    proxy: ProxyCandidate,
    maxSpeed: Double,
    gate: Double,
    palette: AmazePalette
) {
    val protocolColor = when (proxy.protocol.lowercase()) {
        "socks5" -> palette.download
        "http" -> palette.accent
        "socks4" -> palette.warning
        else -> palette.textSecondary
    }
    val quality = (proxy.speedMbps / maxSpeed).toFloat().coerceIn(0.07f, 1f)
    AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(protocolColor.copy(alpha = 0.14f))
                    .border(1.dp, protocolColor.copy(alpha = 0.34f), RoundedCornerShape(Radius.sm)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = Format.protocolLabel(proxy.protocol),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold).merge(TnumStyle),
                    color = protocolColor,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = proxy.displayHost,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold).merge(TnumStyle),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append(Format.countryLabel(proxy.country))
                        proxy.city?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                        append(" · ${proxy.source}")
                        append(" · ${proxy.anonymity}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(Spacing.sm))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = Format.formatMbps(proxy.speedMbps),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                    color = palette.accent,
                    maxLines = 1
                )
                Text(
                    text = "${proxy.latencyMs} ms to first byte",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
                    color = palette.textTertiary,
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.height(Spacing.sm))
        AmazeProgressBar(
            progress = quality,
            modifier = Modifier.fillMaxWidth(),
            height = 4.dp,
            color = protocolColor,
            trackColor = palette.track
        )
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = "Clears the ${Format.formatMbps(gate)} gate",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = palette.textTertiary
        )
    }
}
