package com.wittrplayer.app.ui.frame

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp

/**
 * Where every message at the bottom of the screen goes. The app has one place for them, in [com.wittrplayer.app.AppShell]: above the mini
 * player in both looks, the card about an import, the buttons at the bottom of a panel and the buttons of Android, and over the full player.
 * A screen never has a `SnackbarHost` of its own: that knows nothing of what stands over the screen, and its messages came up behind the
 * floating player.
 */
val LocalMessages = staticCompositionLocalOf { SnackbarHostState() }

/**
 * The message that shows now. A long one scrolls where there is little room for it, as on a small phone on its side with large text.
 * Only the message itself scrolls: what scrolls takes every touch, and with the gap around it a button beside a message did nothing.
 */
@Composable
internal fun Messages(state: SnackbarHostState) = SnackbarHost(state) { data ->
    Box(Modifier.padding(12.dp).shadow(6.dp, SnackbarDefaults.shape).verticalScroll(rememberScrollState())) {
        val action = data.visuals.actionLabel
        Snackbar(action = action?.let {
            { TextButton(onClick = data::performAction, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) { Text(it) } }
        }) { Text(data.visuals.message) }
    }
}
