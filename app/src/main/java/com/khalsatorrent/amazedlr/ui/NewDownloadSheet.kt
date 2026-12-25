package com.khalsatorrent.amazedlr.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.Batch
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.FilterPill
import com.khalsatorrent.amazedlr.ui.components.GlassCard
import com.khalsatorrent.amazedlr.ui.components.GradientButton
import com.khalsatorrent.amazedlr.ui.components.OutlinedActionButton
import com.khalsatorrent.amazedlr.ui.components.StatusPill
import com.khalsatorrent.amazedlr.ui.screens.pickTime
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import kotlinx.coroutines.launch

private data class QuickLink(val label: String, val url: String)

private val QUICK_LINKS = listOf(
    QuickLink("Test · 10 MB", "https://proof.ovh.net/files/10Mb.dat"),
    QuickLink("Test · 100 MB", "https://proof.ovh.net/files/100Mb.dat"),
    QuickLink("Test · 1 GB", "https://proof.ovh.net/files/1Gb.dat")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewDownloadSheet(
    settings: AppSettings,
    onDismiss: () -> Unit,
    onSubmit: (text: String, startAt: Long, useProxies: Boolean) -> Unit,
    linksIn: suspend (Uri) -> List<String>
) {
    val palette = LocalAmazePalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var url by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var useProxies by rememberSaveable { mutableStateOf(settings.useProxies) }

    fun pasteFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val pasted = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (pasted.isNotEmpty()) {
            url = pasted
            error = null
        } else {
            error = "Clipboard is empty — copy a direct file link first"
        }
    }

    val links = remember(url) { Batch.links(url) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) scope.launch {
            val found = linksIn(file)
            if (found.isEmpty()) error = "There are no links in this file" else {
                url = found.joinToString("\n")
                error = null
            }
        }
    }

    fun submit(startAt: Long = 0L) {
        if (links.isEmpty()) {
            error = "That doesn't look like a valid http:// or https:// link"
        } else {
            error = null
            onSubmit(url, startAt, useProxies)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.cardBottom,
        contentColor = palette.textPrimary,
        tonalElevation = 0.dp,
        scrimColor = palette.scrim.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(palette.textTertiary.copy(alpha = 0.55f))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 22.dp)
                .padding(top = 6.dp, bottom = 22.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "New download",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "One link per line. For numbered files write a range, like photo[01-20].jpg. For sites with a login use the browser.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                CircleIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Close",
                    onClick = onDismiss,
                    size = 38.dp
                )
            }

            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = url,
                onValueChange = {
                    url = it
                    if (error != null) error = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (links.size > 1) "${links.size} files" else "Link") },
                placeholder = {
                    Text(
                        text = "https://example.com/file.zip",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null
                    )
                },
                trailingIcon = {
                    IconButton(onClick = { pasteFromClipboard() }) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = "Paste link"
                        )
                    }
                },
                isError = error != null,
                supportingText = if (error != null) {
                    {
                        Text(
                            text = error ?: "",
                            color = palette.accentRed
                        )
                    }
                } else null,
                minLines = 1,
                maxLines = 5,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedContainerColor = palette.inputBackground,
                    unfocusedContainerColor = palette.inputBackground,
                    errorContainerColor = palette.inputBackground,
                    cursorColor = palette.accentMint,
                    focusedBorderColor = palette.accentMint,
                    unfocusedBorderColor = palette.cardBorderTop,
                    errorBorderColor = palette.accentRed,
                    focusedLabelColor = palette.accentMint,
                    unfocusedLabelColor = palette.textSecondary,
                    errorLabelColor = palette.accentRed,
                    focusedLeadingIconColor = palette.accentMint,
                    unfocusedLeadingIconColor = palette.textSecondary,
                    focusedTrailingIconColor = palette.accentMint,
                    unfocusedTrailingIconColor = palette.textSecondary,
                    focusedPlaceholderColor = palette.textTertiary,
                    unfocusedPlaceholderColor = palette.textTertiary,
                    errorCursorColor = palette.accentRed,
                    errorSupportingTextColor = palette.accentRed,
                    focusedSupportingTextColor = palette.textSecondary,
                    unfocusedSupportingTextColor = palette.textSecondary
                )
            )

            Spacer(Modifier.height(12.dp))
            Text(
                text = "QUICK TEST LINKS",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
                color = palette.textTertiary
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QUICK_LINKS.forEach { link ->
                    FilterPill(
                        text = link.label,
                        selected = url.trim() == link.url,
                        onClick = {
                            url = link.url
                            error = null
                        }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(15.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "THIS DOWNLOAD WILL USE",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
                        color = palette.accentMint,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        text = if (settings.wifiOnly) "Wi-Fi only" else "Any network",
                        color = if (settings.wifiOnly) palette.accentAmber else palette.accentCyan
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterPill(text = "With proxies", selected = useProxies, onClick = { useProxies = true })
                    FilterPill(text = "Without proxies", selected = !useProxies, onClick = { useProxies = false })
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = buildString {
                        if (!useProxies) {
                            append("Only direct connections: ${settings.connections} at first, and up to 32 while each one adds speed.")
                        } else if (settings.directFallback) {
                            append("Direct connections, up to 32 while each one adds speed. Up to ${settings.connections - 1} of the lanes switch to free proxies that are faster than a direct one.")
                        } else {
                            append("One direct lane and up to ${settings.connections - 1} free proxies that pass the ${Format.formatMbps(settings.minProxySpeedMbps)} speed test on this link.")
                        }
                        if (settings.wifiOnly) {
                            append(" Wi-Fi only is on, so on mobile data this waits until Wi-Fi connects.")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }

            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = if (links.size > 1) "Download ${links.size} files" else "Start download",
                onClick = { submit() },
                icon = Icons.Rounded.Bolt,
                enabled = url.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                height = 56.dp
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedActionButton(
                    text = "Start later…",
                    onClick = { if (links.isEmpty()) submit() else pickTime(context) { submit(it) } },
                    enabled = url.isNotBlank(),
                    modifier = Modifier.weight(1f)
                )
                OutlinedActionButton(
                    text = "Links from a file",
                    onClick = { picker.launch(arrayOf("text/*", "application/octet-stream")) },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(9.dp))
            Text(
                text = "Parts are written straight into the final file in Downloads/AmazeDLR — no merge step.",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.15.sp, fontWeight = FontWeight.Normal, lineHeight = 15.sp, fontSize = 10.5.sp),
                color = palette.textTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
