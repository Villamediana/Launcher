package com.aura.launcher.notes

import android.content.res.Resources
import com.aura.launcher.R
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.AssistTool
import com.aura.launcher.ai.Foundry
import com.aura.launcher.apps.normalizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The person's notes and lists, in the assistant's hands. What it saves,
 * changes or opens is shown on the card as it is, so most requests end there
 * without another word; only looking for something goes back to the model.
 */
class NotesTool(
    private val notes: () -> Notes,
    /** Working by itself, with nobody to show a card to and a report still to make. */
    alone: Boolean = false,
) : AssistTool {

    override val name = "notes"
    override val final = !alone
    override val staysOnPhone = true

    override val definition: JsonObject = Foundry.function(
        name, DESCRIPTION,
        JsonObject(mapOf(
            "action" to text("save | change | find | show | delete | restore"),
            "id" to typed("integer", "Its number, when you know it"),
            "title" to text("save: a name for it, one to five words in the person's language. The others: which one, by its name, when you do not know the number"),
            "text" to text("save, change: all the words of a note, plain text, no Markdown"),
            "append" to text("change: words to put at the end of a note, keeping what is there"),
            "items" to texts("save: what goes on a checklist, one thing each, in the order they will be done or found. change: the whole list again in this order; what stays keeps its tick"),
            "add" to texts("change: more things for a list"),
            "check" to texts("change: things on a list to tick, by their words or numbers; [\"all\"] for all of them"),
            "uncheck" to texts("change: the same, to untick"),
            "drop" to texts("change: the same, to take off the list"),
            "rename" to text("change: its new name"),
            "words" to text("find: words to look for inside them; leave out to see what there is"),
            "more" to typed("boolean", "true when this request still needs something from you after this call"),
        )),
        listOf("action"),
    )

    override fun label(args: JsonObject, res: Resources): String {
        val title = args.s("title") ?: args.n("id")?.let { id -> notes().all.value.firstOrNull { it.id == id }?.name }.orEmpty()
        return when (args.s("action")) {
            "save" -> res.getString(R.string.notes_step_save, title)
            "change" -> res.getString(R.string.notes_step_change, title)
            "show" -> res.getString(R.string.notes_step_show, title)
            "delete" -> res.getString(R.string.notes_step_delete, title)
            "restore" -> res.getString(R.string.notes_step_restore, title)
            else -> res.getString(R.string.notes_step_find)
        }.trimEnd(' ', ':')
    }

    /** Not enough to go on; the model reads why and tries again. */
    private class Unclear(why: String) : Exception(why)

    override suspend fun run(args: JsonObject, host: AssistHost): String = withContext(Dispatchers.Main.immediate) {
        val out = try { act(args, host) } catch (e: Unclear) { "error: ${e.message}" }
        // Anything but "ok" gives the model another turn.
        if (args.b("more") == true && out.startsWith("ok: ")) "done: " + out.removePrefix("ok: ") else out
    }

    private fun act(args: JsonObject, host: AssistHost): String {
        val all = notes()
        return when (args.s("action")) {
            "save" -> {
                val title = args.s("title").orEmpty()
                val items = args.texts("items"); val text = args.s("text")
                if (items == null && text == null) throw Unclear("nothing to save: text for a note, items for a list")
                if (items != null && text != null) throw Unclear("a note has text and a list has items: send one of them, or save two")
                if (items != null) all.list().firstOrNull { it.isList && title.isNotEmpty() && Note.same(it.title, title) }?.let {
                    throw Unclear("there is already a list with this name. Change it (add puts more on it, items replaces it), or save this one under another name.\n${told(it)}")
                }
                val n = all.add(title, text.orEmpty(), items)
                host.showNote(n.id)
                "ok: saved, on the card. ${told(n)}"
            }
            "change" -> change(all, args, host)
            "find" -> {
                val live = all.list()
                val words = args.s("words")
                when {
                    args.n("id") != null || args.s("title") != null -> "found:\n" + told(which(args, live), WHOLE)
                    words == null -> "found: " + names(live)
                    else -> {
                        val hits = Notes.matching(live, words)
                        if (hits.isEmpty()) "found: nothing with those words. " + names(live)
                        else {
                            var room = WHOLE
                            val (told, rest) = hits.map { n -> n to told(n, EACH) }.partition { (_, t) -> (room > 0).also { room -= t.length } }
                            "found:\n" + told.joinToString("\n\n") { it.second } + if (rest.isEmpty()) "" else "\n\nAlso: " + names(rest.map { it.first })
                        }
                    }
                }
            }
            "show" -> which(args, all.list()).let { host.showNote(it.id); "ok: on the card. ${told(it)}" }
            "delete" -> which(args, all.list()).let { all.remove(it.id); host.showNote(it.id); "ok: deleted #${it.id} \"${it.name}\"; restore brings it back" }
            "restore" -> which(args, all.all.value.filter { it.gone != 0L }.sortedByDescending { it.gone }).let {
                host.showNote(it.id); "ok: back, on the card. ${told(all.restore(it.id)!!)}"
            }
            else -> throw Unclear("action is save, change, find, show, delete or restore")
        }
    }

    private fun change(all: Notes, args: JsonObject, host: AssistHost): String {
        val text = args.s("text"); val append = args.s("append"); val rename = args.s("rename")
        val items = args.texts("items"); val add = args.texts("add")
        val check = args.texts("check"); val uncheck = args.texts("uncheck"); val drop = args.texts("drop")
        val forList = listOf(items, add, check, uncheck, drop).any { it != null }
        val forNote = text != null || append != null
        if (!forList && !forNote && rename == null) throw Unclear("say what changes")
        val old = which(args, all.list(), if (forList) true else if (forNote) false else null)
        if (forList && !old.isList) throw Unclear("#${old.id} is a note: change its text, or save a list")
        if (forNote && old.isList) throw Unclear("#${old.id} is a list: use add, check, uncheck, drop or items")
        val lost = ArrayList<String>()
        fun ids(said: List<String>?): Set<Int> = said.orEmpty().flatMap { s -> old.itemsCalled(s).also { if (it.isEmpty()) lost += s } }.toSet()
        val gone = ids(drop); val on = ids(check); val off = ids(uncheck)
        val now = all.change(old.id) { o ->
            var n = o
            if (rename != null) n = n.copy(title = rename.take(Note.MAX_TITLE))
            if (text != null) n = n.copy(text = text.take(Note.MAX_TEXT))
            if (append != null) n = n.copy(text = listOf(n.text.trimEnd(), append).filter { it.isNotEmpty() }.joinToString("\n").take(Note.MAX_TEXT))
            if (items != null) n = n.arranged(items)
            n = n.without(gone).tick(on, true).tick(off, false)
            if (add != null) n = n.plus(add)
            n
        } ?: throw Unclear("it is gone")
        host.showNote(now.id)
        return if (lost.isEmpty()) "ok: changed, on the card. ${told(now)}"
        else "warning: could not tell which thing on the list is ${lost.joinToString { "\"$it\"" }}; the rest was done. ${told(now)}"
    }

    /** The one they mean: by number, by name, or by a name that is part of it ("lista de compras" is "Compras"). */
    private fun which(args: JsonObject, among: List<Note>, list: Boolean? = null): Note {
        args.n("id")?.let { id -> return among.firstOrNull { it.id == id } ?: throw Unclear("there is no #$id. ${names(among)}") }
        val title = args.s("title") ?: throw Unclear("say which one, by id or title. ${names(among)}")
        val said = normalizeText(title)
        val kind = among.filter { list == null || it.isList == list }.ifEmpty { among }
        val hits = kind.filter { normalizeText(it.name) == said }.ifEmpty { kind.filter { n -> normalizeText(n.name).let { said in it || it in said } } }
        return hits.singleOrNull() ?: throw Unclear(if (hits.isEmpty()) "there is no \"$title\". ${names(among)}" else "\"$title\" could be more than one. ${names(hits)}")
    }

    private fun Note.itemsCalled(said: String): List<Int> {
        val all = items.orEmpty()
        if (said.trim().equals("all", ignoreCase = true)) return all.map { it.id }
        val w = normalizeText(said)
        all.firstOrNull { normalizeText(it.text) == w }?.let { return listOf(it.id) }
        said.trim().removePrefix("#").toIntOrNull()?.let { id -> if (all.any { it.id == id }) return listOf(id) }
        return if (w.isEmpty()) emptyList() else all.filter { w in normalizeText(it.text) }.map { it.id }.takeIf { it.size == 1 }.orEmpty()
    }

    private fun names(list: List<Note>): String =
        if (list.isEmpty()) "There are none." else "There are:\n" + list.take(MOST_NAMES).joinToString("\n", transform = ::head) + if (list.size > MOST_NAMES) "\n(${list.size - MOST_NAMES} older ones; find them by words)" else ""

    private fun head(n: Note) = "#${n.id} ${if (n.isList) "list" else "note"} \"${n.name}\" (${if (n.isList) "${n.done} of ${n.items.orEmpty().size} done, " else ""}${WHEN.format(Instant.ofEpochMilli(n.at).atZone(ZoneId.systemDefault()))})"

    private fun told(n: Note, most: Int = EACH): String {
        val body = if (n.items != null) n.items.joinToString("\n") { "${it.id} [${if (it.done) "x" else " "}] ${it.text}" } else n.text
        return head(n) + "\n" + if (body.length > most) body.take(most) + "… (cut; find it by its id for all of it)" else body
    }

    companion object {
        private const val EACH = 4_000
        private const val WHOLE = 24_000
        private const val MOST_NAMES = 80
        private val WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        private val DESCRIPTION = """
The person's own notes and checklists, kept on the phone: they open, write and tick them by hand too. save a new one, change one, find (look inside them, for you to read), show (put one on the card for them), delete, restore a deleted one. What you save, change or show appears on the card as it is, ready to be ticked: do not write it out again in your answer.
""".trim()

        private fun typed(type: String, d: String) = buildJsonObject { put("type", type); put("description", d) }
        private fun text(d: String) = typed("string", d)
        private fun texts(d: String) = buildJsonObject { put("type", "array"); put("description", d); put("items", buildJsonObject { put("type", "string") }) }
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.let { p -> p.doubleOrNull?.toInt() ?: p.contentOrNull?.filter { it.isDigit() }?.toIntOrNull() }
        private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

        /** The things said, or null when none were: an empty list is as good as no list. */
        private fun JsonObject.texts(k: String): List<String>? = when (val v = this[k]) {
            is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> v.contentOrNull?.lines()
            else -> null
        }?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
    }
}
