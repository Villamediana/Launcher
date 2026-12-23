package com.aura.launcher.ai

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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
    /** ✕ while an answer streams: the call is cut at once, not when the answer ends. */
    @Test fun cancellingStopsAStreamAtOnce() = runBlocking {
        server.enqueue(sse(
            """{"type":"response.output_text.delta","delta":"Uma resposta longa"}""",
            *Array(40) { """{"type":"response.output_text.delta","delta":" e mais"}""" },
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":1}}}""",
        ).throttleBody(64, 250, java.util.concurrent.TimeUnit.MILLISECONDS))
        val firstText = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = launch(kotlinx.coroutines.Dispatchers.IO) {
            client().respond(body) { if (it is StreamEvent.Text) firstText.complete(Unit) }
        }
        firstText.await()
        val started = System.nanoTime()
        job.cancelAndJoin()
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 1_500)
        assertTrue(job.isCancelled)
    }
    /** The voice goes to the deployments route; the words stream back with what they cost. */
    @Test fun transcribesOnTheDeploymentsRoute() = runBlocking {
        server.enqueue(MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(
                "data: {\"type\":\"transcript.text.delta\",\"delta\":\"abre o\"}\n\n" +
                    "data: {\"type\":\"transcript.text.delta\",\"delta\":\" Moovit\"}\n\n" +
                    "data: {\"type\":\"transcript.text.done\",\"text\":\"abre o Moovit\",\"usage\":{\"input_tokens\":40,\"output_tokens\":5}}\n\n" +
                    "data: [DONE]\n\n",
            ))
        val audio = java.io.File.createTempFile("voz", ".ogg").apply { writeBytes(ByteArray(2_000) { 1 }) }
        val usage = mutableListOf<Usage>()
        val deltas = StringBuilder()
        val text = client(usage).transcribe(audio, "audio/ogg", "gpt-4o-mini-transcribe", prompt = "Moovit, WhatsApp") { deltas.append(it) }
        assertEquals("abre o Moovit", text)
        assertEquals("abre o Moovit", deltas.toString())
        assertEquals(40L, usage.single().input)
        val sent = server.takeRequest()
        assertEquals("/openai/deployments/gpt-4o-mini-transcribe/audio/transcriptions?api-version=${FoundryClient.TRANSCRIBE_VERSION}", sent.path)
        val form = sent.body.readUtf8()
        assertTrue(form.contains("name=\"stream\"") && form.contains("Moovit, WhatsApp"))
        assertFalse(form.contains("name=\"language\""))
    }

    @Test fun modelsComeSplitIntoThinkingAndListening() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"data":[{"id":"gpt-6-luna","model":"gpt-6-luna","status":"succeeded"},{"id":"gpt-4o-mini-transcribe","model":"gpt-4o-mini-transcribe","status":"succeeded"},{"id":"gpt-image-2","model":"gpt-image-2","status":"succeeded"}]}""",
        ))
        val models = client().models()
        assertEquals(listOf("gpt-4o-mini-transcribe" to true, "gpt-6-luna" to false), models.map { it.id to it.hears })
    }

    private val fine = arrayOf(
        """{"type":"response.output_text.delta","delta":"oi"}""",
        """{"type":"response.output_item.done","item":{"type":"message","content":[{"type":"output_text","text":"oi"}]}}""",
        """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":1}}}""",
    )

    /** The bus went through a tunnel, the service stumbled: asked again before anybody notices. */
    @Test fun aHiccupBeforeTheFirstWordIsAskedAgain() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(sse("""{"type":"error","error":{"code":"server_error","message":"The server had an error"}}"""))
        server.enqueue(sse(*fine))
        assertEquals("oi", client().respond(body).text)
        assertEquals(3, server.requestCount)
    }

    /** Once words are on the card, a second try would say them twice. */
    @Test fun aDropInTheMiddleOfAnAnswerIsNotAskedAgain() = runBlocking {
        server.enqueue(sse(fine[0], """{"type":"error","error":{"code":"server_error","message":"cut"}}"""))
        server.enqueue(sse(*fine))
        val error = runCatching { client().respond(body) }.exceptionOrNull()
        assertTrue(error is FoundryError)
        assertEquals(1, server.requestCount)
    }

    /** A minute of silence is an answer too: waiting, and paying, three times over helps nobody. */
    @Test fun aSilenceIsNotAskedAgain() = runBlocking {
        val impatient = FoundryClient.DEFAULT_HTTP.newBuilder().readTimeout(300, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
        server.enqueue(sse(*fine))
        val error = runCatching { FoundryClient({ server.url("/").toString() }, { "k" }, impatient).respond(body) }.exceptionOrNull()
        assertTrue(error.toString(), error is FoundryError && error.offline)
        assertEquals(1, server.requestCount)
    }
}
