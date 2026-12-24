package com.aura.launcher.notes

import com.aura.launcher.apps.normalizeText
import kotlinx.serialization.Serializable

/** One thing on a list. Its [id] is its own for as long as the list exists. */
@Serializable
data class NoteItem(val id: Int, val text: String, val done: Boolean = false)

/** A note, or, with [items], a list of things to tick. */
@Serializable
data class Note(
    val id: Int,
    val title: String = "",
    val text: String = "",
    /** Null in a note. */
    val items: List<NoteItem>? = null,
    /** The last item number given. */
    val last: Int = 0,
    /** When it last changed. */
    val at: Long = 0,
    /** When it was deleted; kept a while, to be able to come back. */
    val gone: Long = 0,
) {
    val isList: Boolean get() = items != null
    val done: Int get() = items.orEmpty().count { it.done }

    /** Nothing was written in it. */
    val blank: Boolean get() = title.isBlank() && text.isBlank() && items.orEmpty().all { it.text.isBlank() }

    /** What to call it: its title, or how it begins. */
    val name: String
        get() = title.trim().ifEmpty {
            (if (items != null) items.map { it.text } else text.lines()).firstOrNull { it.isNotBlank() }?.trim()?.take(60).orEmpty()
        }

    /** What is in it, after its name: a line or two for the shelf. */
    val gist: String
        get() = if (items != null) items.sortedBy { it.done }.map { it.text.trim() }.filter { it.isNotEmpty() }.take(6).joinToString(", ")
        else text.trim().let { if (title.isBlank()) it.substringAfter('\n', "") else it }.lines().filter { it.isNotBlank() }.take(3).joinToString("\n") { it.trim() }.take(200)

    /** More things on the list. One that is already there is not repeated: if it was ticked, it is wanted again. */
    fun plus(texts: List<String>): Note = clean(texts).fold(this) { n, t ->
        val all = n.items.orEmpty()
        val there = all.firstOrNull { same(it.text, t) }
        when {
            there == null -> n.copy(items = all + NoteItem(n.last + 1, t), last = n.last + 1)
            there.done -> n.copy(items = all - there + there.copy(done = false))
            else -> n
        }
    }

    /** The whole list again, in this order: what stays keeps its tick. */
    fun arranged(texts: List<String>): Note {
        val left = items.orEmpty().toMutableList()
        var n = last
        val now = clean(texts).map { t ->
            left.firstOrNull { same(it.text, t) }?.also { left -= it }?.copy(text = t) ?: NoteItem(++n, t)
        }
        return copy(items = now, last = n)
    }

    fun tick(ids: Set<Int>, on: Boolean) = copy(items = items?.map { if (it.id in ids) it.copy(done = on) else it })
    fun without(ids: Set<Int>) = copy(items = items?.filterNot { it.id in ids })
    fun say(item: Int, text: String) = copy(items = items?.map { if (it.id == item) it.copy(text = text) else it })

    /** As it goes to another app. */
    fun plain(): String = buildString {
        if (title.isNotBlank()) append(title.trim()).append('\n')
        if (items != null) items.sortedBy { it.done }.forEach { append(if (it.done) "☑ " else "☐ ").append(it.text.trim()).append('\n') } else append(text)
    }.trim()

    companion object {
        const val MAX_TITLE = 120
        const val MAX_TEXT = 100_000
        const val MAX_ITEM = 500
        private const val MAX_ITEMS = 500

        fun same(a: String, b: String) = normalizeText(a) == normalizeText(b)

        private fun clean(texts: List<String>) = texts.map { it.trim().take(MAX_ITEM) }.filter { it.isNotEmpty() }.distinctBy(::normalizeText).take(MAX_ITEMS)
    }
}
