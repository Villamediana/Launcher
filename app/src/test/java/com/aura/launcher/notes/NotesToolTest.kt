package com.aura.launcher.notes

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import com.aura.launcher.ai.AiConfig
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.AssistToolbox
import com.aura.launcher.ai.Assistant
import com.aura.launcher.ai.Conversation
import com.aura.launcher.ai.FoundryClient
import com.aura.launcher.ui.theme.AuraTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class NotesToolTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: AuraApp get() = ApplicationProvider.getApplicationContext()
    private val notes get() = app.notes
    private val tool = NotesTool({ app.notes })
    private val shown = ArrayList<Int>()
    private val host = object : AssistHost {
        override val context: Context get() = app
        override fun close() {}
        override fun showNote(id: Int) { shown += id }
    }

    @Before fun empty() { notes.all.value.toList().forEach { n -> notes.change(n.id) { Note(n.id) }; notes.remove(n.id) } }

    private fun call(json: String) = runBlocking { tool.run(Json.parseToJsonElement(json).jsonObject, host) }
    private fun lines(id: Int) = notes.get(id)!!.items!!.map { (if (it.done) "x " else "- ") + it.text }

    @Test fun makesAListAndTicksItByName() {
        val out = call("""{"action":"save","title":"Compras","items":["Leite","Queijo minas","Queijo prato"]}""")
        val id = notes.list().single().id
        assertTrue(out, out.startsWith("ok: ") && "#$id list \"Compras\" (0 of 3 done" in out && "2 [ ] Queijo minas" in out)
        // Num pedido só, sem procurar antes: "risca o leite da lista de compras e põe ovos".
        assertTrue(call("""{"action":"change","title":"lista de compras","check":["leite"],"add":["Ovos"]}""").startsWith("ok: "))
        assertEquals(listOf("x Leite", "- Queijo minas", "- Queijo prato", "- Ovos"), lines(id))
        // Dois queijos: não adivinha, e faz o resto.
        val doubt = call("""{"action":"change","id":$id,"drop":["queijo","Ovos"]}""")
        assertTrue(doubt, doubt.startsWith("warning: ") && "\"queijo\"" in doubt)
        assertEquals(listOf("x Leite", "- Queijo minas", "- Queijo prato"), lines(id))
        call("""{"action":"change","id":"$id","drop":["2"],"check":["all"]}"""); assertEquals(listOf("x Leite", "x Queijo prato"), lines(id))
        call("""{"action":"change","id":$id,"items":["Queijo prato","Pão"],"rename":"Feira"}""")
        assertEquals("Feira", notes.get(id)!!.title); assertEquals(listOf("x Queijo prato", "- Pão"), lines(id))
        assertEquals(setOf(id), shown.toSet())
    }

    @Test fun doesNotStartTheSameListTwice() {
        call("""{"action":"save","title":"Compras","items":["Leite"]}""")
        val out = call("""{"action":"save","title":"compras","items":["Pão"]}""")
        assertTrue(out, out.startsWith("error: ") && "Leite" in out)
        assertEquals(1, notes.list().size)
    }

    @Test fun writesFindsAndBringsBackANote() {
        call("""{"action":"save","title":"Encanador","text":"Seu João, 150 a visita"}""")
        call("""{"action":"save","title":"Mala","items":["Sunga"]}""")
        val id = notes.list().first { !it.isList }.id
        call("""{"action":"change","title":"encanador","append":"Só de manhã"}""")
        assertEquals("Seu João, 150 a visita\nSó de manhã", notes.get(id)!!.text)
        // Procurar volta para ele ler: não termina o pedido.
        val found = call("""{"action":"find","words":"joao visita"}""")
        assertTrue(found, found.startsWith("found:") && "Só de manhã" in found && "Sunga" !in found)
        assertTrue(call("""{"action":"find"}""").let { "Encanador" in it && "Mala" in it && "Sunga" !in it })
        assertTrue("Encanador" in call("""{"action":"find","words":"dentista"}"""))
        assertTrue(call("""{"action":"change","id":$id,"add":["x"]}""").startsWith("error: "))
        assertTrue(call("""{"action":"delete","id":$id}""").startsWith("ok: ")); assertNull(notes.get(id))
        assertTrue(call("""{"action":"show","id":$id}""").startsWith("error: "))
        assertTrue(call("""{"action":"restore","title":"Encanador"}""").startsWith("ok: ")); assertEquals("Encanador", notes.get(id)!!.title)
        assertTrue(call("""{"action":"show","title":"Mala","more":true}""").startsWith("done: "))
    }

    @Test fun theModelTakesItsDescription() {
        assertTrue((tool.definition["description"] as JsonPrimitive).content.length <= 1_000)
        val all = AssistToolbox.all(app); assertEquals(1, all.count { it.name == "notes" }); assertTrue(all.single { it.name == "notes" }.final)
        // Sozinho ainda tem o que relatar, e a definição é a mesma (o começo guardado em cache).
        val alone = NotesTool({ app.notes }, alone = true); assertFalse(alone.final); assertEquals(tool.definition, alone.definition)
        assertEquals("Salvando: Compras", tool.label(Json.parseToJsonElement("""{"action":"save","title":"Compras"}""").jsonObject, app.resources))
        assertEquals("Salvando", tool.label(Json.parseToJsonElement("""{"action":"save"}""").jsonObject, app.resources))
    }

    @Test fun oneRequestAndTheListIsOnTheCard() {
        val server = MockWebServer().apply { start() }
        fun reply(args: String) = server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                listOf(
                    """{"type":"response.output_item.done","item":{"type":"function_call","name":"notes","call_id":"c1","arguments":${JsonPrimitive(args)}}}""",
                    """{"type":"response.completed","response":{"usage":{"input_tokens":1,"output_tokens":1}}}""",
                ).joinToString("") { "data: $it\n\n" },
            ),
        )
        reply("""{"action":"save","title":"Mala da praia","items":["Sunga","Chinelo"]}""")
        val a = Assistant(
            app, CoroutineScope(Dispatchers.Unconfined), foundry = { FoundryClient({ server.url("/").toString() }, { "k" }) },
            config = { AiConfig("x", true, "dep", "gpt-6-luna") }, tools = { listOf(tool) }, lastSent = { 0 }, markSent = {}, conversation = Conversation(),
            serverNote = { "" }, memoryNote = { "" }, browserPage = { null }, openNote = { "list #9 \"Feira [x]\"" }, notifyDone = { _, _ -> },
        )
        a.ask("monta uma mala pra praia", host)
        // The notes change on the main thread, which here is this one: it has to be let run.
        repeat(300) { if (a.state.value.turns.single().done) return@repeat; shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }
        val turn = a.state.value.turns.single()
        val id = notes.list().single().id
        assertEquals(listOf(id), turn.notes); assertNull(turn.error); assertEquals(1, server.requestCount)
        assertTrue(server.takeRequest().body.readUtf8().contains("open in front of them: list #9 \\\"Feira x \\\""))
        server.shutdown()
    }

    @Test fun tickedOnTheCardIsTicked() {
        val l = notes.add("Compras", items = (1..10).map { "Coisa $it" })
        var opened: Note? = null
        rule.setContent { AuraTheme { Column { NoteCard(notes, l.id) { opened = it } } } }
        rule.onNodeWithText("Mais 2").assertExists()
        rule.onNodeWithTag("tick:Coisa 3").performClick()
        rule.onNode(hasText("Coisa 5") and hasClickAction()).performClick()
        assertEquals(setOf(3, 5), notes.get(l.id)!!.items!!.filter { it.done }.map { it.id }.toSet())
        rule.onNodeWithText("2/10").assertExists(); rule.onNodeWithText("Coisa 3").assertExists()
        rule.onNodeWithText("Compras").performClick(); assertEquals(l.id, opened!!.id)
        rule.runOnUiThread { notes.remove(l.id) }
        rule.onNodeWithText("Desfazer").performClick()
        rule.onNodeWithText("Coisa 1").assertExists()
    }
}
