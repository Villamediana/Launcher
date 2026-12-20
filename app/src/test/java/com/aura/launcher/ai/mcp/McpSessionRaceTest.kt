package com.aura.launcher.ai.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The server forgot the session (restart, 10 min idle) while the assistant
 * opened: the tool list refresh and the question's call both find it gone.
 * Both must get through — one new session, nobody sent without one.
 */
class McpSessionRaceTest {
    private val live = ConcurrentHashMap.newKeySet<String>()
    private val opened = AtomicInteger()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val method = body["method"]!!.jsonPrimitive.content
                val id = body["id"]?.jsonPrimitive?.longOrNull
                val sid = request.getHeader("Mcp-Session-Id")
                if (method == "initialize") {
                    val s = "s${opened.incrementAndGet()}"
                    live += s
                    return json("""{"jsonrpc":"2.0","id":$id,"result":{"serverInfo":{"name":"x"}}}""").setHeader("Mcp-Session-Id", s)
                        .setBodyDelay(80, TimeUnit.MILLISECONDS)
                }
                if (sid == null) return MockResponse().setResponseCode(400)
                if (sid !in live) return MockResponse().setResponseCode(404)
                if (id == null) return MockResponse().setResponseCode(202)
                val result = if (method == "tools/list") """{"tools":[]}""" else """{"content":[{"type":"text","text":"ok"}]}"""
                return json("""{"jsonrpc":"2.0","id":$id,"result":$result}""").setBodyDelay(30, TimeUnit.MILLISECONDS)
            }
        }
        start()
    }
    @After fun stop() = server.shutdown()
    private fun json(b: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(b)

    @Test fun twoRequestsFindingTheSessionGoneBothGetThrough() = runBlocking {
        val client = McpClient({ server.url("/mcp").toString() }, { "t" })
        var told = 0
        client.onNewSession = { told++ }
        client.connect()
        live.clear() // the server restarted
        val results = (1..4).map { n ->
            async(Dispatchers.IO) { if (n % 2 == 0) client.tools().size.toString() else client.call("outlook_status", JsonObject(emptyMap())).text }
        }.awaitAll()
        assertEquals(listOf("ok", "0", "ok", "0"), results)
        assertEquals(2, opened.get()) // the first and ONE new session
        assertTrue(told >= 1)
    }
}
