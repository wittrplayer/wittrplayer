package com.wittrplayer.app.ui.components

import android.os.Build
import android.util.TypedValue
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.wittrplayer.app.ui.frame.safeArea
import kotlinx.coroutines.delay

/**
 * Every dialog of the app. It looks like the `AlertDialog` of Material, and differs where the window is too low for it: on a small
 * phone with large text, or on one that lies on its side. There Material cuts off what does not fit, a text field or the last
 * buttons, and nothing scrolls. Here the text scrolls between the title and the buttons while there is room for it, and where there
 * is not, the whole dialog scrolls, so that everything in it can be reached.
 *
 * A list in [text] needs a height of its own (`heightIn(max = ...)`), as a list inside something that scrolls always does.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    DialogArea(onDismissRequest, properties) {
        Surface(modifier, shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor, tonalElevation = AlertDialogDefaults.TonalElevation) {
            BoxWithConstraints {
                val window = constraints.maxHeight
                val field = remember { TypedField() }
                // The keyboard makes the dialog lower while it comes up, and what Compose scrolled to before that is out of sight again
                LaunchedEffect(window) {
                    delay(100)
                    field.showAgain()
                }
                Layout(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    content = {
                        Box(Modifier.padding(bottom = 16.dp)) {
                            if (title != null) CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                                ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                            }
                        }
                        Box(Modifier.verticalScroll(rememberScrollState()).onFocusChanged { field.hasFocus = it.hasFocus }.then(WholeField(field)).padding(bottom = 24.dp)) {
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

/**
 * The window of a dialog is as large as the screen, and the dialog stands in the middle of the [safeArea] in it. Android itself only moves a
 * dialog up for the keyboard. On a phone on its side a dialog can be taller than what is left, and its buttons stayed behind the keyboard.
 */
@Composable
private fun DialogArea(onDismissRequest: () -> Unit, properties: DialogProperties, dialog: @Composable () -> Unit) {
    val app = LocalActivity.current?.window
    Dialog(
        onDismissRequest,
        DialogProperties(properties.dismissOnBackPress, properties.dismissOnClickOutside, properties.securePolicy, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        // The icons of the status bar stay as they are on the screen below
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            val below = WindowCompat.getInsetsController(app ?: return@SideEffect, app.decorView)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = below.isAppearanceLightStatusBars
                isAppearanceLightNavigationBars = below.isAppearanceLightNavigationBars
            }
        }
        val outside = if (!properties.dismissOnClickOutside) Modifier else Modifier.pointerInput(onDismissRequest) { detectTapGestures { onDismissRequest() } }
        // Android 8 gives the cursor to the first text field of a window that opens, and the keyboard then hides what stands above that field.
        // Here the window itself takes it, so that the keyboard comes when the user taps the field, as on later versions
        val first = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) Modifier.focusTarget() else Modifier
        Box(Modifier.fillMaxSize().then(outside).then(first).safeArea(), contentAlignment = Alignment.Center) {
            // A tap beside the buttons is not a tap outside
            Box(Modifier.width(dialogWidth()).pointerInput(Unit) { detectTapGestures { } }, propagateMinConstraints = true) { dialog() }
        }
    }
}

/** As wide as Android makes a dialog: 320 dp, on a tablet 560, and never less than a share of the screen that the phone decides. */
@Composable
private fun dialogWidth(): Dp {
    val screen = LocalConfiguration.current
    val theme = LocalContext.current.theme
    val share = remember(screen, theme) {
        val value = TypedValue()
        val attribute = if (screen.screenWidthDp < screen.screenHeightDp) android.R.attr.windowMinWidthMinor else android.R.attr.windowMinWidthMajor
        if (theme.resolveAttribute(attribute, value, true) && value.type == TypedValue.TYPE_FRACTION) value.getFraction(1f, 1f) else 0f
    }
    val usual = if (screen.smallestScreenWidthDp >= 600) 560 else 320
    return maxOf(usual.toFloat(), screen.screenWidthDp * share).coerceAtMost(screen.screenWidthDp.toFloat()).dp
}

/**
 * Compose scrolls to the line that is typed in, and the rest of the text field, its label and its border, can stay behind the edge of what
 * scrolls. This asks for some room above and below that line too.
 */
private data class WholeField(val field: TypedField) : ModifierNodeElement<WholeFieldNode>() {
    override fun create() = WholeFieldNode(field)
    override fun update(node: WholeFieldNode) { node.field = field }
    override fun InspectorInfo.inspectableProperties() { name = "wholeField" }
}

/** The text field of a dialog that has the cursor, and how to scroll to it once more. */
private class TypedField {
    var hasFocus = false
    var scroll: (suspend () -> Unit)? = null

    suspend fun showAgain() { if (hasFocus) scroll?.invoke() }
}

private class WholeFieldNode(var field: TypedField) : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        field.scroll = { scrollTo(childCoordinates, boundsProvider) }
        scrollTo(childCoordinates, boundsProvider)
    }

    override fun onDetach() { field.scroll = null }

    private suspend fun scrollTo(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        if (!isAttached) return
        val around = with(requireDensity()) { 24.dp.toPx() }
        bringIntoView {
            val line = boundsProvider()
            if (line == null || !isAttached || !childCoordinates.isAttached) null
            else line.translate(requireLayoutCoordinates().localBoundingBoxOf(childCoordinates, clipBounds = false).topLeft).let { it.copy(top = it.top - around, bottom = it.bottom + around) }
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
