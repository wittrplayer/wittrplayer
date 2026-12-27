package com.wittrplayer.workflow

import com.google.gson.JsonObject

/** One thing on screen, as Compose describes it to a screen reader. The place is in pixels of the screen. */
class Node(
    val index: Int, val parent: Int, val window: Int, val left: Int, val top: Int, val right: Int, val bottom: Int,
    val text: String?, val desc: String?, val tag: String?, val role: String?, val isClickable: Boolean, val toggle: String?,
    val isSelected: Boolean?, val isEditable: Boolean, val isOff: Boolean, val scroll: Pair<Double, Double>?, val broken: String?
) {
    val label get() = text ?: desc
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2
    val width get() = right - left
    val height get() = bottom - top
    val isShown get() = right > left && bottom > top
    fun overlaps(other: Node, by: Int = 2) = minOf(right, other.right) - maxOf(left, other.left) > by && minOf(bottom, other.bottom) - maxOf(top, other.top) > by
    override fun toString() = "\"${(label ?: tag ?: role ?: "").take(60)}\" at $left,$top-$right,$bottom"
}

/** Everything the app shows at one moment, window by window. The last window is on top: a dialog or a menu. */
class Screen(json: JsonObject?) {
    /** The main thread did not answer. */
    val isFrozen = json?.has("frozen") == true
    val windows: List<List<Node>> = json?.getAsJsonArray("windows")?.mapIndexed { w, window ->
        window.asJsonObject.getAsJsonArray("nodes").mapIndexed { i, element ->
            val o = element.asJsonObject
            val b = o.getAsJsonArray("b")
            fun text(name: String) = o.get(name)?.asString
            Node(
                i, o.get("p").asInt, w, b[0].asInt, b[1].asInt, b[2].asInt, b[3].asInt, text("text"), text("desc"), text("tag"), text("role"),
                o.has("click"), text("toggle"), o.get("selected")?.asBoolean, o.has("edit"), o.has("off"),
                o.getAsJsonArray("scroll")?.let { it[0].asDouble to it[1].asDouble }, text("broken")
            )
        }
    }.orEmpty()

    /** The nodes of the window on top that are on screen. */
    val top: List<Node> = (windows.lastOrNull { w -> w.any { it.isShown && it.label != null } } ?: emptyList()).filter { it.isShown }
    val all: List<Node> = windows.flatten().filter { it.isShown }
    val hasDialog get() = windows.count { w -> w.any { it.isShown } } > 1

    fun parent(node: Node): Node? = windows[node.window].getOrNull(node.parent)
    fun ancestors(node: Node): Sequence<Node> = generateSequence(parent(node)) { parent(it) }
    fun descendants(node: Node): List<Node> = windows[node.window].filter { other -> ancestors(other).any { it === node } }

    fun find(label: String): Node? = top.lastOrNull { matches(it, label) }
    fun findAll(label: String): List<Node> = top.filter { matches(it, label) }
    fun has(label: String) = find(label) != null
    fun tagged(tag: String): Node? = all.firstOrNull { it.tag == tag }

    /** The row that a text stands in: the nearest thing around it that can be tapped. */
    fun row(node: Node): Node = if (node.isClickable) node else ancestors(node).firstOrNull { it.isClickable } ?: parent(node)?.let(::parent) ?: node

    /** What the screen says, for a report. */
    fun words(): String = top.mapNotNull { it.label?.replace('\n', ' ')?.take(50) }.distinct().take(40).joinToString(" | ")

    companion object {
        /** "Play *" matches every label that starts with "Play ". */
        fun matches(node: Node, label: String): Boolean {
            val own = node.label ?: return false
            return if (label.endsWith("*")) own.startsWith(label.dropLast(1)) || node.desc?.startsWith(label.dropLast(1)) == true
            else own == label || node.desc == label
        }
    }
}
