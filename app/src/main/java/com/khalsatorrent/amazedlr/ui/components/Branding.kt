package com.khalsatorrent.amazedlr.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun AuroraBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val palette = LocalAmazePalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(palette.background, palette.backgroundAlt, palette.background)
                )
            )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val mintCenter = Offset(w * 0.05f, h * 0.02f)
            val blueCenter = Offset(w * 1.02f, h * 0.26f)
            val violetCenter = Offset(w * 0.32f, h * 1.02f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.glowMint, palette.glowMint.copy(alpha = 0f)),
                    center = mintCenter,
                    radius = w * 0.95f
                ),
                radius = w * 0.95f,
                center = mintCenter
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.glowBlue, palette.glowBlue.copy(alpha = 0f)),
                    center = blueCenter,
                    radius = w * 0.85f
                ),
                radius = w * 0.85f,
                center = blueCenter
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.glowViolet, palette.glowViolet.copy(alpha = 0f)),
                    center = violetCenter,
                    radius = w * 1.0f
                ),
                radius = w * 1.0f,
                center = violetCenter
            )

            val step = 34.dp.toPx()
            var y = step
            while (y < h) {
                drawLine(
                    color = palette.grid,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f
                )
                y += step
            }
        }
        content()
    }
}

@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    glow: Boolean = false
) {
    val palette = LocalAmazePalette.current
    Canvas(modifier = modifier.size(size)) {
        val canvasW = this.size.width
        val canvasH = this.size.height
        val s = min(canvasW, canvasH)
        val topLeft = Offset((canvasW - s) / 2f, (canvasH - s) / 2f)
        val corner = CornerRadius(s * 0.30f, s * 0.30f)
        if (glow) {
            drawRoundRect(
                color = palette.accentMint.copy(alpha = 0.22f),
                topLeft = Offset(topLeft.x - s * 0.10f, topLeft.y - s * 0.06f),
                size = Size(s * 1.20f, s * 1.20f),
                cornerRadius = CornerRadius(s * 0.40f, s * 0.40f)
            )
        }
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = palette.gradientPrimary,
                start = topLeft,
                end = Offset(topLeft.x + s, topLeft.y + s)
            ),
            topLeft = topLeft,
            size = Size(s, s),
            cornerRadius = corner
        )
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color.White.copy(alpha = 0.30f), Color.Transparent),
                start = topLeft,
                end = Offset(topLeft.x + s * 0.7f, topLeft.y + s * 0.6f)
            ),
            topLeft = topLeft,
            size = Size(s, s),
            cornerRadius = corner
        )

        val ink = Color(0xFF06101D)
        val stroke = s * 0.085f
        val cx = topLeft.x + s * 0.5f
        val arrow = Path().apply {
            moveTo(cx, topLeft.y + s * 0.24f)
            lineTo(cx, topLeft.y + s * 0.62f)
            moveTo(topLeft.x + s * 0.32f, topLeft.y + s * 0.48f)
            lineTo(cx, topLeft.y + s * 0.66f)
            lineTo(topLeft.x + s * 0.68f, topLeft.y + s * 0.48f)
            moveTo(topLeft.x + s * 0.32f, topLeft.y + s * 0.78f)
            lineTo(topLeft.x + s * 0.68f, topLeft.y + s * 0.78f)
        }
        drawPath(
            path = arrow,
            color = ink,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val sparkX = topLeft.x + s * 0.74f
        val sparkY = topLeft.y + s * 0.24f
        val spark = Path().apply {
            moveTo(sparkX - s * 0.055f, sparkY)
            lineTo(sparkX + s * 0.055f, sparkY)
            moveTo(sparkX, sparkY - s * 0.055f)
            lineTo(sparkX, sparkY + s * 0.055f)
        }
        drawPath(
            path = spark,
            color = Color.White.copy(alpha = 0.95f),
            style = Stroke(width = s * 0.038f, cap = StrokeCap.Round)
        )
    }
}

@Composable
fun EmptyDownloadsArt(
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    val transition = rememberInfiniteTransition(label = "empty_art")
    val orbit by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(22000, easing = LinearEasing), RepeatMode.Restart),
        label = "orbit"
    )
    Canvas(modifier = modifier) {
        drawAuroraDownloadMotif(palette = palette, orbitDegrees = orbit, active = false)
    }
}

