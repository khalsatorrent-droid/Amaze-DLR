package com.khalsatorrent.amazedlr.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.ui.components.AmazeDialog
import com.khalsatorrent.amazedlr.ui.components.AmazeProgressBar
import com.khalsatorrent.amazedlr.ui.components.PrimaryButton
import com.khalsatorrent.amazedlr.ui.components.SecondaryButton
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Spacing
import com.khalsatorrent.amazedlr.ui.theme.TnumStyle
import com.khalsatorrent.amazedlr.update.UpdateState

@Composable
internal fun UpdateDialog(state: UpdateState, downloading: Boolean, onUpdate: () -> Unit, onLater: () -> Unit) {
    val update = state.available ?: return
    val palette = LocalAmazePalette.current
    AmazeDialog(
        onDismissRequest = onLater,
        title = { Text("Version ${update.version} is here") },
        text = {
            Column {
                Text(
                    text = "You have ${BuildConfig.VERSION_NAME}." +
                        if (update.bytes > 0L) " The update is ${Format.formatBytes(update.bytes)}." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                if (update.notes.isNotBlank()) {
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = update.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary,
                        modifier = Modifier
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
                if (downloading) {
                    Spacer(Modifier.height(Spacing.md))
                    Text(
                        text = "Your running downloads pause for the update. Resume them afterwards.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warning
                    )
                }
                state.progress?.let { progress ->
                    Spacer(Modifier.height(Spacing.md))
                    AmazeProgressBar(
                        progress = progress,
                        modifier = Modifier.fillMaxWidth(),
                        height = 6.dp,
                        color = palette.accent,
                        trackColor = palette.track
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = "${(progress * 100).toInt()}% downloaded",
                        style = MaterialTheme.typography.labelSmall.merge(TnumStyle),
                        color = palette.textSecondary
                    )
                }
                state.error?.let {
                    Spacer(Modifier.height(Spacing.sm))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.danger)
                }
            }
        },
        confirmButton = {
            PrimaryButton(
                text = if (state.progress != null) "Updating…" else if (state.error != null) "Try again" else "Update",
                onClick = onUpdate,
                enabled = state.progress == null,
                height = 44.dp,
                horizontalPadding = Spacing.lg
            )
        },
        dismissButton = {
            SecondaryButton(
                text = "Later",
                onClick = onLater,
                height = 44.dp,
                horizontalPadding = Spacing.md
            )
        }
    )
}
