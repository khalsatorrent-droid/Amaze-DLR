package com.khalsatorrent.amazedlr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.sites.SiteLoginNeeded
import com.khalsatorrent.amazedlr.sites.SiteOffer
import com.khalsatorrent.amazedlr.ui.components.GradientButton
import com.khalsatorrent.amazedlr.ui.components.OutlinedActionButton
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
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
        containerColor = palette.cardBottom,
        contentColor = palette.textPrimary,
        scrimColor = palette.scrim.copy(alpha = 0.6f),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
            val result = offer
            when {
                result == null -> Row(Modifier.padding(vertical = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = palette.accentMint, strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(14.dp))
                    val step = progress?.collectAsStateWithLifecycle()?.value
                    Text(step ?: "Asking $label…", color = palette.textSecondary)
                }
                result.isFailure -> {
                    val problem = result.exceptionOrNull()
                    Text(name + if (problem is SiteLoginNeeded) " needs your login" else " did not work", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(problem?.message ?: "Something went wrong", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                    Spacer(Modifier.height(14.dp))
                    Row {
                        if (problem is SiteLoginNeeded) {
                            GradientButton("Open in browser", { onBrowse(problem.page) }, height = 46.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        OutlinedActionButton("Try again", { attempt++ })
                    }
                }
                else -> Choices(result.getOrThrow(), onDownload)
            }
        }
    }
}

@Composable
private fun Choices(offer: SiteOffer, onDownload: (List<DownloadRequest>) -> Unit) {
    val palette = LocalAmazePalette.current
    var chosen by remember(offer) { mutableStateOf(if (offer.pickMany) offer.choices.indices.toSet() else emptySet()) }
    Text(offer.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
    if (offer.detail.isNotBlank()) Text(offer.detail, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
    if (offer.pickMany && offer.choices.size > 1) {
        val all = chosen.size == offer.choices.size
        TextButton({ chosen = if (all) emptySet() else offer.choices.indices.toSet() }) { Text(if (all) "Choose none" else "Choose all") }
    } else {
        Spacer(Modifier.height(10.dp))
    }
    LazyColumn(Modifier.heightIn(max = 440.dp)) {
        itemsIndexed(offer.choices) { index, choice ->
            val pick = {
                if (offer.pickMany) chosen = if (index in chosen) chosen - index else chosen + index else onDownload(listOf(choice.request))
            }
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = pick).padding(horizontal = 6.dp, vertical = if (offer.pickMany) 3.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (offer.pickMany) Checkbox(index in chosen, { pick() })
                Column(Modifier.weight(1f)) {
                    Text(choice.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (choice.detail.isNotBlank()) Text(choice.detail, style = MaterialTheme.typography.labelSmall, color = palette.textTertiary)
                }
                if (!offer.pickMany) Icon(Icons.Rounded.Download, "Download ${choice.label}", tint = palette.accentMint, modifier = Modifier.size(20.dp))
            }
        }
    }
    if (offer.pickMany) {
        Spacer(Modifier.height(12.dp))
        val bytes = chosen.sumOf { offer.choices[it].bytes.coerceAtLeast(0L) }
        GradientButton(
            text = "Download ${chosen.size} ${if (chosen.size == 1) "file" else "files"}" + if (bytes > 0L) " · ${Format.formatBytes(bytes)}" else "",
            onClick = { onDownload(offer.combine?.let { listOf(it(chosen.sorted())) } ?: chosen.sorted().map { offer.choices[it].request }) },
            enabled = chosen.isNotEmpty(),
            icon = Icons.Rounded.Download,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
