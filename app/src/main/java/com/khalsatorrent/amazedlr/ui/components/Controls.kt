package com.khalsatorrent.amazedlr.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khalsatorrent.amazedlr.core.FileKind
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Motion
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlin.math.max

/** Press feedback: a quick 0.97 scale, then straight back. No bounce. */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = Motion.PRESS_SCALE
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = tween(durationMillis = Motion.PRESS, easing = Motion.EaseOut),
        label = "pressScale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Flat card: solid surface, 1px hairline border, no shadow or gradient. */
@Composable
fun AmazeCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.lg),
    contentPadding: PaddingValues = PaddingValues(Spacing.lg),
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    borderColor: Color = LocalAmazePalette.current.border,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    val interactive = if (onClick != null) {
        Modifier
            .pressScale(source, pressedScale = 0.985f)
            .clip(shape)
            .combinedClickable(
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = onClickLabel,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick
            )
    } else {
        Modifier.clip(shape)
    }
    Column(
        modifier = modifier
            .then(interactive)
            .background(palette.surface)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
        content = content
    )
}

/** The one filled primary action on a screen or sheet. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 48.dp,
    horizontalPadding: Dp = Spacing.xl
) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.md)
    Box(
        modifier = modifier
            .heightIn(min = maxOf(height, Spacing.touch))
            .pressScale(source, enabled)
            .clip(shape)
            .background(if (enabled) palette.accent else palette.track)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) palette.onAccent else palette.textTertiary,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(Spacing.sm))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = if (enabled) palette.onAccent else palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Quiet action: raised surface fill with a hairline border. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    contentColor: Color = LocalAmazePalette.current.textPrimary,
    height: Dp = 44.dp,
    horizontalPadding: Dp = Spacing.lg
) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.md)
    Row(
        modifier = modifier
            .heightIn(min = maxOf(height, Spacing.touch))
            .pressScale(source, enabled)
            .clip(shape)
            .background(if (enabled) palette.surfaceRaised else palette.track)
            .border(1.dp, if (enabled) palette.controlBorder.copy(alpha = 0.65f) else palette.border.copy(alpha = 0.5f), shape)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) contentColor else palette.textTertiary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(Spacing.sm))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) contentColor else palette.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * A round icon button. The round face can be any size, but the tappable area is never
 * smaller than 44dp.
 */
@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tint: Color = LocalAmazePalette.current.textPrimary,
    background: Color = LocalAmazePalette.current.surfaceRaised,
    borderColor: Color = LocalAmazePalette.current.border,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true
) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    val target = maxOf(size, Spacing.touch)
    Box(
        modifier = modifier
            .size(target)
            .pressScale(source, enabled)
            .clip(CircleShape)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (enabled) background else palette.track)
                .border(1.dp, if (enabled) borderColor else palette.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else palette.textTertiary,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

/** A card that only shows its title until it is tapped, for explanations. */
@Composable
fun FoldCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalAmazePalette.current
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(Motion.BASE, easing = Motion.EaseOut), label = "fold")
    AmazeCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.md),
        onClick = { open = !open },
        onClickLabel = if (open) "Close" else "Open"
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ExpandMore, null, tint = palette.textSecondary, modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = turn })
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(tween(Motion.BASE, easing = Motion.EaseOut)) + fadeIn(tween(Motion.FAST)),
            exit = shrinkVertically(tween(Motion.FAST, easing = Motion.EaseOut)) + fadeOut(tween(Motion.EXIT))
        ) {
            Column(Modifier.padding(top = Spacing.md), content = content)
        }
    }
}

