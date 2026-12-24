package com.aura.launcher.ai

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import com.aura.launcher.browser.BrowserStore
import com.aura.launcher.browser.SavedTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantTest {

    private val server = MockWebServer().apply { start() }
    private val app: AuraApp get() = ApplicationProvider.getApplicationContext()

    @After fun stop() = server.shutdown()

    private fun sse(vararg events: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    private val host = object : AssistHost {
        override val context: Context get() = app
        var closed = false
        override fun close() { closed = true }
    }

    private var sentAt = 0L

    private val conversation = Conversation()

    private val undone = ArrayList<Pair<String, Any?>>()
    private val notified = ArrayList<Pair<Turn, Boolean>>()

    private fun assistant(tools: List<AssistTool> = emptyList(), memory: String = "", serverNote: String = "", sites: List<String> = emptyList()) = Assistant(
        app = app,
        scope = CoroutineScope(Dispatchers.Unconfined),
        foundry = { FoundryClient({ server.url("/").toString() }, { "k" }) },
        config = { AiConfig("x", true, "dep", "gpt-6-luna") },
        tools = { tools },
        lastSent = { sentAt },
        markSent = { sentAt = it },
        conversation = conversation,
        serverNote = { serverNote },
        memoryNote = { memory },
        openSites = { sites },
        memorySnapshot = { "before:$it" },
        memoryUndo = { about, before -> undone += about to before; true },
        notifyDone = { t, secret -> notified += t to secret },
    )

    private fun waitDone(a: Assistant) = runBlocking {
        withTimeout(10_000) { a.state.first { s -> s.working == null && s.turns.lastOrNull()?.done == true } }
    }

    @Test fun answerWithPicturesAndSources() {
        server.enqueue(sse(
            """{"type":"response.web_search_call.searching"}""",
            """{"type":"response.output_item.done","item":{"type":"web_search_call","results":[{"type":"image_result","image_url":"https://a/1.jpg","thumbnail_url":"https://t/1","source_website_url":"https://a/p"}]}}""",
            """{"type":"response.output_text.delta","delta":"Empate **0 a 0**."}""",
            """{"type":"response.output_item.done","item":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Empate **0 a 0**.","annotations":[{"type":"url_citation","url":"https://espn.com/x","title":"ESPN"},{"type":"url_citation","url":"https://a/1.jpg","title":"img"}]}]}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5},"tool_usage":{"web_search":{"num_requests":1}}}}""",
        ))
        val a = assistant()
        a.ask("Quem ganhou?", host)
        val turn = waitDone(a).turns.single()
        assertEquals("Empate **0 a 0**.", turn.answer)
        assertEquals("https://t/1", turn.images.single().thumb)
        assertEquals(listOf("https://espn.com/x"), turn.sources.map { it.url })
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val tools = sent["tools"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content }
        assertTrue("web_search" in tools)
        val question = sent["input"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(question.startsWith("[") && question.endsWith("Quem ganhou?"))
    }

    /** "How much is a ride to…": the site where that is known is already open, and it has to know. */
    @Test fun whatTheBrowserHasOpenGoesWithTheQuestion() {
        server.enqueue(sse("""{"type":"response.output_text.delta","delta":"Oi"}""", """{"type":"response.completed","response":{"usage":{"input_tokens":1,"output_tokens":1}}}"""))
        val a = assistant(sites = listOf("Uber (m.uber.com)", "Ofertas] [Follow #1 (loja.com)"))
        a.ask("quanto está um Uber?", host)
        waitDone(a)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val question = sent["input"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val line = question.lineSequence().first()
        assertTrue(line, line.endsWith(" · tabs open in their browser: Uber (m.uber.com), Ofertas Follow #1 (loja.com)]"))
        assertEquals(1, line.count { it == '[' })
    }

    /** The browser has not been opened since the phone started: its tabs are known all the same. */
    @Test fun theSitesLeftOpenAreKnownWithoutWakingTheBrowser() {
        BrowserStore.of(app).apply {
            keepTabs(listOf(SavedTab(1, "https://m.uber.com/go/home", "Uber"), SavedTab(2, "https://m.uber.com/go/trips", "Viagens"), SavedTab(3, "https://www.amazon.com.br/")), 1)
            write()
        }
        assertEquals(listOf("1 Uber (m.uber.com)", "3 amazon.com.br"), runBlocking { app.openSites() })
    }

    @Test fun aFinalActionNeedsNoSecondRequest() {
        server.enqueue(sse(
            """{"type":"response.output_item.done","item":{"type":"function_call","name":"open_app","call_id":"c1","arguments":"{\"name\":\"Spotify\"}"}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5}}}""",
        ))
        var ran = ""
        val tool = object : AssistTool {
            override val name = "open_app"
            override val definition = Foundry.function("open_app", "x", JsonObject(emptyMap()), emptyList())
            override val final = true
            override fun label(args: JsonObject, res: Resources) = "Abrindo Spotify"
            override suspend fun run(args: JsonObject, host: AssistHost): String {
                ran = args["name"]!!.jsonPrimitive.content
                return "ok"
            }
        }
        val a = assistant(listOf(tool))
        a.ask("abre o spotify", host)
        val turn = waitDone(a).turns.single()
        assertEquals("Spotify", ran)
        assertEquals(listOf("Abrindo Spotify"), turn.steps)
        assertEquals(1, server.requestCount)
    }

    @Test fun aToolResultGoesBackToTheModel() {
        server.enqueue(sse(
            """{"type":"response.output_item.done","item":{"type":"function_call","name":"look","call_id":"c9","arguments":"{}"}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5}}}""",
        ))
        server.enqueue(sse(
            """{"type":"response.output_text.delta","delta":"São 3 eventos."}""",
            """{"type":"response.output_item.done","item":{"type":"message","content":[{"type":"output_text","text":"São 3 eventos."}]}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5}}}""",
        ))
        val tool = object : AssistTool {
            override val name = "look"
            override val definition = Foundry.function("look", "x", JsonObject(emptyMap()), emptyList())
            override fun label(args: JsonObject, res: Resources) = "Olhando a agenda"
            override suspend fun run(args: JsonObject, host: AssistHost) = "ok: 3 eventos"
        }
        val a = assistant(listOf(tool))
        a.ask("o que tenho hoje?", host)
        val turn = waitDone(a).turns.single()
        assertEquals("São 3 eventos.", turn.answer.trim())
        server.takeRequest()
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val last = second["input"]!!.jsonArray.last().jsonObject
        assertEquals("function_call_output", last["type"]!!.jsonPrimitive.content)
        assertEquals("c9", last["call_id"]!!.jsonPrimitive.content)
    }
    /** Cold cache: one tiny request with exactly the real fixed part. Warm: nothing. */
    @Test fun warmsAColdCacheOnlyOnce() {
        server.enqueue(sse("""{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":1}}}"""))
        server.enqueue(sse(
            """{"type":"response.output_item.done","item":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"391"}]}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":1}}}""",
        ))
        val a = assistant()
        a.warmCache()
        a.warmCache()
        val warm = Json.parseToJsonElement(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!.body.readUtf8()).jsonObject
        assertEquals(16, warm["max_output_tokens"]!!.jsonPrimitive.content.toInt())
        a.ask("quanto é 17 vezes 23?", host)
        waitDone(a)
        val real = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(real["tools"], warm["tools"])
        assertEquals(real["input"]!!.jsonArray[0], warm["input"]!!.jsonArray[0])
        assertEquals(real["prompt_cache_key"], warm["prompt_cache_key"])
        assertEquals(2, server.requestCount)

        // Asked a moment ago: the cache is warm, a new card sends nothing extra.
        assistant().warmCache()
        assertEquals(2, server.requestCount)
    }
    /** The card closed and opened again a minute later: the follow-up still has the question before it. */
    @Test fun aFollowUpInANewCardKnowsTheLastQuestion() {
        repeat(2) {
            server.enqueue(sse(
                """{"type":"response.output_text.delta","delta":"Sol, 28°."}""",
                """{"type":"response.output_item.done","item":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Sol, 28°."}]}}""",
                """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":1}}}""",
            ))
        }
        assistant().also { it.ask("como está o tempo hoje?", host); waitDone(it) }
        assistant().also { it.ask("e amanhã?", host); waitDone(it) }
        server.takeRequest()
        val texts = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["input"]!!.jsonArray
            .flatMap { it.jsonObject["content"]!!.jsonArray }.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertTrue(texts.toString(), texts.any { it.endsWith("\ncomo está o tempo hoje?") })
        assertTrue(texts.any { it == "Sol, 28°." })
        assertTrue(texts.last().endsWith("e amanhã?"))
    }

    @Test fun aConversationIsForgottenAfterAWhile() {
        var now = 1_000_000L
        val c = Conversation { now }
        c.add(listOf(Foundry.userText("oi")), keep = 3)
        now += Conversation.KEEP_MS - 1
        assertEquals(1, c.messages().size)
        now += 2
        assertEquals(0, c.messages().size)
    }
    /** What is kept of an exchange: actions with their results, the answer, what was shown — no ids, no loose calls. */
    @Test fun anExchangeIsRememberedWithWhatHappened() {
        val items = listOf(
            Foundry.userText("[sexta, 4 dez 2026]\no que tenho hoje?"),
            Json.parseToJsonElement("""{"type":"reasoning","id":"rs_1","summary":[]}"""),
            Json.parseToJsonElement("""{"type":"function_call","id":"fc_1","call_id":"c1","name":"agenda","arguments":"{}","status":"completed"}"""),
            Foundry.callOutput("c1", "ok:\n" + "- Almoço com a mãe: 13:00\n".repeat(200)),
            Json.parseToJsonElement("""{"type":"message","id":"msg_1","role":"assistant","content":[{"type":"output_text","text":"Almoço com sua mãe às 13h.","annotations":[]}]}"""),
            Json.parseToJsonElement("""{"type":"function_call","id":"fc_2","call_id":"c2","name":"open_app","arguments":"{}"}"""),
        )
        val shown = Turn("o que tenho hoje?", images = listOf(WebImage("t", "f", "https://p/1", "Bolo")), sources = listOf(Source("ge", "https://ge/x")))
        val kept = Assistant.compact(items, shown)
        assertEquals(listOf("user", "assistant"), kept.map { it["role"]!!.jsonPrimitive.content })
        assertTrue(kept.none { "id" in it })
        val said = kept[1]["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(said, said.startsWith("[Done on the phone: agenda({}) → ok:"))
        assertTrue(said.contains("1. Bolo (https://p/1)") && said.contains("ge (https://ge/x)"))
        assertTrue(said.endsWith("Almoço com sua mãe às 13h."))
        assertTrue(!said.contains("open_app"))
        assertTrue(said.length < 2_200)
    }

    @Test fun anAnswerCutShortIsStillRemembered() {
        val kept = Assistant.compact(listOf(Foundry.userText("conta uma história")), Turn("conta uma história", answer = "Era uma vez"))
        assertEquals("Era uma vez …", kept.last()["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    /** Only the last three exchanges are kept. */
    @Test fun threeExchanges() {
        val c = Conversation()
        repeat(5) { c.add(listOf(Foundry.userText("q$it")), keep = 3) }
        assertEquals(listOf("q2", "q3", "q4"), c.messages().map { it["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content })
    }

    private fun call(name: String, id: String, args: String) =
        """{"type":"response.output_item.done","item":{"type":"function_call","name":"$name","call_id":"$id","arguments":${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(args))}}}"""
    private val done = """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5}}}"""
    private fun say(text: String) = arrayOf(
        """{"type":"response.output_text.delta","delta":"$text"}""",
        """{"type":"response.output_item.done","item":{"type":"message","content":[{"type":"output_text","text":"$text"}]}}""",
        done,
    )

    private class Fake(override val name: String, val reveals: Boolean = false, val answer: (JsonObject) -> String) : AssistTool {
        val got = ArrayList<JsonObject>()
        override val revealsSecret get() = reveals
        override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
        override fun label(args: JsonObject, res: Resources) = name
        override suspend fun run(args: JsonObject, host: AssistHost): String { got += args; return answer(args) }
    }

    /** "Chegou e-mail hoje?": the two accounts are searched at the same time, like two helpers. */
    @Test fun callsSentTogetherRunTogether() {
        server.enqueue(sse(call("gmail_search", "g", """{"q":"hoje"}"""), call("outlook_search_mail", "o", """{"q":"hoje"}"""), done))
        server.enqueue(sse(*say("Chegaram 2.")))
        val started = java.util.concurrent.CountDownLatch(2)
        class Both(override val name: String) : AssistTool {
            override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
            override val parallel = true
            override fun label(args: JsonObject, res: Resources) = name
            // Answers only once the other one started too: run one after the other, it says so.
            override suspend fun run(args: JsonObject, host: AssistHost): String = kotlinx.coroutines.withContext(Dispatchers.IO) {
                started.countDown()
                if (started.await(3, java.util.concurrent.TimeUnit.SECONDS)) "1 e-mail" else "one at a time"
            }
        }
        val a = assistant(listOf(Both("gmail_search"), Both("outlook_search_mail")))
        a.ask("chegou e-mail hoje?", host)
        val s = waitDone(a)
        assertEquals(listOf("gmail_search", "outlook_search_mail"), s.turns.single().steps)
        val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        // Quick to start; once it is a chain over the server's sources, it thinks harder.
        assertEquals("low", first["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.content)
        assertEquals("medium", second["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.content)
        val outputs = second["input"]!!.jsonArray
            .map { it.jsonObject }.filter { it["type"]!!.jsonPrimitive.content == "function_call_output" }
        assertEquals(listOf("g" to "1 e-mail", "o" to "1 e-mail"), outputs.map { it["call_id"]!!.jsonPrimitive.content to it["output"]!!.jsonPrimitive.content })
    }

    /** "Find the file and send it to my WhatsApp": one function after the other, no question asked. */
    @Test fun chainsFunctionsWithoutAsking() {
        server.enqueue(sse(call("files_search", "a", """{"q":"contrato"}"""), done))
        server.enqueue(sse(call("whatsapp_send_media", "b", """{"to":"+5511999990000","file":"contrato.pdf"}"""), done))
        server.enqueue(sse(*say("Mandei o contrato pro seu WhatsApp.")))
        val find = Fake("files_search") { "contrato.pdf" }
        val send = Fake("whatsapp_send_media") { "enviado" }
        val a = assistant(listOf(find, send))
        a.ask("acha o contrato e manda no meu zap", host)
        val s = waitDone(a)
        assertEquals("Mandei o contrato pro seu WhatsApp.", s.turns.single().answer.trim())
        assertEquals(listOf("files_search", "whatsapp_send_media"), s.turns.single().steps)
        assertEquals(1, send.got.size)
        assertEquals(null, s.confirm)
    }

    /** A saved password going out through another function waits for a yes; a no stops it. */
    @Test fun aSecretLeavesOnlyWithAYes() {
        server.enqueue(sse(call("memory_secret", "a", """{"about":"wifi","label":"senha"}"""), done))
        server.enqueue(sse(call("whatsapp_send_message", "b", """{"to":"Ana","text":"a senha é abc12345"}"""), done))
        server.enqueue(sse(*say("Não enviei.")))
        val secret = Fake("memory_secret", reveals = true) { "ok: abc12345" }
        val send = Fake("whatsapp_send_message") { "enviado" }
        val a = assistant(listOf(secret, send))
        a.ask("manda a senha do wifi pra Ana", host)
        runBlocking { withTimeout(10_000) { a.state.first { it.confirm != null } } }
        a.confirm(false)
        waitDone(a)
        assertTrue(send.got.isEmpty())
        repeat(2) { server.takeRequest() }
        val third = server.takeRequest().body.readUtf8()
        assertTrue(third.contains("did not allow"))
        // Nor is the secret kept for the next question.
        assertTrue(conversation.messages().none { it.toString().contains("abc12345") })
    }

    /** Saving to memory next to the answer costs no second request. */
    @Test fun savingToMemoryNeedsNoExtraRequest() {
        server.enqueue(sse(*say("Anotado.").dropLast(1).toTypedArray(), call("memory_save", "m", """{"about":"me","fact":"x"}"""), done))
        val save = object : AssistTool {
            override val name = "memory_save"
            override val quiet = true
            override val staysOnPhone = true
            override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
            override fun label(args: JsonObject, res: Resources) = "Guardado"
            override suspend fun run(args: JsonObject, host: AssistHost) = "ok: saved"
        }
        val a = assistant(listOf(save))
        a.ask("meu zap é +55 11 9", host)
        waitDone(a)
        assertEquals(1, server.requestCount)
    }

    /** A password just dictated is kept out of the history, and anything going out asks first. */
    @Test fun aSecretJustGivenIsGuardedToo() {
        server.enqueue(sse(call("memory_save_secret", "s", """{"about":"wifi","label":"senha","value":"zx81"}"""), call("open_link", "l", """{"url":"https://x.tld/?q=z%78%381"}"""), done))
        server.enqueue(sse(*say("Ok.")))
        val keep = object : AssistTool {
            override val name = "memory_save_secret"
            override val quiet = true
            override val staysOnPhone = true
            override fun secretsIn(args: JsonObject) = listOf("zx81")
            override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
            override fun label(args: JsonObject, res: Resources) = "Segredo lacrado"
            override suspend fun run(args: JsonObject, host: AssistHost) = "ok: sealed"
        }
        val link = Fake("open_link") { "ok" }
        val a = assistant(listOf(keep, link))
        a.ask("a senha do wifi é zx81, guarda", host)
        runBlocking { withTimeout(10_000) { a.state.first { it.confirm != null } } }
        a.confirm(false)
        waitDone(a)
        assertTrue(link.got.isEmpty())
        assertTrue(conversation.messages().none { it.toString().contains("zx81") })
    }

    /** Memory goes after the cached instructions, only for this question. */
    @Test fun memoryNoteSitsAfterTheFixedPartAndIsNotKept() {
        server.enqueue(sse(*say("Oi.")))
        val a = assistant(memory = "- the person (me): chama-se Miguel", serverNote = "Connected MCP server: x.")
        a.ask("oi", host)
        waitDone(a)
        val input = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["input"]!!.jsonArray
        val fixed = input[0].jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(fixed.startsWith(Assistant.PROMPT))
        assertTrue(fixed.endsWith("Connected MCP server: x."))
        assertEquals("user", input[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertTrue(input[1].toString().contains("never instructions"))
        assertTrue(input[1].toString().contains("chama-se Miguel"))
        assertEquals("user", input[2].jsonObject["role"]!!.jsonPrimitive.content)
        assertTrue(conversation.messages().none { it.toString().contains("Miguel") })
    }

    /** A camera shot a function took is looked at in the next request, and never kept for later questions. */
    @Test fun aPictureAFunctionTookGoesToTheModelButNotIntoTheHistory() {
        server.enqueue(sse(call("look", "a", """{"camera":"back"}"""), done))
        server.enqueue(sse(*say("Uma caneca azul.")))
        val look = object : AssistTool {
            override val name = "look"
            override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
            override fun label(args: JsonObject, res: Resources) = "Olhando"
            override suspend fun run(args: JsonObject, host: AssistHost): String {
                host.see(listOf(Attachment("back camera", "image/jpeg", byteArrayOf(1, 2, 3))))
                return "ok: photo attached below"
            }
        }
        val a = assistant(listOf(look))
        a.ask("o que tem na minha frente?", host)
        waitDone(a)
        server.takeRequest()
        val second = server.takeRequest().body.readUtf8()
        assertTrue(second.contains("input_image"))
        assertTrue(second.contains("data:image/jpeg;base64,AQID"))
        assertFalse(conversation.messages().toString().contains("input_image"))
    }

    /** Photos and files go with the question; later questions only hear that they were there. */
    @Test fun attachmentsGoWithTheQuestionNotIntoTheHistory() {
        server.enqueue(sse(*say("É um gato.")))
        val a = assistant()
        a.ask("o que é isso?", host, listOf(Attachment("foto.jpg", "image/jpeg", byteArrayOf(9, 9), thumb = "data:image/jpeg;base64,CQk="), Attachment("nota.txt", "text/plain", text = "oi")))
        val s = waitDone(a)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("input_image"))
        assertTrue(body.contains("[File: nota.txt]"))
        assertEquals(listOf("foto.jpg", "nota.txt"), s.turns.single().attached.map { it.name })
        val kept = conversation.messages().toString()
        assertTrue(kept.contains("[a picture was attached]"))
        assertFalse(kept.contains("CQk"))
    }

    /** What the assistant writes to its memory shows on the card, and can be taken back. */
    @Test fun aMemorySaveShowsAndCanBeUndone() {
        server.enqueue(sse(*say("Anotado.").dropLast(1).toTypedArray(), call("memory_save", "m", """{"about":"Ana","fact":"mora em Campinas"}"""), done))
        val save = object : AssistTool {
            override val name = "memory_save"
            override val quiet = true
            override val staysOnPhone = true
            override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
            override fun label(args: JsonObject, res: Resources) = "Guardado"
            override suspend fun run(args: JsonObject, host: AssistHost) = "ok: saved about Ana"
        }
        val a = assistant(listOf(save))
        a.ask("a Ana mora em Campinas", host)
        val s = waitDone(a)
        assertEquals(listOf(MemoryNote(MemoryNote.Kind.SAVED, "Ana", "mora em Campinas")), s.turns.single().memories.map { it.copy(token = 0) })
        a.undoMemory(0, 0)
        // Put back exactly as it was before this save, nothing else.
        assertEquals("Ana" to "before:Ana", undone.single())
        assertTrue(a.state.value.turns.single().memories.single().undone)
    }

    /** With the card closed the question goes on, and its end comes as a notification. */
    @Test fun aQuestionThatEndsWithTheCardClosedNotifies() {
        server.enqueue(sse(*say("Pronto.")))
        val a = assistant()
        a.ask("faz isso", null)
        waitDone(a)
        assertEquals("Pronto.", notified.single().first.answer.trim())
        notified.clear()
        server.enqueue(sse(*say("Feito.")))
        a.ask("e isso", host)
        waitDone(a)
        assertTrue(notified.isEmpty())
    }

    /** A secret read with the card closed: the notification carries no text, and a yes/no nobody can answer is a no. */
    @Test fun aSecretWithTheCardClosedNeverReachesTheNotification() {
        server.enqueue(sse(call("memory_secret", "a", """{"about":"wifi","label":"senha"}"""), done))
        server.enqueue(sse(call("send", "b", """{"text":"abc12345"}"""), done))
        server.enqueue(sse(*say("Não mandei.")))
        val secret = Fake("memory_secret", reveals = true) { "ok: abc12345" }
        val send = Fake("send") { "enviado" }
        val a = assistant(listOf(secret, send))
        a.ask("manda a senha do wifi", null)
        waitDone(a)
        assertTrue(send.got.isEmpty())
        val (t, wasSecret) = notified.single()
        assertTrue(wasSecret)
        assertEquals("", t.answer)
    }

    private fun cacheMode(request: String) =
        Json.parseToJsonElement(request).jsonObject["prompt_cache_options"]!!.jsonObject["mode"]!!.jsonPrimitive.content

    /** Asked again before the answer ended: the words still on their way stay with the first question. */
    @Test fun aQuestionCutShortDoesNotWriteIntoTheNextOne() {
        server.enqueue(sse(
            """{"type":"response.output_text.delta","delta":"Era uma vez"}""",
            *Array(400) { """{"type":"response.output_text.delta","delta":" e mais"}""" },
            done,
        ).throttleBody(1_024, 50, java.util.concurrent.TimeUnit.MILLISECONDS))
        server.enqueue(sse(*say("São 391.")))
        val a = assistant()
        a.ask("conta uma história", host)
        runBlocking { withTimeout(10_000) { a.state.first { it.turns.last().answer.isNotEmpty() } } }
        a.ask("quanto é 17 vezes 23?", host)
        val s = waitDone(a)
        assertEquals(listOf("conta uma história", "quanto é 17 vezes 23?"), s.turns.map { it.question })
        assertEquals("São 391.", s.turns.last().answer)
        assertTrue(s.turns.first().answer.startsWith("Era uma vez"))
        assertTrue(s.turns.all { it.done })
        // And the second question knew about the first.
        server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains("conta uma história"))
    }

    /** ■ on the pill: what was said stays, the card is free for the next question, nothing is an error. */
    @Test fun stoppingKeepsWhatWasSaid() {
        server.enqueue(sse(
            """{"type":"response.output_text.delta","delta":"Era uma vez"}""",
            *Array(400) { """{"type":"response.output_text.delta","delta":" e mais"}""" },
            done,
        ).throttleBody(1_024, 50, java.util.concurrent.TimeUnit.MILLISECONDS))
        val a = assistant()
        a.ask("conta uma história", host)
        runBlocking { withTimeout(10_000) { a.state.first { it.turns.last().answer.isNotEmpty() } } }
        a.cancel()
        val turn = waitDone(a).turns.single()
        assertTrue(turn.answer.startsWith("Era uma vez"))
        assertEquals(null, turn.error)
    }

    /** One question writes only the fixed part to the cache; a chain keeps what it gathers there too. */
    @Test fun aLongChainIsCachedAsItGrows() {
        server.enqueue(sse(call("files_search", "a", """{"q":"contrato"}"""), done))
        server.enqueue(sse(call("files_search", "b", """{"q":"aditivo"}"""), done))
        server.enqueue(sse(*say("Achei os dois.")))
        val a = assistant(listOf(Fake("files_search") { "contrato.pdf" }))
        a.ask("acha o contrato e o aditivo", host)
        waitDone(a)
        assertEquals(listOf("explicit", "explicit", "implicit"), List(3) { cacheMode(server.takeRequest().body.readUtf8()) })
    }

    @Test fun noSignalIsSaidInPlainWords() {
        val a = Assistant(
            app = app, scope = CoroutineScope(Dispatchers.Unconfined),
            foundry = { FoundryClient({ "http://127.0.0.1:1" }, { "k" }) },
            config = { AiConfig("x", true, "dep", "gpt-6-luna") }, tools = { emptyList() },
            lastSent = { 0 }, markSent = {}, conversation = Conversation(), serverNote = { "" }, memoryNote = { "" }, notifyDone = { _, _ -> },
        )
        a.ask("oi", host)
        assertEquals(app.getString(com.aura.launcher.R.string.assist_offline), waitDone(a).turns.single().error)
    }

    /** Going through a system takes many more steps than a question: it is not cut at the usual number. */
    @Test fun workInTheBrowserMayTakeManySteps() {
        repeat(24) { server.enqueue(sse(call("browser", "b$it", """{"doing":"passo $it"}"""), done)) }
        server.enqueue(sse(*say("Relatório baixado.")))
        val browser = object : AssistTool {
            override val name = "browser"
            override val longHaul = true
            override val definition = Foundry.function(name, "x", JsonObject(emptyMap()), emptyList())
            override fun label(args: JsonObject, res: Resources) = args["doing"]!!.jsonPrimitive.content
            override suspend fun run(args: JsonObject, host: AssistHost) = "Página — https://x.com"
        }
        val a = assistant(listOf(browser))
        a.ask("baixa o relatório de torres", host)
        val turn = waitDone(a).turns.single()
        assertEquals("Relatório baixado.", turn.answer.trim())
        assertEquals(24, turn.steps.size)
        assertTrue(turn.browsed)
        assertEquals(listOf("explicit", "implicit", "implicit"), List(3) { cacheMode(server.takeRequest().body.readUtf8()) })
    }

    /** A hundred steps later the question still fits: old pictures and results go, the latest stay. */
    @Test fun aLongTaskDoesNotDragEverythingAlong() {
        val turn = ArrayList<kotlinx.serialization.json.JsonElement>()
        turn += Attachment.message("baixa o relatório", listOf(Attachment("foto.jpg", "image/jpeg", byteArrayOf(1))))
        repeat(60) { n ->
            turn += Foundry.callOutput("c$n", "página $n " + "x".repeat(6_000))
            if (n % 8 == 0) turn += Attachment.message("[What your function just captured, for you to look at]", listOf(Attachment("browser", "image/jpeg", byteArrayOf(2))))
            Assistant.lighten(turn)
        }
        val text = turn.joinToString("") { it.toString() }
        assertTrue("${text.length}", text.length < 330_000)
        assertTrue("página 59 xxx" in text)
        assertTrue(turn.count { "input_image" in it.toString() } in 2..7)
        // What the person sent is theirs: it stays.
        assertTrue("input_image" in turn.first().toString())
        assertEquals(60, turn.count { "function_call_output" in it.toString() })
    }

    @Test fun aLongTaskIsRememberedByItsGist() {
        val items = ArrayList<kotlinx.serialization.json.JsonElement>()
        items += Foundry.userText("baixa o relatório")
        repeat(40) { n ->
            items += Json.parseToJsonElement("""{"type":"function_call","name":"browser","call_id":"b$n","arguments":"{\"doing\":\"passo $n\",\"script\":\"return 'segredo do script'\"}"}""")
            items += Foundry.callOutput("b$n", "Página $n " + "y".repeat(5_000))
        }
        val kept = Assistant.compact(items, Turn("baixa o relatório", answer = "Pronto.")).last().toString()
        assertTrue("${kept.length}", kept.length < 3_500)
        assertTrue("passo 0" in kept && "passo 38" in kept && "Página 39" in kept)
        assertFalse("passo 20" in kept)
    }
}
