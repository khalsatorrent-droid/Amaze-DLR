package com.khalsatorrent.amazedlr.ui.screens

import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.ui.components.CircleIconButton
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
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
    val setUseProxies: (id: String, use: Boolean) -> Unit
)

private enum class Question { RENAME, LINK, CHECKSUM, DELETE }

@Composable
internal fun DownloadMenu(item: DownloadItem, actions: DownloadActions) {
    val context = LocalContext.current
    val palette = LocalAmazePalette.current
    var open by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<Question?>(null) }
    val idle = !item.status.isActive
    val done = item.status == DownloadStatus.COMPLETED

    Box {
        CircleIconButton(Icons.Rounded.MoreVert, "More for ${item.fileName}", { open = true }, size = 42.dp, tint = palette.textSecondary)
        DropdownMenu(open, { open = false }, containerColor = palette.cardTop) {
            @Composable
            fun entry(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text, color = palette.textPrimary) }, {
                open = false
                action()
            })
            if (!done && !item.stream && item.site == null) entry(if (item.useProxies) "Continue without proxies" else "Use proxies") { actions.setUseProxies(item.id, !item.useProxies) }
            if (idle) entry("Rename") { question = Question.RENAME }
            if (idle && !done) {
                entry("Start later…") { pickTime(context) { actions.schedule(item.id, it) } }
                entry("Use a new link…") { question = Question.LINK }
            }
            if (done && item.fileName.endsWith(".zip", ignoreCase = true)) entry("Unpack") { actions.unzip(item.id) }
            if (done && item.files.size <= 1) entry(if (item.hidden) "Show again" else "Hide") { actions.setHidden(item.id, !item.hidden) }
            if (done) entry("Checksums") { question = Question.CHECKSUM }
            entry("Copy link") { copyText(context, item.url) }
            if (idle) entry(if (done) "Delete file" else "Delete download") { question = Question.DELETE }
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
        Question.DELETE -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Delete ${item.fileName}?") },
            text = { Text("The file is deleted from this phone. This cannot be undone.") },
            confirmButton = { TextButton({ close(); actions.deleteWithFile(item.id) }) { Text("Delete", color = palette.accentRed) } },
            dismissButton = { TextButton(close) { Text("Keep") } },
            containerColor = palette.cardBottom
        )
        Question.CHECKSUM -> Checksums(item, actions, close)
    }
}

@Composable
private fun Ask(title: String, label: String, start: String, confirm: String, onClose: () -> Unit, hint: String? = null, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                if (hint != null) {
                    Text(hint, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(10.dp))
                }
                OutlinedTextField(text, { text = it }, label = { Text(label) }, maxLines = 4, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton({ onClose(); onDone(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
        containerColor = LocalAmazePalette.current.cardBottom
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
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Checksums") },
        text = {
            Column {
                val values = sums
                when {
                    !ready -> Text("Reading the file…")
                    values == null -> Text("The file could not be read")
                    else -> {
                        values.forEach { (name, value) ->
                            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Copy $name") { copyText(context, value) }.padding(vertical = 5.dp)) {
                                Text(name, style = MaterialTheme.typography.labelMedium, color = palette.accentCyan)
                                Text(value, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                            }
                        }
                        OutlinedTextField(expected, { expected = it }, label = { Text("Compare with") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                        val wanted = expected.filterNot(Char::isWhitespace).lowercase()
                        if (wanted.isNotEmpty()) {
                            val same = wanted in values.values
                            Text(if (same) "It matches. The file is complete and unchanged." else "No match", color = if (same) palette.accentMint else palette.accentRed)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        containerColor = palette.cardBottom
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
