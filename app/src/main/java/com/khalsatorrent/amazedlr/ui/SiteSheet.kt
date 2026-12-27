package com.khalsatorrent.amazedlr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.sites.SiteLoginNeeded
import com.khalsatorrent.amazedlr.sites.SiteOffer
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.components.SheetHandle
import com.khalsatorrent.amazedlr.ui.components.SheetShape
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import kotlinx.coroutines.flow.StateFlow

/** Shows what is behind a link to a site such as YouTube and lets the user choose. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteSheet(
    label: String,
    progress: StateFlow<String?>?,
    load: suspend () -> Result<SiteOffer>,
    onDownload: (List<DownloadRequest>) -> Unit,
    onBrowse: (String) -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalAmazePalette.current
    val name = label.replaceFirstChar { it.uppercase() }
    var attempt by remember { mutableStateOf(0) }
    var offer by remember { mutableStateOf<Result<SiteOffer>?>(null) }
    LaunchedEffect(attempt) {
        offer = null
        offer = load()
    }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
        tonalElevation = 0.dp,
        scrimColor = palette.scrim.copy(alpha = 0.65f),
        shape = SheetShape,
        dragHandle = { SheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.xl)
        ) {
            val result = offer
            when {
                result == null -> Row(
                    modifier = Modifier.padding(vertical = Spacing.xxl),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = palette.accent,
                        strokeWidth = 2.5.dp
                    )
                    Spacer(Modifier.width(14.dp))
                    val step = progress?.collectAsStateWithLifecycle()?.value
                    Text(step ?: "Asking $label…", color = palette.textSecondary, style = MaterialTheme.typography.bodyMedium)
                }
                result.isFailure -> {
                    val problem = result.exceptionOrNull()
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = name + if (problem is SiteLoginNeeded) " needs your login" else " did not work",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        CircleIconButton(
                            icon = Icons.Rounded.Close,
                            contentDescription = "Close",
                            onClick = onClose,
                            size = 38.dp
                        )
                    }
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = problem?.message ?: "Something went wrong",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        if (problem is SiteLoginNeeded) {
                            PrimaryButton(
                                text = "Open in browser",
                                onClick = { onBrowse(problem.page) },
                                height = 44.dp,
                                horizontalPadding = Spacing.md
                            )
                        }
                        SecondaryButton(
                            text = "Try again",
                            onClick = { attempt++ },
                            horizontalPadding = Spacing.md
                        )
                    }
                }
                else -> Choices(result.getOrThrow(), onDownload, onClose)
            }
        }
    }
}

@Composable
private fun Choices(offer: SiteOffer, onDownload: (List<DownloadRequest>) -> Unit, onClose: () -> Unit) {
    val palette = LocalAmazePalette.current
    var chosen by remember(offer) { mutableStateOf(if (offer.pickMany) offer.choices.indices.toSet() else emptySet()) }
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(
                text = offer.title,
                style = MaterialTheme.typography.titleLarge,
                color = palette.textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (offer.detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = offer.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
        }
        Spacer(Modifier.width(Spacing.sm))
        CircleIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "Close",
            onClick = onClose,
            size = 38.dp
        )
    }
    if (offer.pickMany && offer.choices.size > 1) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val all = chosen.size == offer.choices.size
            TextButton(
                onClick = { chosen = if (all) emptySet() else offer.choices.indices.toSet() },
                modifier = Modifier.heightIn(min = 44.dp),
                contentPadding = PaddingValues(horizontal = Spacing.xs, vertical = 0.dp)
            ) {
                Text(
                    text = if (all) "Choose none" else "Choose all",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "${chosen.size} selected",
                style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                color = palette.textTertiary
            )
        }
    } else {
        Spacer(Modifier.height(Spacing.sm))
    }
    if (offer.choices.isEmpty()) {
        Text(
            text = "Nothing to download here.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            modifier = Modifier.padding(vertical = Spacing.md)
        )
    } else {
        LazyColumn(
            modifier = Modifier.heightIn(max = 440.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(offer.choices) { index, choice ->
                val pick = {
                    if (offer.pickMany) chosen = if (index in chosen) chosen - index else chosen + index else onDownload(listOf(choice.request))
                }
                val rowModifier = if (offer.pickMany) {
                    Modifier.toggleable(value = index in chosen, role = Role.Checkbox, onValueChange = { pick() })
                } else {
                    Modifier.clickable(role = Role.Button, onClick = pick)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .then(rowModifier)
                        .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (offer.pickMany) {
                        Checkbox(
                            checked = index in chosen,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedBoxColor = palette.accent,
                                checkedCheckmarkColor = palette.onAccent,
                                checkedBorderColor = palette.accent,
                                uncheckedBoxColor = palette.inputBackground,
                                uncheckedBorderColor = palette.controlBorder
                            )
                        )
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = choice.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (choice.detail.isNotBlank()) {
                            Text(
                                text = choice.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textTertiary
                            )
                        }
                    }
                    if (!offer.pickMany) {
                        Spacer(Modifier.width(Spacing.sm))
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Download ${choice.label}",
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
    if (offer.pickMany && offer.choices.isNotEmpty()) {
        Spacer(Modifier.height(Spacing.md))
        val bytes = chosen.sumOf { offer.choices[it].bytes.coerceAtLeast(0L) }
        PrimaryButton(
            text = "Download ${chosen.size} ${if (chosen.size == 1) "file" else "files"}" + if (bytes > 0L) " · ${Format.formatBytes(bytes)}" else "",
            onClick = { onDownload(offer.combine?.let { listOf(it(chosen.sorted())) } ?: chosen.sorted().map { offer.choices[it].request }) },
            enabled = chosen.isNotEmpty(),
            icon = Icons.Rounded.Download,
            modifier = Modifier.fillMaxWidth(),
            height = 48.dp
        )
    }
}
