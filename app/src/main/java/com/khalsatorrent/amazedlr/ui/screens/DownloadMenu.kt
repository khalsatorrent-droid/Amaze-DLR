package com.khalsatorrent.amazedlr.ui.screens

import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.ui.components.AmazeDialog
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.components.amazeTextFieldColors
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import java.util.Calendar

/** What can be done with one download beyond its main buttons. */
class DownloadActions(
    val rename: (id: String, name: String) -> Unit,
    val replaceLink: (id: String, url: String) -> Unit,
    val schedule: (id: String, at: Long) -> Unit,
    val checksums: suspend (id: String) -> Map<String, String>?,
    val deleteWithFile: (id: String) -> Unit,
    val unzip: (id: String) -> Unit,
    val setHidden: (id: String, hidden: Boolean) -> Unit,
    val setUseProxies: (id: String, use: Boolean) -> Unit,
    /** Starts choosing several downloads, beginning with this one. */
    val select: (id: String) -> Unit = {}
)

private enum class Question { RENAME, LINK, CHECKSUM, DELETE }

@Composable
internal fun DownloadMenu(
    item: DownloadItem,
    actions: DownloadActions,
    onShare: (() -> Unit)? = null,
    detailsOpen: Boolean = false,
    onDetails: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val palette = LocalAmazePalette.current
    var open by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<Question?>(null) }
    val idle = !item.status.isActive
    val done = item.status == DownloadStatus.COMPLETED

    Box {
        CircleIconButton(
            icon = Icons.Rounded.MoreVert,
            contentDescription = "More for ${item.fileName}",
            onClick = { open = true },
            size = 38.dp,
            tint = palette.textSecondary
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(Radius.md),
            containerColor = palette.surfaceRaised,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, palette.controlBorder)
        ) {
            @Composable
            fun entry(text: String, color: Color = palette.textPrimary, action: () -> Unit) = DropdownMenuItem(
                text = { Text(text, color = color, style = MaterialTheme.typography.bodyMedium) },
                onClick = {
                    open = false
                    action()
                }
            )
            if (onShare != null) entry("Share") { onShare() }
            if (onDetails != null) entry(if (detailsOpen) "Close details" else "Details") { onDetails() }
            if (!done && item.site == null) entry(if (item.useProxies) "Continue without proxies" else "Use proxies") { actions.setUseProxies(item.id, !item.useProxies) }
            if (idle) entry("Rename") { question = Question.RENAME }
            if (idle && !done) {
                entry("Start later…") { pickTime(context) { actions.schedule(item.id, it) } }
                entry("Use a new link…") { question = Question.LINK }
            }
            if (done && item.fileName.endsWith(".zip", ignoreCase = true)) entry("Unpack") { actions.unzip(item.id) }
            if (done && item.files.size <= 1) entry(if (item.hidden) "Show again" else "Hide") { actions.setHidden(item.id, !item.hidden) }
            if (done) entry("Checksums") { question = Question.CHECKSUM }
            if (item.url.isNotBlank()) entry("Copy link") { copyText(context, item.url) }
            entry("Select") { actions.select(item.id) }
            if (onRemove != null) entry("Remove from list") { onRemove() }
            if (idle) entry(if (done) "Delete file" else "Delete download", palette.danger) { question = Question.DELETE }
        }
    }

    val close = { question = null }
    when (question) {
        null -> Unit
        Question.RENAME -> Ask("Rename", "File name", item.fileName, "Rename", close) { actions.rename(item.id, it) }
        Question.LINK -> Ask(
            "Use a new link", "New link to the same file", "", "Continue", close,
            hint = "For links that have expired. If the new link leads to the same file, the download continues where it stopped."
        ) { text -> Format.normalizeUrl(text)?.let { actions.replaceLink(item.id, it) } }
        Question.DELETE -> DeleteDialog(item, close) { actions.deleteWithFile(item.id) }
        Question.CHECKSUM -> Checksums(item, actions, close)
    }
}

/** Asks before anything is deleted that would have to be downloaded again. */
@Composable
internal fun DeleteDialog(item: DownloadItem, onClose: () -> Unit, onDelete: () -> Unit) {
    val palette = LocalAmazePalette.current
    val done = item.status == DownloadStatus.COMPLETED
    AmazeDialog(
        onDismissRequest = onClose,
        title = { Text("Delete ${item.fileName}?") },
        text = {
            Text(
                if (done) "The file is deleted from this phone. This cannot be undone."
                else "The ${Format.formatBytes(item.downloadedBytes)} that are already here are deleted. This cannot be undone."
            )
        },
        confirmButton = {
            TextButton({
                onClose()
                onDelete()
            }) { Text("Delete", color = palette.danger, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClose) { Text("Keep", color = palette.textSecondary) }
        }
    )
}

@Composable
private fun Ask(title: String, label: String, start: String, confirm: String, onClose: () -> Unit, hint: String? = null, onDone: (String) -> Unit) {
    val palette = LocalAmazePalette.current
    var text by remember(start) { mutableStateOf(start) }
    AmazeDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                if (hint != null) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.sm))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(label) },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(Radius.md),
                    colors = amazeTextFieldColors()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onClose()
                    onDone(text.trim())
                },
                enabled = text.isNotBlank()
            ) { Text(confirm, color = if (text.isNotBlank()) palette.accent else palette.textTertiary, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClose) { Text("Cancel", color = palette.textSecondary) }
        }
    )
}

@Composable
private fun Checksums(item: DownloadItem, actions: DownloadActions, onClose: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalAmazePalette.current
    var sums by remember { mutableStateOf<Map<String, String>?>(null) }
    var ready by remember { mutableStateOf(false) }
    var expected by remember { mutableStateOf("") }
    LaunchedEffect(item.id) {
        sums = actions.checksums(item.id)
        ready = true
    }
    AmazeDialog(
        onDismissRequest = onClose,
        title = { Text("Checksums") },
        text = {
            Column {
                val values = sums
                when {
                    !ready -> Text("Reading the file…", color = palette.textSecondary)
                    values == null -> Text("The file could not be read", color = palette.textSecondary)
                    else -> {
                        Text(
                            text = "Tap a value to copy it.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textTertiary
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        values.forEach { (name, value) ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .clickable(role = Role.Button, onClickLabel = "Copy $name") { copyText(context, value) }
                                    .padding(vertical = Spacing.xs)
                            ) {
                                Text(name, style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
                                Text(value, style = MaterialTheme.typography.bodySmall.merge(TnumStyle), color = palette.textPrimary)
                            }
                        }
                        Spacer(Modifier.height(Spacing.sm))
                        OutlinedTextField(
                            value = expected,
                            onValueChange = { expected = it },
                            label = { Text("Compare with") },
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Radius.md),
                            colors = amazeTextFieldColors()
                        )
                        val wanted = expected.filterNot(Char::isWhitespace).lowercase()
                        if (wanted.isNotEmpty()) {
                            val same = wanted in values.values
                            Spacer(Modifier.height(Spacing.xs))
                            Text(
                                text = if (same) "It matches. The file is complete and unchanged." else "No match",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (same) palette.success else palette.danger
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClose) { Text("Close", color = palette.accent, fontWeight = FontWeight.Bold) }
        }
    )
}

/** Asks for a time of day and returns its next occurrence. */
internal fun pickTime(context: Context, onPicked: (Long) -> Unit) {
    val now = Calendar.getInstance()
    TimePickerDialog(context, { _, hour, minute ->
        val at = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        onPicked(at.timeInMillis)
    }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), DateFormat.is24HourFormat(context)).show()
}

private fun copyText(context: Context, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Amaze DLR", text))
