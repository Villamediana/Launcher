package com.aura.launcher.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundryStreamTest {

    private val server = MockWebServer().apply { start() }

    @After fun stop() = server.shutdown()

    private fun client(usage: MutableList<Usage> = mutableListOf()) =
        FoundryClient({ server.url("/").toString() }, { "k" }, onUsage = { usage += it })

    private fun sse(vararg events: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "event: x\ndata: $it\n\n" })

    private val body = Foundry.body(
        AiConfig("x", true, "dep", "gpt-6-luna"), "fixo", listOf(Foundry.userText("oi")), JsonArray(emptyList()), 300, "k",
    )

    @Test fun streamsTextItemsAndUsage() = runBlocking {
        server.enqueue(sse(
            """{"type":"response.output_text.delta","delta":"Ol"}""",
            """{"type":"response.output_text.delta","delta":"á"}""",
            """{"type":"response.output_item.done","item":{"type":"message","content":[{"type":"output_text","text":"Olá"}]}}""",
            """{"type":"response.output_item.done","item":{"type":"function_call","name":"open_app","call_id":"c1","arguments":"{\"name\":\"WhatsApp\"}"}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":2000,"input_tokens_details":{"cached_tokens":1900},"output_tokens":20}}}""",
        ))
        val usage = mutableListOf<Usage>()
        val text = StringBuilder()
        val reply = client(usage).respond(body) { if (it is StreamEvent.Text) text.append(it.delta) }
        assertEquals("Olá", text.toString())
        assertEquals("Olá", reply.text)
        assertEquals("open_app", reply.calls.single().str("name"))
        assertEquals(1900L, usage.single().cached)
        val sent = server.takeRequest()
        assertEquals("/openai/v1/responses", sent.path)
        assertEquals("k", sent.getHeader("api-key"))
    }

    @Test fun aRefusedFieldIsDroppedAndRetried() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody(
            """{"error":{"message":"Unknown parameter: 'prompt_cache_options'."}}""",
        ))
        server.enqueue(sse(
            """{"type":"response.output_item.done","item":{"type":"message","content":[{"type":"output_text","text":"ok"}]}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":1}}}""",
        ))
        val reply = client().respond(body)
        assertEquals("ok", reply.text)
        server.takeRequest()
        val retried = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertFalse("prompt_cache_options" in retried)
        assertTrue("prompt_cache_key" in retried)
    }
}
