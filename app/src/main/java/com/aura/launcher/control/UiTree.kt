package com.aura.launcher.control

/** A rectangle in screen pixels. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val empty: Boolean get() = width <= 0 || height <= 0
}

/** What the reader needs from a view in another app's window (an AccessibilityNodeInfo, or a fake in tests). */
interface UiNode {
    val className: String?
    val text: String?
    val description: String?
    val hint: String?
    val viewId: String?
    val clickable: Boolean
    val longClickable: Boolean
    val editable: Boolean
    val scrollable: Boolean
    val checkable: Boolean
    val checked: Boolean
    val focused: Boolean
    val enabled: Boolean
    val selected: Boolean
    val visible: Boolean
    val bounds: Box
    val children: List<UiNode>
}

/** One thing on the screen the model can name by its number. */
data class Element(
    val id: Int,
    val role: String,
    val label: String,
    val state: List<String>,
    val bounds: Box,
    /** What an action on this element acts on. */
    val node: UiNode,
)

/**
 * The screen as a short numbered list, the way the model reads it.
 *
 * What a person can act on (buttons, fields, switches, lists) becomes one
 * line each, carrying the words inside it; text outside any control is kept
 * too, as context. Text inside a control is not repeated on its own line.
 * Capped, in reading order — a long feed is mostly the same row again.
 */
object UiTree {

    const val MAX_ELEMENTS = 140
    private const val MAX_LABEL = 90

    fun elements(roots: List<UiNode>, screen: Box): List<Element> {
        val found = ArrayList<Pair<String, Triple<String, List<String>, Pair<Box, UiNode>>>>()
        fun visit(node: UiNode, insideControl: Boolean) {
            if (!node.visible) return
            val b = clip(node.bounds, screen)
            if (b.empty) return
            val control = node.clickable || node.longClickable || node.editable || node.checkable ||
                (node.scrollable && node.children.isNotEmpty())
            if (control) {
                val label = labelOf(node).ifBlank { if (node.scrollable) "" else childText(node) }
                found += roleOf(node) to Triple(label, stateOf(node), b to node)
            } else if (!insideControl) {
                val own = ownText(node)
                if (own.isNotBlank()) found += (if (isImage(node)) "image" else "text") to Triple(own, emptyList(), b to node)
            }
            // A scrolling list is a control, but its rows are what one taps.
            val passInside = control && !node.scrollable
            node.children.forEach { visit(it, insideControl || passInside) }
        }
        roots.forEach { visit(it, false) }
        return found
            .distinctBy { (role, t) -> role + t.third.first + t.first }
            .sortedWith(compareBy({ it.second.third.first.top / 24 }, { it.second.third.first.left }))
            .take(MAX_ELEMENTS)
            .mapIndexed { i, (role, t) -> Element(i + 1, role, t.first.take(MAX_LABEL), t.second, t.third.first, t.third.second) }
    }

    /** "3 button \"Send\" [disabled]" — one per line. */
    fun format(elements: List<Element>): String = elements.joinToString("\n") { e ->
        buildString {
            append(e.id).append(' ').append(e.role)
            if (e.label.isNotBlank()) append(" \"").append(e.label.replace('\n', ' ')).append('"')
            if (e.state.isNotEmpty()) append(" [").append(e.state.joinToString(", ")).append(']')
        }
    }

    /**
     * Everything written on screen, top to bottom, for reading rather than
     * acting: whole texts (not cut like labels), each once, up to [max]
     * characters.
     */
    fun text(roots: List<UiNode>, screen: Box, max: Int = 4_000): String {
        val seen = HashSet<String>()
        val out = StringBuilder()
        fun visit(n: UiNode) {
            if (out.length >= max || !n.visible) return
            val b = n.bounds
            if (b.right <= screen.left || b.left >= screen.right || b.bottom <= screen.top || b.top >= screen.bottom) return
            val own = ownText(n)
            if (own.isNotBlank() && seen.add(own)) out.append(own.trim()).append('\n')
            n.children.forEach(::visit)
        }
        roots.forEach(::visit)
        return out.toString().take(max).trim()
    }

    private fun clip(b: Box, screen: Box) = Box(
        maxOf(b.left, screen.left), maxOf(b.top, screen.top),
        minOf(b.right, screen.right), minOf(b.bottom, screen.bottom),
    )

    private fun ownText(n: UiNode): String =
        listOfNotNull(n.text, n.description).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")

    private fun labelOf(n: UiNode): String {
        val own = ownText(n)
        if (own.isNotBlank()) return own
        n.hint?.takeIf { it.isNotBlank() }?.let { return it }
        return n.viewId?.substringAfterLast('/')?.replace('_', ' ').orEmpty()
    }

    private fun childText(n: UiNode): String {
        val parts = ArrayList<String>()
        fun walk(c: UiNode) {
            if (parts.sumOf { it.length } > MAX_LABEL) return
            if (!c.visible) return
            ownText(c).takeIf { it.isNotBlank() }?.let { parts += it }
            c.children.forEach(::walk)
        }
        n.children.forEach(::walk)
        return parts.distinct().joinToString(" · ")
    }

    private fun isImage(n: UiNode) = n.className?.contains("Image") == true

    private fun roleOf(n: UiNode): String {
        val c = n.className.orEmpty()
        return when {
            n.editable || c.contains("EditText") -> "field"
            c.contains("Switch") || c.contains("Toggle") -> "switch"
            c.contains("CheckBox") -> "checkbox"
            c.contains("RadioButton") -> "radio"
            n.scrollable -> "list"
            c.contains("Image") -> "image-button"
            c.contains("Tab") -> "tab"
            else -> "button"
        }
    }

    private fun stateOf(n: UiNode): List<String> = buildList {
        if (n.checkable) add(if (n.checked) "on" else "off")
        if (n.selected) add("selected")
        if (n.focused) add("focused")
        if (!n.enabled) add("disabled")
        if (n.scrollable) add("scrolls")
        if (n.longClickable && !n.clickable) add("long-press")
    }
}
