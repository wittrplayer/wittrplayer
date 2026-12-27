package com.wittrplayer.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/** Asks before a download that "Download on Wi-Fi only" would otherwise skip. */
@Composable
fun MobileDownloadDialog(onConfirm: () -> Unit, onOpenSettings: () -> Unit, onDismiss: () -> Unit) =
    MobileDataDialog(
        text = "Downloads are set to Wi-Fi only, and this connection is mobile data or metered. Download anyway?",
        confirmLabel = "Download",
        onConfirm = onConfirm, onOpenSettings = onOpenSettings, onDismiss = onDismiss
    )

/** Asks before playing an episode that "Stream on Wi-Fi only" would otherwise block. */
@Composable
fun MobileStreamDialog(title: String, onConfirm: () -> Unit, onOpenSettings: () -> Unit, onDismiss: () -> Unit) =
    MobileDataDialog(
        text = "\"$title\" is not downloaded. Streaming is set to Wi-Fi only, and this connection is mobile data " +
            "or metered. Stream anyway?",
        confirmLabel = "Stream",
        onConfirm = onConfirm, onOpenSettings = onOpenSettings, onDismiss = onDismiss
    )

@Composable
private fun MobileDataDialog(
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mobile data") },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = {
            // Two buttons of the dialog's own row, which puts them below each other when they do not fit side by side
            TextButton(onClick = { onDismiss(); onOpenSettings() }) { Text("Settings") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