@Composable
fun ProxyRadar(
    modifier: Modifier = Modifier,
    active: Boolean,
    foundCount: Int
) {
    val palette = LocalAmazePalette.current
    val transition = rememberInfiniteTransition(label = "radar")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "spin"
    )
    Canvas(modifier = modifier) {
        drawRadar(palette = palette, rotation = if (active) spin else 28f, active = active, foundCount = foundCount)
    }
}

private fun DrawScope.drawAuroraDownloadMotif(
    palette: AmazePalette,
    orbitDegrees: Float,
    active: Boolean
) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val cy = h * 0.50f
    val unit = min(w, h)
    val bigR = unit * 0.36f

    // Outer orbit ring with gradient stroke.
    drawCircle(
        brush = Brush.sweepGradient(
            colors = palette.gradientAurora + palette.gradientAurora.first(),
            center = Offset(cx, cy)
        ),
        radius = bigR,
        center = Offset(cx, cy),
        alpha = 0.45f,
        style = Stroke(width = unit * 0.012f)
    )
    drawCircle(
        brush = Brush.sweepGradient(
            colors = palette.gradientAurora + palette.gradientAurora.first(),
            center = Offset(cx, cy)
        ),
        radius = bigR * 0.70f,
        center = Offset(cx, cy),
        alpha = 0.32f,
        style = Stroke(
            width = unit * 0.008f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(unit * 0.025f, unit * 0.03f))
        )
    )

    // Orbiting proxy nodes.
    val nodeColors = listOf(palette.accentMint, palette.accentAmber, palette.accentCyan, palette.accentViolet)
    for (i in 0 until 4) {
        val angle = Math.toRadians((orbitDegrees + i * 97f + 20f).toDouble())
        val radius = if (i % 2 == 0) bigR else bigR * 0.70f
        val px = cx + cos(angle).toFloat() * radius
        val py = cy + sin(angle).toFloat() * radius
        val color = nodeColors[i]
        drawCircle(color = color.copy(alpha = 0.18f), radius = unit * 0.042f, center = Offset(px, py))
        drawCircle(color = color, radius = unit * 0.018f, center = Offset(px, py))
    }

    // Central gradient tile.
    val tile = unit * 0.325f
    val tileTopLeft = Offset(cx - tile / 2f, cy - tile / 2f)
    drawRoundRect(
        color = palette.accentMint.copy(alpha = 0.14f),
        topLeft = Offset(tileTopLeft.x - tile * 0.12f, tileTopLeft.y - tile * 0.06f),
        size = Size(tile * 1.24f, tile * 1.24f),
        cornerRadius = CornerRadius(tile * 0.42f, tile * 0.42f)
    )
    rotate(degrees = -6f, pivot = Offset(cx, cy)) {
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = palette.gradientPrimary,
                start = tileTopLeft,
                end = Offset(tileTopLeft.x + tile, tileTopLeft.y + tile)
            ),
            topLeft = tileTopLeft,
            size = Size(tile, tile),
            cornerRadius = CornerRadius(tile * 0.28f, tile * 0.28f)
        )
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color.White.copy(alpha = 0.32f), Color.Transparent),
                start = tileTopLeft,
                end = Offset(tileTopLeft.x + tile * 0.7f, tileTopLeft.y + tile * 0.6f)
            ),
            topLeft = tileTopLeft,
            size = Size(tile, tile),
            cornerRadius = CornerRadius(tile * 0.28f, tile * 0.28f)
        )
        val ink = Color(0xFF06101D)
        val diagonal = tile * 0.48f
        val arrow = Path().apply {
            moveTo(cx, tileTopLeft.y + tile * 0.22f)
            lineTo(cx, tileTopLeft.y + tile * 0.60f)
            moveTo(tileTopLeft.x + tile * 0.31f, tileTopLeft.y + tile * 0.45f)
            lineTo(cx, tileTopLeft.y + tile * 0.64f)
            lineTo(tileTopLeft.x + tile * 0.69f, tileTopLeft.y + tile * 0.45f)
            moveTo(tileTopLeft.x + tile * 0.31f, tileTopLeft.y + tile * 0.76f)
            lineTo(tileTopLeft.x + tile * 0.69f, tileTopLeft.y + tile * 0.76f)
        }
        drawPath(
            path = arrow,
            color = ink,
            style = Stroke(width = diagonal * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        val sx = tileTopLeft.x + tile * 0.76f
        val sy = tileTopLeft.y + tile * 0.22f
        drawLine(Color.White, Offset(sx - tile * 0.055f, sy), Offset(sx + tile * 0.055f, sy), strokeWidth = tile * 0.035f, cap = StrokeCap.Round)
        drawLine(Color.White, Offset(sx, sy - tile * 0.055f), Offset(sx, sy + tile * 0.055f), strokeWidth = tile * 0.035f, cap = StrokeCap.Round)
    }

    // Parallel lane bars beneath the motif.
    val barCount = 7
    val barGap = unit * 0.026f
    val barWidth = unit * 0.044f
    val totalBarsWidth = barCount * barWidth + (barCount - 1) * barGap
    val startX = cx - totalBarsWidth / 2f
    val baseY = h - unit * 0.035f
    val heights = floatArrayOf(0.12f, 0.24f, 0.17f, 0.34f, 0.22f, 0.29f, 0.14f)
    for (i in 0 until barCount) {
        val barHeight = unit * heights[i]
        drawRoundRect(
            color = palette.gradientAurora[i % palette.gradientAurora.size].copy(alpha = if (i == 3) 0.95f else 0.55f),
            topLeft = Offset(startX + i * (barWidth + barGap), baseY - barHeight),
            size = Size(barWidth, barHeight),
            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
        )
    }
}

