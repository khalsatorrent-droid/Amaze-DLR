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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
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
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.GlassCard
import com.khalsatorrent.amazedlr.ui.components.GradientButton
import com.khalsatorrent.amazedlr.ui.components.InfoRow
import com.khalsatorrent.amazedlr.ui.components.OutlinedActionButton
import com.khalsatorrent.amazedlr.ui.components.ProxyRadar
import com.khalsatorrent.amazedlr.ui.components.SectionTitle
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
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
                    text = "Proxy pool",
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = "Proxifly + IPLocate live feeds · speed-tested before every use",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill("≥ ${Format.formatMbps(gate)}", palette.accentAmber)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                        "Sorted by measured throughput · cached up to 20 minutes, always re-tested"
                    },
                    modifier = Modifier.padding(top = 2.dp)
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
                GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
                    Text(
                        text = "HOW THE GATE WORKS",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                        color = palette.accentCyan
                    )
                    Spacer(Modifier.height(14.dp))
                    InfoRow(
                        icon = Icons.Rounded.CloudQueue,
                        title = "1 · Live Proxifly + IPLocate feeds",
                        subtitle = "Proxifly contributes HTTP, SOCKS5 and SOCKS4 entries with anonymity ratings; IPLocate adds a larger HTTP, SOCKS5 and SOCKS4 pool refreshed every 30 minutes. Every feed is reshuffled on each scan, so you never hammer the same dead list.",
                        tint = palette.accentMint
                    )
                    Spacer(Modifier.height(13.dp))
                    InfoRow(
                        icon = Icons.Rounded.Bolt,
                        title = "2 · Real Range speed test",
                        subtitle = "Each candidate must return HTTP 206 with the exact byte range and sustain at least ${Format.formatMbps(gate)} over a 256 KiB test against the file you are downloading.",
                        tint = palette.accentCyan
                    )
                    Spacer(Modifier.height(13.dp))
                    InfoRow(
                        icon = Icons.Rounded.Shield,
                        title = "3 · Freshness and diversity",
                        subtitle = "Warm results are re-tested first, never trusted blindly. Lanes are spread across different /16 subnets so one flaky host cannot take down several lanes at once.",
                        tint = palette.accentViolet
                    )
                    Spacer(Modifier.height(13.dp))
                    InfoRow(
                        icon = Icons.Rounded.CheckCircle,
                        title = "4 · Honest fallback",
                        subtitle = "Free proxies are volatile. When fewer than ${(settings.connections - 1)} qualify, unused lanes become amber direct-fallback lanes instead of pretending a slow proxy is fast.",
                        tint = palette.accentAmber
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedActionButton(
                            text = "Proxifly list",
                            onClick = { openUrl(Links.PROXIFLY_SOURCE) },
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedActionButton(
                            text = "IPLocate list",
                            onClick = { openUrl(Links.IPLOCATE_SOURCE) },
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            modifier = Modifier.weight(1f)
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
        "Pull free proxies from Proxifly and IPLocate and keep only the ones that sustain ${Format.formatMbps(gate)} against a real file with a 256 KiB Range request."
    }
    val shape = RoundedCornerShape(28.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(palette.heroTop, palette.heroBottom)))
            .border(
                1.dp,
                Brush.linearGradient(listOf(palette.cardBorderTop, palette.cardBorderBottom)),
                shape
            )
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "PROXY SCANNER",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.25.sp),
                    color = if (scan.active) palette.accentAmber else palette.accentCyan
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.textPrimary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            ProxyRadar(
                modifier = Modifier.size(118.dp),
                active = scan.active,
                foundCount = max(foundCount, if (scan.active) 1 else 0)
            )
        }

        if (scan.active || scan.totalCandidates > 0 || scan.tested > 0) {
            Spacer(Modifier.height(14.dp))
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
                    color = if (foundCount > 0) palette.accentMint else palette.accentAmber,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(7.dp))
            AmazeProgressBar(
                progress = if (scan.totalCandidates > 0) scan.tested.toFloat() / scan.totalCandidates.toFloat() else 0f,
                modifier = Modifier.fillMaxWidth(),
                height = 7.dp,
                colors = if (scan.active) palette.gradientWarm else palette.gradientPrimary,
                indeterminate = scan.active && scan.totalCandidates <= 0
            )
        }

        Spacer(Modifier.height(14.dp))
        GradientButton(
            text = if (scan.active) "Scanning…" else "Scan now",
            onClick = onScan,
            icon = Icons.Rounded.Refresh,
            enabled = !scan.active,
            height = 46.dp,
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
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProxyStat(
                value = foundCount.toString(),
                label = "QUALIFYING",
                color = palette.accentMint,
                modifier = Modifier.weight(1f)
            )
            StatDivider(palette)
            ProxyStat(
                value = if (bestSpeed > 0.0) Format.formatMbps(bestSpeed) else "—",
                label = "BEST MEASURED",
                color = palette.accentCyan,
                modifier = Modifier.weight(1.2f)
            )
            StatDivider(palette)
            ProxyStat(
                value = "≥ ${Format.formatMbps(gate)}",
                label = "SPEED GATE",
                color = palette.accentAmber,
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
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, letterSpacing = 0.7.sp),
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
            .height(30.dp)
            .background(palette.cardBorderTop)
    )
}

@Composable
private fun EmptyProxyCard(
    scan: ProxyScanState,
    gate: Double,
    onScan: () -> Unit,
    palette: AmazePalette
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ProxyRadar(
                modifier = Modifier.size(136.dp),
                active = scan.active,
                foundCount = 0
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (scan.active) "Listening for fast proxies…" else "No qualifying proxies yet",
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = scan.message ?: "Free proxies churn constantly and most cannot hold ${Format.formatMbps(gate)}. Amaze DLR never lowers the bar — amber direct-fallback lanes keep downloads moving when the free lists come up short.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            if (!scan.active) {
                Spacer(Modifier.height(14.dp))
                GradientButton(
                    text = "Run a fresh scan",
                    onClick = onScan,
                    icon = Icons.Rounded.Refresh,
                    height = 46.dp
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
        "socks5" -> palette.accentCyan
        "http" -> palette.accentMint
        "socks4" -> palette.accentAmber
        else -> palette.textSecondary
    }
    val quality = (proxy.speedMbps / maxSpeed).toFloat().coerceIn(0.07f, 1f)
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp),
        shape = RoundedCornerShape(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(protocolColor.copy(alpha = 0.14f))
                    .border(1.dp, protocolColor.copy(alpha = 0.30f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = Format.protocolLabel(proxy.protocol),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.2.sp, fontWeight = FontWeight.Bold),
                    color = protocolColor,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = proxy.displayHost,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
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
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = Format.formatMbps(proxy.speedMbps),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                    color = palette.accentMint,
                    maxLines = 1
                )
                Text(
                    text = "${proxy.latencyMs} ms for 256 KiB",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
                    color = palette.textTertiary,
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        AmazeProgressBar(
            progress = quality,
            modifier = Modifier.fillMaxWidth(),
            height = 4.dp,
            colors = listOf(protocolColor.copy(alpha = 0.70f), protocolColor),
            trackColor = palette.track
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "clears the ${Format.formatMbps(gate)} gate",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
                color = palette.textTertiary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "score ${proxy.score}",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).merge(TnumStyle),
                color = palette.textTertiary
            )
        }
    }
}
