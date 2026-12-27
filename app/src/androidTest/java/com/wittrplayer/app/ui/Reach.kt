package com.wittrplayer.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performScrollTo

/** A text field counts the room of its label, and a radio button the room for a finger around it: a little may be cut off. */
private const val SHOWN = 0.75f

/**
 * What can be tapped and cannot be brought on screen in full: a button below the end of a screen that does not scroll. Each one is
 * first scrolled to, as a user would. Returns what it says and where it stands.
 */
fun SemanticsNodeInteractionsProvider.unreachable(): List<String> {
    fun SemanticsNode.isCut(): Boolean {
        val shown = boundsInRoot   // the part that nothing cuts off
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
        // That moves the nearest thing that scrolls. Inside a dialog that scrolls as a whole, the one around it has to move too
        var around = runCatching { nodes[index].fetchSemanticsNode() }.getOrNull()?.takeIf { it.isCut() }?.parent
        while (around != null) {
            val scroll = around.config.getOrNull(SemanticsActions.ScrollBy)?.action
            val now = runCatching { nodes[index].fetchSemanticsNode() }.getOrNull() ?: break
            if (!now.isCut()) break
            if (scroll != null) {
                val by = now.positionInRoot.y - around.positionInRoot.y
                runCatching { onNode(SemanticsMatcher("the one that scrolls") { it.id == around!!.id }).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) } }
            }
            around = around.parent
        }
        val after = runCatching { nodes[index].fetchSemanticsNode() }.getOrNull() ?: continue
        if (after.isCut()) found += "\"${after.words()}\" of ${after.size} shows only ${after.boundsInRoot}"
    }
    return found.distinct()
}