/** Status is shown in words and a dot or icon, never colour alone. */
@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    maxLines: Int = 1
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.34f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp)
            )
            Spacer(Modifier.width(Spacing.xs))
        } else {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** One flat bar. It animates to its value in one short ease-out run; indeterminate sweeps once per loop. */
@Composable
fun AmazeProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    color: Color = LocalAmazePalette.current.download,
    trackColor: Color = LocalAmazePalette.current.track,
    indeterminate: Boolean = false
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = Motion.BASE, easing = Motion.EaseOut),
        label = "progress"
    )
    Box(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(trackColor)
    ) {
        if (indeterminate) {
            val transition = rememberInfiniteTransition(label = "indeterminate")
            val shift by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(durationMillis = Motion.LOOP, easing = LinearEasing)),
                label = "shift"
            )
            Canvas(Modifier.fillMaxSize()) {
                val barWidth = size.width * 0.34f
                val x = -barWidth + (size.width + barWidth) * shift
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                )
            }
        } else if (animated > 0.001f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animated)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
fun SpeedGraph(
    samples: List<Long>,
    modifier: Modifier = Modifier,
    color: Color = LocalAmazePalette.current.download,
    showGrid: Boolean = true
) {
    val palette = LocalAmazePalette.current
    val data = if (samples.size >= 2) samples.takeLast(64) else listOf(0L, 0L)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        if (showGrid) {
            for (i in 1..3) {
                val y = h * i / 4f
                drawLine(
                    color = palette.border,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f
                )
            }
        }
        val topPad = 6.dp.toPx()
        val bottomPad = 6.dp.toPx()
        val maxValue = max(data.maxOrNull() ?: 0L, 1L).toFloat()
        val usable = (h - topPad - bottomPad).coerceAtLeast(1f)
        val xs = FloatArray(data.size) { index -> index * w / (data.size - 1).toFloat() }
        val ys = FloatArray(data.size) { index ->
            val fraction = (data[index] / maxValue).coerceIn(0f, 1f)
            h - bottomPad - fraction * usable
        }

        val line = Path().apply {
            moveTo(xs[0], ys[0])
            for (i in 1 until data.size) {
                val prevX = xs[i - 1]
                val x = xs[i]
                val midX = (prevX + x) / 2f
                cubicTo(midX, ys[i - 1], midX, ys[i], x, ys[i])
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(xs[data.size - 1], h)
            lineTo(xs[0], h)
            close()
        }
        drawPath(
            path = fill,
            brush = Brush.verticalGradient(
                colors = listOf(color.copy(alpha = 0.14f), color.copy(alpha = 0f)),
                startY = 0f,
                endY = h
            )
        )
        drawPath(
            path = line,
            color = color,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        val lastX = xs.last()
        val lastY = ys.last()
        drawCircle(color = color, radius = 4.dp.toPx(), center = Offset(lastX, lastY))
        drawCircle(color = palette.surface, radius = 1.8.dp.toPx(), center = Offset(lastX, lastY))
    }
}

/** Segmented choice for two to four short options. */
@Composable
fun PillSelector(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAmazePalette.current
    val shape = RoundedCornerShape(Radius.md)
    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.inputBackground)
            .border(1.dp, palette.border, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (key, label) ->
            val selected = key == selectedKey
            val source = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Spacing.touch)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(if (selected) palette.accent else Color.Transparent)
                    .selectable(
                        selected = selected,
                        interactionSource = source,
                        indication = LocalIndication.current,
                        role = Role.RadioButton,
                        onClick = { onSelect(key) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (selected) palette.onAccent else palette.textSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

/** A filter or option chip. It is always at least 44dp tall and announces whether it is selected. */
@Composable
fun FilterPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null
) {
    val palette = LocalAmazePalette.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = Spacing.touch)
            .clip(CircleShape)
            .background(if (selected) palette.accent else palette.surface)
            .border(1.dp, if (selected) palette.accent else palette.controlBorder.copy(alpha = 0.7f), CircleShape)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.RadioButton,
                onClick = onClick
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) palette.onAccent else palette.textPrimary,
            maxLines = 1
        )
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) palette.onAccent.copy(alpha = 0.16f) else palette.surfaceRaised)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold).merge(TnumStyle),
                    color = if (selected) palette.onAccent else palette.textSecondary
                )
            }
        }
    }
}

