package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * Every dialog of the app. It looks like the `AlertDialog` of Material, and differs where the window is too low for it: on a small
 * phone with large text, or on one that lies on its side. There Material cuts off what does not fit, a text field or the last
 * buttons, and nothing scrolls. Here the text scrolls between the title and the buttons while there is room for it, and where there
 * is not, the whole dialog scrolls, so that everything in it can be reached.
 *
 * A list in [text] needs a height of its own (`heightIn(max = ...)`), as a list inside something that scrolls always does.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties()
) {
    BasicAlertDialog(onDismissRequest, modifier, properties) {
        Surface(shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor, tonalElevation = AlertDialogDefaults.TonalElevation) {
            BoxWithConstraints {
                val window = constraints.maxHeight
                Layout(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    content = {
                        Box(Modifier.padding(bottom = 16.dp)) {
                            if (title != null) CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                                ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                            }
                        }
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                            // What scrolls by itself, as the choices of a setting do, may not be measured without an end. It gets
                            // a height that nothing reaches, and is then as tall as what it holds
                            Layout(content = {
                                if (text != null) CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                                    ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                                }
                            }) { parts, limits ->
                                val placed = parts.map { it.measure(limits.copy(minHeight = 0, maxHeight = TALLEST_TEXT)) }
                                layout(placed.maxOfOrNull { it.width } ?: 0, placed.maxOfOrNull { it.height } ?: 0) { placed.forEach { it.placeRelative(0, 0) } }
                            }
                        }
                        // As Material places them: at the end of the row, and below each other when they do not fit side by side
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                    dismissButton?.invoke()
                                    confirmButton()
                                }
                            }
                        }
                    }
                ) { (heading, body, buttons), constraints ->
                    val wide = Constraints(minWidth = constraints.minWidth, maxWidth = constraints.maxWidth)
                    val placedHeading = if (title != null) heading.measure(wide) else null
                    val placedButtons = buttons.measure(Constraints(maxWidth = constraints.maxWidth))
                    val around = placedButtons.height + (placedHeading?.height ?: 0)
                    // The text scrolls in what the window leaves it. Less than this is no use: then all of the dialog scrolls
                    val room = DialogRoom.forText(window, 48.dp.roundToPx(), around)
                    val placedBody = if (text != null) body.measure(wide.copy(maxHeight = room)) else null
                    val height = around + (placedBody?.height ?: 0)
                    val width = maxOf(placedButtons.width, placedHeading?.width ?: 0, placedBody?.width ?: 0, constraints.minWidth)
                    layout(width, height) {
                        placedHeading?.placeRelative(0, 0)
                        placedBody?.placeRelative(0, placedHeading?.height ?: 0)
                        placedButtons.placeRelative(width - placedButtons.width, height - placedButtons.height)
                    }
                }
            }
        }
    }
}

/** In pixels. No text of a dialog is this tall. */
private const val TALLEST_TEXT = 100_000

/** How much of the height of a dialog its text gets. */
internal object DialogRoom {
    /** A text of at least this height is worth scrolling in: two fifths of the window, and never less than two rows of a list. */
    fun leastForText(window: Int, padding: Int): Int = maxOf((window - padding) * 2 / 5, padding * 2)

    /**
     * The most height for the text between a title and buttons that take [around]: what the [window] leaves it, less the [padding]
     * of the dialog. When that is less than [leastForText], the text may be that tall, and the dialog is then taller than its
     * window and scrolls as a whole.
     */
    fun forText(window: Int, padding: Int, around: Int): Int = maxOf(window - padding - around, leastForText(window, padding))
}
