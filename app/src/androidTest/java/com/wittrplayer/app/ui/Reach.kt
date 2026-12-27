package com.wittrplayer.app.ui

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performScrollTo

/** A text field counts the room of its label, which stands outside it: a little may be cut off. */
private const val SHOWN = 0.85f

/**
 * What can be tapped and cannot be brought on screen in full: a button below the end of a screen that does not scroll. Each one is
 * first scrolled to, as a user would. Returns what it says and where it stands.
 */
fun SemanticsNodeInteractionsProvider.unreachable(): List<String> {
    fun SemanticsNode.isCut(): Boolean {
        val shown = layoutInfo.coordinates.boundsInRoot()   // the part that nothing cuts off
        return layoutInfo.isPlaced && size.width > 0 && size.height > 0 && run {
            // Something taller than the screen, such as a text field with a long note below it, never shows in full: enough to tap does
            val enough = 40f * layoutInfo.density.density
            shown.height < minOf(size.height * SHOWN, enough) || shown.width < minOf(size.width * SHOWN, enough)
        }
    }
    fun SemanticsNode.words(): String =
        config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: children.firstNotNullOfOrNull { child -> child.words().takeIf { it != "something" } } ?: "something"

    val found = mutableListOf<String>()
    val nodes = onAllNodes(hasClickAction())
    for (index in nodes.fetchSemanticsNodes().indices) {
        val node = runCatching { nodes[index].fetchSemanticsNode() }.getOrNull() ?: continue
        if (!node.isCut()) continue
        runCatching { nodes[index].performScrollTo() }
        val after = runCatching { nodes[index].fetchSemanticsNode() }.getOrNull() ?: continue
        if (after.isCut()) found += "\"${after.words()}\" of ${after.size} shows only ${after.layoutInfo.coordinates.boundsInRoot()}"
    }
    return found.distinct()
}
