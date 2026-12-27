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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.ui.theme.AmazePalette
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Motion
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Flat screen background: one solid fill plus a faint pixel dot grid.
 * No glows, no gradients, nothing that competes with the content.
 */
@Composable
fun AmazeBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val palette = LocalAmazePalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val step = 28.dp.toPx()
            val dot = 1.5.dp.toPx()
            val color = palette.textPrimary.copy(alpha = if (palette.isDark) 0.05f else 0.045f)
            var y = step / 2f
            while (y < size.height) {
                var x = step / 2f
                while (x < size.width) {
                    drawRect(color = color, topLeft = Offset(x - dot / 2f, y - dot / 2f), size = Size(dot, dot))
                    x += step
                }
                y += step
            }
        }
        content()
    }
}

/** Flat tile mark with a download arrow and a small plus. [glow] draws an active outline ring. */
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
        val corner = CornerRadius(s * 0.26f, s * 0.26f)
        if (glow) {
            drawRoundRect(
                color = palette.accent.copy(alpha = 0.55f),
                topLeft = Offset(topLeft.x - s * 0.07f, topLeft.y - s * 0.07f),
                size = Size(s * 1.14f, s * 1.14f),
                cornerRadius = CornerRadius(s * 0.32f, s * 0.32f),
                style = Stroke(width = s * 0.055f)
            )
        }
        drawRoundRect(
            color = palette.accent,
            topLeft = topLeft,
            size = Size(s, s),
            cornerRadius = corner
        )

        val ink = palette.onAccent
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
            color = ink,
            style = Stroke(width = s * 0.036f, cap = StrokeCap.Round)
        )
    }
}

/**
 * Empty-state drawing: a pixel download arrow in a flat tile, a few spare pixels and a row of
 * lane blocks. It is a still picture, so nothing waits on an animation.
 */
@Composable
fun EmptyDownloadsArt(
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    Canvas(modifier = modifier) {
        drawEmptyMotif(palette)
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
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = Motion.LOOP, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spin"
    )
    Canvas(modifier = modifier) {
        drawRadar(palette = palette, rotation = if (active) spin else 28f, active = active, foundCount = foundCount)
    }
}

private fun DrawScope.drawEmptyMotif(palette: AmazePalette) {
    val w = size.width
    val h = size.height
    val unit = min(w / 16f, h / 13f)
    val cx = w / 2f
    val cy = h * 0.47f
    val pixel = unit * 0.72f
    val gap = unit * 0.10f

    // Main download tile.
    val tileSide = unit * 6.8f
    val tileTop = Offset(cx - tileSide / 2f, cy - tileSide / 2f)
    drawRoundRect(
        color = palette.accent,
        topLeft = tileTop,
        size = Size(tileSide, tileSide),
        cornerRadius = CornerRadius(unit * 1.2f, unit * 1.2f)
    )

    // Pixel arrow: a 5 by 5 grid, drawn as whole squares.
    val arrow = arrayOf(
        "..X..",
        "..X..",
        "XXXXX",
        ".XXX.",
        "..X.."
    )
    val gridSide = 5 * pixel + 4 * gap
    val gridLeft = cx - gridSide / 2f
    val gridTop = cy - gridSide / 2f
    for (row in arrow.indices) {
        for (col in arrow[row].indices) {
            if (arrow[row][col] == 'X') {
                drawRect(
                    color = palette.onAccent,
                    topLeft = Offset(gridLeft + col * (pixel + gap), gridTop + row * (pixel + gap)),
                    size = Size(pixel, pixel)
                )
            }
        }
    }

    // Spare pixels around the tile in role colours.
    val spare = pixel * 0.78f
    drawRect(
        color = palette.download,
        topLeft = Offset(cx + tileSide / 2f + unit * 0.9f, cy - tileSide / 2f + unit * 0.3f),
        size = Size(spare, spare)
    )
    drawRect(
        color = palette.violet,
        topLeft = Offset(cx - tileSide / 2f - unit * 1.7f, cy - tileSide / 2f + unit * 1.3f),
        size = Size(spare, spare)
    )
    drawRect(
        color = palette.warning,
        topLeft = Offset(cx - tileSide / 2f - unit * 1.1f, cy + tileSide / 2f - unit * 1.6f),
        size = Size(spare, spare)
    )
    drawRect(
        color = palette.controlBorder,
        topLeft = Offset(cx + tileSide / 2f + unit * 0.6f, cy + tileSide / 2f - unit * 1.1f),
        size = Size(spare, spare)
    )

    // Lane blocks under the tile.
    val heights = floatArrayOf(0.5f, 0.85f, 1.2f, 0.7f, 1.0f)
    val colors = listOf(palette.accent, palette.download, palette.violet, palette.download, palette.accent)
    val barWidth = unit * 0.56f
    val barGap = unit * 0.36f
    val totalWidth = heights.size * barWidth + (heights.size - 1) * barGap
    val startX = cx - totalWidth / 2f
    val baseY = cy + tileSide / 2f + unit * 1.15f
    for (i in heights.indices) {
        val barHeight = unit * heights[i]
        drawRoundRect(
            color = colors[i],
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
    val ringColor = palette.controlBorder.copy(alpha = if (palette.isDark) 0.55f else 0.6f)

    // Rings and crosshair.
    for (i in 1..3) {
        drawCircle(
            color = ringColor,
            radius = maxR * i / 3f,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
    }
    drawLine(color = ringColor, start = Offset(center.x - maxR, center.y), end = Offset(center.x + maxR, center.y), strokeWidth = 1.dp.toPx())
    drawLine(color = ringColor, start = Offset(center.x, center.y - maxR), end = Offset(center.x, center.y + maxR), strokeWidth = 1.dp.toPx())

    if (active) {
        rotate(degrees = rotation, pivot = center) {
            drawLine(
                color = palette.accent.copy(alpha = 0.30f),
                start = center,
                end = Offset(center.x + maxR, center.y),
                strokeWidth = maxR * 0.22f,
                cap = StrokeCap.Butt
            )
            drawLine(
                color = palette.accent,
                start = center,
                end = Offset(center.x + maxR, center.y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }

    val blipAngles = floatArrayOf(32f, 148f, 238f, 312f, 78f)
    val blipRadii = floatArrayOf(0.82f, 0.56f, 0.74f, 0.42f, 0.90f)
    val colors = listOf(palette.accent, palette.warning, palette.download, palette.violet, palette.accent)
    val blips = if (active) maxOf(1, foundCount.coerceAtMost(5)) else foundCount.coerceIn(0, 5)
    for (i in 0 until blips) {
        val angle = Math.toRadians(blipAngles[i].toDouble())
        val r = maxR * blipRadii[i]
        val p = Offset(center.x + cos(angle).toFloat() * r, center.y + sin(angle).toFloat() * r)
        val side = s * 0.055f
        drawRect(color = colors[i], topLeft = Offset(p.x - side / 2f, p.y - side / 2f), size = Size(side, side))
    }

    val core = s * 0.07f
    drawRect(color = palette.accent, topLeft = Offset(center.x - core / 2f, center.y - core / 2f), size = Size(core, core))
}
