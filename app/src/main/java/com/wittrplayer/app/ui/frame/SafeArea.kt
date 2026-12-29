package com.wittrplayer.app.ui.frame

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.theme.LocalFrameColors

/**
 * The one place that knows where Android itself draws (§7.5): the status bar, a camera cut-out, the three buttons or the gesture bar, and
 * the keyboard. Nothing that a user reads or taps stands there. Everything of the app stands in a [SafeArea], or takes [safeArea] from here:
 *
 * - every screen of the navigation graph, in AppShell, so a new screen has nothing to do. It uses no `WindowInsets` of its own
 * - the player, both panels, the welcome and the message that the storage is full
 * - the mini player, the card about an import and the messages, with [safeArea] for their own edges
 * - every dialog and menu, in `AppDialog` and `AppMenu`
 *
 * SafeAreaTest walks through all of it.
 */
private val androidDraws: WindowInsets @Composable get() = WindowInsets.safeDrawing

/** Room for what Android draws at these edges. What an outer one already left room for does not count twice. */
@Composable
fun Modifier.safeArea(edges: WindowInsetsSides = ALL): Modifier = windowInsetsPadding(androidDraws.only(edges))

/** How much Android draws at the bottom of the window, in pixels. */
@Composable
fun safeBottom(): Int = androidDraws.getBottom(LocalDensity.current)

/** The same at the top. */
@Composable
fun safeTop(): Int = androidDraws.getTop(LocalDensity.current)

private val ALL = WindowInsetsSides.Horizontal + WindowInsetsSides.Vertical

/**
 * A part of the window with its content clear of Android. The colour of the title bar goes on behind the status bar and beside the title
 * bar, and [color] everywhere else, so nothing looks cut off.
 *
 * @param edges the edges of the window that this part reaches
 */
@Composable
fun SafeArea(
    modifier: Modifier = Modifier, edges: WindowInsetsSides = ALL, color: Color = MaterialTheme.colorScheme.background, content: @Composable BoxScope.() -> Unit
) {
    val bar = LocalFrameColors.current.bar
    val title = remember { TitleBarHeight() }
    CompositionLocalProvider(LocalTitleBarHeight provides title) {
        Box(modifier.background(bar).windowInsetsPadding(androidDraws.only(edges).only(WindowInsetsSides.Top))) {
            Box(
                Modifier.fillMaxSize().background(color)
                    .drawBehind { drawRect(bar, size = Size(size.width, title.pixels.toFloat())) }
                    .windowInsetsPadding(androidDraws.only(edges).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                content = content
            )
        }
    }
}

private class TitleBarHeight { var pixels by mutableIntStateOf(0) }

private val LocalTitleBarHeight = staticCompositionLocalOf<TitleBarHeight?> { null }

/** The background of a title bar at the top of a [SafeArea], which goes on to the edges of the window. */
@Composable
internal fun Modifier.titleBar(): Modifier {
    val title = LocalTitleBarHeight.current
    return background(LocalFrameColors.current.bar).onSizeChanged { title?.pixels = it.height }
}

/** In place of a title bar that is away, so that its colour goes too. */
@Composable
internal fun NoTitleBar() {
    val title = LocalTitleBarHeight.current
    SideEffect { title?.pixels = 0 }
}

/**
 * The keyboard is on the screen. What stands at the bottom of the window beside the screen, the mini player and the card about an import,
 * would be behind it. They are away until the user has typed, and the screen has their room.
 */
@Composable
fun rememberIsTyping(): State<Boolean> {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    return remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
}

/**
 * The keyboard leaves so little of the window that the title bar would take the room of what is typed, as on a small phone on its side.
 * The title bar is away then. Back closes the keyboard, and the bar is there again.
 */
@Composable
internal fun rememberIsTooLowForTitle(): State<Boolean> {
    val keyboard = WindowInsets.ime
    val drawn = androidDraws
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    return remember(keyboard, drawn, density, window) {
        derivedStateOf {
            val typing = keyboard.getBottom(density)
            typing > 0 && window.containerSize.height - typing - drawn.getTop(density) < with(density) { LOW.roundToPx() }
        }
    }
}

private val LOW = 150.dp   // the title bar, and a text field with its label at large text
