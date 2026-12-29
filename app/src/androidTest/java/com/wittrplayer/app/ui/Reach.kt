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
    // By its ID and not by its number: a list that scrolls makes and drops rows, and the same number is then another button
    for (id in onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.id }) {
        val one = onNode(SemanticsMatcher("the same button") { it.id == id })
        val node = runCatching { one.fetchSemanticsNode() }.getOrNull() ?: continue
        if (!node.isCut()) continue
        runCatching { one.performScrollTo() }
        // That moves the nearest thing that scrolls. Inside a dialog that scrolls as a whole, the one around it has to move too
        var around = runCatching { one.fetchSemanticsNode() }.getOrNull()?.takeIf { it.isCut() }?.parent
        while (around != null) {
            val scroll = around.config.getOrNull(SemanticsActions.ScrollBy)?.action
            val now = runCatching { one.fetchSemanticsNode() }.getOrNull() ?: break
            if (!now.isCut()) break
            if (scroll != null) {
                val by = now.positionInRoot.y - around.positionInRoot.y
                runCatching { onNode(SemanticsMatcher("the one that scrolls") { it.id == around!!.id }).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) } }
            }
            around = around.parent
        }
        val after = runCatching { one.fetchSemanticsNode() }.getOrNull() ?: continue
        if (after.isCut()) found += "\"${after.words()}\" of ${after.size} shows only ${after.boundsInRoot}"
    }
    return found.distinct()
}
