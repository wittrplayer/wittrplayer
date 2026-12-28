package com.wittrplayer.app.ui.frame

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Where every message at the bottom of the screen goes. The app has one place for them, in [com.wittrplayer.app.AppShell]: above the mini
 * player in both looks, the card about an import, the buttons at the bottom of a panel and the buttons of Android, and over the full player.
 * A screen never has a `SnackbarHost` of its own: that knows nothing of what stands over the screen, and its messages came up behind the
 * floating player.
 */
val LocalMessages = staticCompositionLocalOf { SnackbarHostState() }
