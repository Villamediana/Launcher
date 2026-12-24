package com.aura.launcher.notes

import android.util.Log
import com.aura.launcher.apps.normalizeText
import com.aura.launcher.data.readTextAtomically
import com.aura.launcher.data.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The person's notes and lists. One copy in memory, which the screens and the
 * assistant both change and both watch, and a file behind it that follows: a
 * letter typed or a thing ticked is already saved. Changed on the main thread only.
 */
class Notes(
    private val file: File,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** [last]: the last number given, so a deleted note's never comes back as another's. */
    @Serializable
    private data class Shelf(val last: Int = 0, val notes: List<Note> = emptyList())

    private var last = 0
    private val _all = MutableStateFlow(read())

    /** Everything, the deleted included, in the order it was made. */
    val all: StateFlow<List<Note>> = _all.asStateFlow()

    private val changed = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch(io) {
            for (x in changed) {
                val saved = runCatching { file.writeTextAtomically(json.encodeToString(Shelf.serializer(), Shelf(last, _all.value))) }
                    .onFailure { Log.e(TAG, "Could not save the notes; trying again", it) }.isSuccess
                // Someone typing changes it ten times a second; the file needs to follow, not to keep up.
                delay(if (saved) REST_MS else AGAIN_MS)
                if (!saved) changed.trySend(Unit)
            }
        }
    }

    private fun read(): List<Note> {
        if (!file.exists() && !File(file.path + ".bak").exists()) return emptyList()
        val shelf = runCatching { json.decodeFromString(Shelf.serializer(), file.readTextAtomically()) }.getOrElse {
            // Never written over: whatever is wrong with it, it is somebody's notes.
            Log.e(TAG, "Could not read the notes; the file is kept aside", it)
            runCatching { file.copyTo(File(file.path + ".unread-" + clock()), overwrite = true) }
            Shelf()
        }
        last = maxOf(shelf.last, shelf.notes.maxOfOrNull { it.id } ?: 0)
        return shelf.notes.filterNot { it.blank || (it.gone != 0L && clock() - it.gone > KEEP_MS) }
    }

    private fun set(notes: List<Note>) {
        _all.value = notes
        changed.trySend(Unit)
    }

    /** One that was not deleted. */
    fun get(id: Int): Note? = _all.value.firstOrNull { it.id == id && it.gone == 0L }

    /** Those not deleted, the last changed first. */
    fun list(): List<Note> = _all.value.filter { it.gone == 0L && !it.blank }.sortedByDescending { it.at }

    fun add(title: String = "", text: String = "", items: List<String>? = null): Note {
        val n = Note(++last, title.trim().take(Note.MAX_TITLE), text.take(Note.MAX_TEXT), at = clock()).let { if (items == null) it else it.arranged(items) }
        set(_all.value + n)
        return n
    }

    fun change(id: Int, how: (Note) -> Note): Note? {
        val old = get(id) ?: return null
        val new = how(old)
        if (new == old) return old
        return new.copy(id = id, at = clock()).also { n -> set(_all.value.map { if (it.id == id) n else it }) }
    }

    /** Deleted, and for some weeks still able to come back. One with nothing in it just goes. */
    fun remove(id: Int): Boolean {
        val n = get(id) ?: return false
        set(if (n.blank) _all.value - n else _all.value.map { if (it.id == id) it.copy(gone = clock()) else it })
        return true
    }

    fun restore(id: Int): Note? {
        if (_all.value.none { it.id == id }) return null
        set(_all.value.map { if (it.id == id) it.copy(gone = 0) else it })
        return get(id)
    }

    companion object {
        private const val TAG = "Notes"
        private const val REST_MS = 400L
        private const val AGAIN_MS = 3_000L
        private const val KEEP_MS = 30 * 86_400_000L
        private val json = Json { ignoreUnknownKeys = true }

        /** Those with any of [words] in them, the ones with most of them first; all of them when there are no words. */
        fun matching(notes: List<Note>, words: String): List<Note> {
            val w = normalizeText(words).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.distinct()
            if (w.isEmpty()) return notes
            return notes.map { n -> val t = normalizeText(n.title + "\n" + n.text + "\n" + n.items.orEmpty().joinToString("\n") { it.text }); n to w.count { it in t } }
                .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        }
    }
}
