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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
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
import com.khalsatorrent.amazedlr.ui.components.FoldCard
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.ProxyRadar
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.SectionTitle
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
    onUseProxies: () -> Unit,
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
                    text = "Proxies",
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = if (settings.useProxies) "Free ones, speed-tested before every use" else "Off. Downloads connect directly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            if (!settings.useProxies) item(key = "off") {
                AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
                    Text("Proxies are switched off", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Spacer(Modifier.height(Spacing.xs))
                    Text("They help with servers that slow down each address.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Spacer(Modifier.height(Spacing.md))
                    SecondaryButton("Switch them on", onUseProxies, Modifier.fillMaxWidth())
                }
            }
            item(key = "scanner") {
                ScannerHeroCard(
                    scan = scan,
                    gate = gate,
                    onScan = onScan,
                    palette = palette
                )
            }

            if (found.isNotEmpty()) {
                item(key = "validated_header") {
                    SectionTitle(
                        title = if (found.size == 1) "1 fast proxy" else "${found.size} fast proxies",
                        subtitle = "The fastest reaches ${Format.formatMbps(bestSpeed)}. Each one is tested again before it is used.",
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                }
                items(items = found, key = { it.url }) { proxy ->
                    ProxyCard(
                        proxy = proxy,
                        maxSpeed = maxSpeed,
                        palette = palette
                    )
                }
            }

            item(key = "how") {
                FoldCard("How proxies are chosen") {
                    InfoRow(
                        icon = Icons.Rounded.CloudQueue,
                        title = "Seven live lists",
                        subtitle = "Proxies that several lists name go first, because they work far more often.",
                        tint = palette.accent
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.Bolt,
                        title = "A speed test on your file",
                        subtitle = "Each one has to deliver a real part of your file at ${Format.formatMbps(gate)} or more. That part is kept, so the test costs nothing.",
                        tint = palette.download
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.Shield,
                        title = "Always fresh",
                        subtitle = "Most free proxies stop within minutes. Those in reserve are asked again every 45 seconds, and the ones that last are preferred.",
                        tint = palette.violet
                    )
                    Spacer(Modifier.height(Spacing.md))
                    InfoRow(
                        icon = Icons.Rounded.CheckCircle,
                        title = "Never slower than direct",
                        subtitle = "When too few proxies are fast enough, the lanes connect directly.",
                        tint = palette.warning
                    )
                    Spacer(Modifier.height(Spacing.md))
                    SecondaryButton(
                        text = "See the proxy lists",
                        onClick = { openUrl(Links.PROXY_LISTS) },
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        modifier = Modifier.fillMaxWidth()
                    )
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
        scan.phase == "Warm pool" -> "Fast proxies ready"
        scan.phase == "Ready" -> "Fast proxies ready"
        scan.phase == "No fast proxies" -> "None were fast enough"
        scan.phase == "Feed unavailable" -> "The lists cannot be reached"
        scan.phase == "Scan failed" -> "Scan failed"
        scan.found.isNotEmpty() -> "Fast proxies ready"
        scan.finishedAt != null -> "Scan complete"
        else -> "Find fast proxies"
    }
    val message = scan.message ?: if (scan.active) {
        "Testing many at once. Those below ${Format.formatMbps(gate)} are dropped."
    } else if (foundCount > 0) {
        "$foundCount ready for the next download."
    } else {
        "Looks through seven free lists and keeps those that reach ${Format.formatMbps(gate)}. Downloads also do this by themselves."
    }

    AmazeCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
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
private fun ProxyCard(
    proxy: ProxyCandidate,
    maxSpeed: Double,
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
    }
}
