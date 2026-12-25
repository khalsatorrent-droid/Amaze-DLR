package com.khalsatorrent.amazedlr.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.update.UpdateState

@Composable
internal fun UpdateDialog(state: UpdateState, downloading: Boolean, onUpdate: () -> Unit, onLater: () -> Unit) {
    val update = state.available ?: return
    val palette = LocalAmazePalette.current
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Version ${update.version} is here") },
        text = {
            Column {
                Text(
                    "You have ${BuildConfig.VERSION_NAME}." + if (update.bytes > 0L) " The update is ${Format.formatBytes(update.bytes)}." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                if (update.notes.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        update.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                    )
                }
                if (downloading) {
                    Spacer(Modifier.height(10.dp))
                    Text("Your running downloads pause for the update. Resume them afterwards.", style = MaterialTheme.typography.bodySmall, color = palette.accentAmber)
                }
                state.progress?.let {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = palette.accentMint)
                }
                state.error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.accentRed)
                }
            }
        },
        confirmButton = {
            TextButton(onUpdate, enabled = state.progress == null) {
                Text(state.progress?.let { "${(it * 100).toInt()}%" } ?: if (state.error != null) "Try again" else "Update")
            }
        },
        dismissButton = { TextButton(onLater) { Text("Later") } },
        containerColor = palette.cardBottom
    )
}