@Composable
fun FileKindBadge(
    kind: FileKind,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val palette = LocalAmazePalette.current
    val (icon, tint) = when (kind) {
        FileKind.VIDEO -> Icons.Rounded.Movie to palette.violet
        FileKind.AUDIO -> Icons.Rounded.MusicNote to palette.warning
        FileKind.ARCHIVE -> Icons.Rounded.Archive to palette.accent
        FileKind.IMAGE -> Icons.Rounded.Image to palette.download
        FileKind.APK -> Icons.Rounded.Android to palette.success
        FileKind.DOCUMENT -> Icons.Rounded.Description to palette.download
        FileKind.OTHER -> Icons.AutoMirrored.Rounded.InsertDriveFile to palette.textSecondary
    }
    val shape = RoundedCornerShape(Radius.md)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.32f), shape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.46f)
        )
    }
}

@Composable
fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val palette = LocalAmazePalette.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = palette.textPrimary
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun InfoRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    tint: Color = LocalAmazePalette.current.accent
) {
    val palette = LocalAmazePalette.current
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(Radius.sm))
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
        }
    }
}

/** Flat dialog used across the app so every confirmation reads the same. */
@Composable
fun AmazeDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    val palette = LocalAmazePalette.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        containerColor = palette.surface,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textSecondary,
        shape = RoundedCornerShape(Radius.xl),
        tonalElevation = 0.dp
    )
}

/** Text field colours: sunken input fill, control-strength outline, accent while focused. */
@Composable
fun amazeTextFieldColors(): TextFieldColors {
    val palette = LocalAmazePalette.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = palette.textPrimary,
        unfocusedTextColor = palette.textPrimary,
        disabledTextColor = palette.textTertiary,
        focusedContainerColor = palette.inputBackground,
        unfocusedContainerColor = palette.inputBackground,
        disabledContainerColor = palette.inputBackground,
        errorContainerColor = palette.inputBackground,
        cursorColor = palette.accent,
        focusedBorderColor = palette.accent,
        unfocusedBorderColor = palette.controlBorder,
        disabledBorderColor = palette.border,
        errorBorderColor = palette.danger,
        focusedLabelColor = palette.accent,
        unfocusedLabelColor = palette.textSecondary,
        disabledLabelColor = palette.textTertiary,
        errorLabelColor = palette.danger,
        focusedLeadingIconColor = palette.textSecondary,
        unfocusedLeadingIconColor = palette.textSecondary,
        focusedTrailingIconColor = palette.accent,
        unfocusedTrailingIconColor = palette.textSecondary,
        focusedPlaceholderColor = palette.textTertiary,
        unfocusedPlaceholderColor = palette.textTertiary,
        errorCursorColor = palette.danger,
        errorSupportingTextColor = palette.danger,
        focusedSupportingTextColor = palette.textSecondary,
        unfocusedSupportingTextColor = palette.textSecondary
    )
}

@Composable
fun amazeSwitchColors(): SwitchColors {
    val palette = LocalAmazePalette.current
    return SwitchDefaults.colors(
        checkedThumbColor = palette.onAccent,
        checkedTrackColor = palette.accent,
        checkedBorderColor = palette.accent,
        uncheckedThumbColor = palette.textSecondary,
        uncheckedTrackColor = palette.track,
        uncheckedBorderColor = palette.controlBorder
    )
}

/** Shared corner for the top of bottom sheets. */
val SheetShape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl)

/** The short grab bar at the top of every bottom sheet. */
@Composable
fun SheetHandle() {
    val palette = LocalAmazePalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.md, bottom = Spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(palette.controlBorder.copy(alpha = 0.6f))
        )
    }
}

@Composable
fun AmazeBoxScopeSpacer(height: Dp = Spacing.md) {
    Spacer(Modifier.height(height))
}
