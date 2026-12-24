package com.aura.launcher.notes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NotesTest {

    @get:Rule val dir = TemporaryFolder()
    private val file by lazy { File(dir.root, "notes.json") }
    private var now = 1_000_000_000_000L

    private fun notes(at: File = file) = Notes(at, CoroutineScope(Dispatchers.Unconfined), clock = { now }, io = Dispatchers.Unconfined)

    /** Saving follows the changes from behind: waits for [ok] to be true of a copy of what is on the disk. */
    private fun saved(ok: (Notes) -> Boolean): Notes {
        repeat(60) {
            val copy = File(dir.newFolder(), "notes.json")
            if (runCatching { file.copyTo(copy) }.isSuccess) notes(copy).let { if (ok(it)) return it }
            Thread.sleep(50)
        }
        throw AssertionError("not saved: " + file.takeIf { it.exists() }?.readText())
    }

    private fun Note.lines() = items!!.map { (if (it.done) "x " else "- ") + it.text }

    @Test fun aListIsKeptWithItsTicks() {
        val n = notes()
        val l = n.add("Compras", items = listOf("Leite", " Pão ", "", "leite"))
        assertEquals(listOf("- Leite", "- Pão"), l.lines())
        n.change(l.id) { it.tick(setOf(1), true) }
        n.change(l.id) { it.plus(listOf("Ovos")) }
        val again = saved { it.get(l.id)?.items?.size == 3 }.get(l.id)!!
        assertEquals(listOf("x Leite", "- Pão", "- Ovos"), again.lines())
        assertEquals(1, again.done)
    }

    @Test fun wantedAgainComesBackUnticked() {
        val n = notes()
        val l = n.add("Compras", items = listOf("Pão", "Café"))
        n.change(l.id) { it.tick(setOf(1), true) }
        assertEquals(listOf("- Café", "- Pão"), n.change(l.id) { it.plus(listOf("pao", "cafe")) }!!.lines())
    }

    @Test fun anotherOrderKeepsWhatWasTicked() {
        val n = notes()
        val l = n.add("Mala", items = listOf("Sunga", "Protetor", "Livro"))
        n.change(l.id) { it.tick(setOf(3), true) }
        val now = n.change(l.id) { it.arranged(listOf("Livro", "Chinelo", "Sunga")) }!!
        assertEquals(listOf("x Livro", "- Chinelo", "- Sunga"), now.lines())
        // O número de um item que saiu não passa a ser de outro.
        assertEquals(listOf(3, 4, 1), now.items!!.map { it.id })
    }

    @Test fun deletedCanComeBackForAWhile() {
        val n = notes()
        val a = n.add("Wi-Fi", "rede da casa"); val b = n.add("Outra", "x")
        assertTrue(n.remove(a.id)); assertNull(n.get(a.id)); assertFalse(n.remove(a.id))
        assertEquals(listOf(b.id), n.list().map { it.id })
        assertEquals("rede da casa", n.restore(a.id)!!.text)
        n.remove(a.id)
        saved { it.get(a.id) == null && it.get(b.id) != null }
        now += 29 * 86_400_000L; assertNotNull(saved { true }.restore(a.id))
        now += 2 * 86_400_000L; val later = saved { true }; assertNull(later.restore(a.id))
        assertEquals(b.id + 1, later.add("Nova", "y").id)
    }

    @Test fun nothingWrittenIsNothingKept() {
        val n = notes()
        val a = n.add(); assertTrue(n.list().isEmpty())
        n.remove(a.id); assertTrue(n.all.value.isEmpty())
        val same = n.add("A", "b"); val at = same.at
        now += 5_000; n.change(same.id) { it.copy(text = "b") }
        assertEquals(at, n.get(same.id)!!.at)
    }

    @Test fun findsByWhatIsInside() {
        val n = notes()
        n.add("Encanador", "Seu João, cobra 150"); n.add("Compras", items = listOf("Café", "Açúcar")); n.add("Ideias", "presente do João")
        fun found(w: String) = Notes.matching(n.list(), w).map { it.name }
        assertEquals(listOf("Encanador"), found("joao 150").take(1)); assertEquals(2, found("joao 150").size)
        assertEquals(listOf("Compras"), found("ACUCAR")); assertEquals(emptyList<String>(), found("dentista")); assertEquals(3, found(" ").size)
    }

    @Test fun namedByHowItBegins() {
        assertEquals("Ligar pro banco", Note(1, text = "\n Ligar pro banco\nna segunda").name)
        assertEquals("na segunda", Note(1, text = "Ligar pro banco\nna segunda").gist)
        assertEquals("Pão", Note(1, items = listOf(NoteItem(1, "Pão"))).name)
        assertEquals("Compras\n☐ Pão\n☑ Leite", Note(1, "Compras", items = listOf(NoteItem(1, "Leite", true), NoteItem(2, "Pão"))).plain())
    }

    @Test fun saysWhenInAWord() {
        val zone = java.time.ZoneId.of("America/Sao_Paulo"); val today = java.time.LocalDate.of(2026, 12, 24)
        val was = java.util.Locale.getDefault(); java.util.Locale.setDefault(java.util.Locale.ENGLISH)
        fun said(t: String) = day(java.time.LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli(), today, zone)
        try {
            assertEquals(listOf("09:05", "23 Dec", "24 Dec 2025"), listOf("2026-12-24T09:05", "2026-12-23T23:59", "2025-12-24T09:05").map(::said))
        } finally { java.util.Locale.setDefault(was) }
    }

    @Test fun whatTheDiskRefusedIsTriedAgain() {
        val home = File(dir.root, "later"); home.writeText("in the way")
        val n = notes(File(home, "notes.json")); n.add("Nova", "x")
        assertTrue(home.isFile && home.delete())
        repeat(100) { if (File(home, "notes.json").exists()) return; Thread.sleep(50) }
        throw AssertionError("never saved")
    }

    @Test fun aFileItCannotReadIsKeptAside() {
        file.writeText("{\"last\":3,\"notes\":[{\"id\":")
        val n = notes(); n.add("Nova", "x")
        saved { it.list().size == 1 }
        assertEquals("{\"last\":3,\"notes\":[{\"id\":", dir.root.listFiles()!!.single { ".unread-" in it.name }.readText())
    }
}