private fun DrawScope.drawRadar(
    palette: AmazePalette,
    rotation: Float,
    active: Boolean,
    foundCount: Int
) {
    val s = min(size.width, size.height)
    val center = Offset(size.width / 2f, size.height / 2f)
    val maxR = s * 0.44f

    // Soft dish backdrop.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.accentCyan.copy(alpha = 0.16f), Color.Transparent),
            center = center,
            radius = maxR
        ),
        radius = maxR,
        center = center
    )

    val ringAlpha = if (palette.isDark) 0.32f else 0.40f
    for (i in 1..3) {
        drawCircle(
            color = palette.accentCyan.copy(alpha = ringAlpha * (0.55f + i * 0.12f)),
            radius = maxR * i / 3f,
            center = center,
            style = Stroke(width = s * 0.012f)
        )
    }
    drawLine(
        color = palette.accentCyan.copy(alpha = ringAlpha * 0.6f),
        start = Offset(center.x - maxR, center.y),
        end = Offset(center.x + maxR, center.y),
        strokeWidth = s * 0.009f
    )
    drawLine(
        color = palette.accentCyan.copy(alpha = ringAlpha * 0.6f),
        start = Offset(center.x, center.y - maxR),
        end = Offset(center.x, center.y + maxR),
        strokeWidth = s * 0.009f
    )

    if (active) {
        rotate(degrees = rotation, pivot = center) {
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.Transparent,
                        palette.accentMint.copy(alpha = 0.05f),
                        palette.accentMint.copy(alpha = 0.42f)
                    ),
                    center = center
                ),
                radius = maxR,
                center = center
            )
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(palette.accentMint.copy(alpha = 0.0f), palette.accentMint),
                    start = center,
                    end = Offset(center.x + maxR, center.y)
                ),
                start = center,
                end = Offset(center.x + maxR, center.y),
                strokeWidth = s * 0.018f,
                cap = StrokeCap.Round
            )
        }
    }

    val blipAngles = floatArrayOf(32f, 148f, 238f, 312f, 78f)
    val blipRadii = floatArrayOf(0.82f, 0.56f, 0.74f, 0.42f, 0.90f)
    val colors = listOf(palette.accentMint, palette.accentAmber, palette.accentCyan, palette.accentViolet, palette.accentMint)
    val blips = if (active) {
        maxOf(1, foundCount.coerceAtMost(5))
    } else {
        foundCount.coerceIn(0, 5)
    }
    for (i in 0 until blips) {
        val angle = Math.toRadians(blipAngles[i].toDouble())
        val r = maxR * blipRadii[i]
        val p = Offset(center.x + cos(angle).toFloat() * r, center.y + sin(angle).toFloat() * r)
        val color = colors[i]
        drawCircle(color = color.copy(alpha = 0.24f), radius = s * 0.055f, center = p)
        drawCircle(color = color, radius = s * 0.022f, center = p)
    }

    drawCircle(color = palette.accentMint.copy(alpha = 0.30f), radius = s * 0.07f, center = center)
    drawCircle(color = palette.accentMint, radius = s * 0.03f, center = center)
}
