package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.frame.safeTop

/**
 * Every menu of the app. Material keeps a menu [MARGIN] from the bottom of the window and lets a long one grow up into the status bar, as on
 * a phone on its side with large text. This one ends below it, and what does not fit scrolls.
 */
@Composable
fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val height = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height - safeTop()).toDp() }
    DropdownMenu(expanded, onDismissRequest, modifier.heightIn(max = (height - MARGIN).coerceAtLeast(MARGIN)), content = content)
}

private val MARGIN = 48.dp
