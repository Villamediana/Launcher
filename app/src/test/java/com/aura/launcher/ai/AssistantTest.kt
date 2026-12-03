package com.aura.launcher.ai

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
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

    private fun assistant(tools: List<AssistTool> = emptyList()) = Assistant(
        app = app,
        scope = CoroutineScope(Dispatchers.Unconfined),
        foundry = { FoundryClient({ server.url("/").toString() }, { "k" }) },
        config = { AiConfig("x", true, "dep", "gpt-6-luna") },
        tools = { tools },
        lastSent = { sentAt },
        markSent = { sentAt = it },
        conversation = conversation,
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
        assertTrue(texts.toString(), texts.any { it == "como está o tempo hoje?" })
        assertTrue(texts.any { it == "Sol, 28°." })
        assertTrue(texts.last().endsWith("e amanhã?"))
    }

    @Test fun aConversationIsForgottenAfterAWhile() {
        var now = 1_000_000L
        val c = Conversation { now }
        c.add(Foundry.userText("oi"), keep = 8)
        now += Conversation.KEEP_MS - 1
        assertEquals(1, c.messages().size)
        now += 2
        assertEquals(0, c.messages().size)
    }
}
