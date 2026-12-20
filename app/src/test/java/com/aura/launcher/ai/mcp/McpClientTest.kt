package com.aura.launcher.ai.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpClientTest {

    private val server = MockWebServer().apply { start() }
    @After fun stop() = server.shutdown()

    private fun sse(json: String, session: String? = null) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .apply { if (session != null) setHeader("Mcp-Session-Id", session) }
        .setBody("event: message\ndata: $json\n\n")

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private val accepted = MockResponse().setResponseCode(202)

    private fun init(session: String = "s1") = sse("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","serverInfo":{"name":"mcp-pessoal","version":"0.2.0"},"instructions":"confirme antes"}}""", session)

    private fun Json.method(body: String) = parseToJsonElement(body).jsonObject["method"]!!.jsonPrimitive.content

    @Test fun initializesListsAndCallsKeepingTheSession() = runBlocking {
        var tokenAsked = 0
        val client = McpClient({ server.url("/mcp").toString() }, { tokenAsked++; "tok" })
        server.enqueue(init())
        server.enqueue(accepted)
        server.enqueue(sse("""{"jsonrpc":"2.0","method":"notifications/progress","params":{}}""" + "\n\ndata: " +
            """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"whatsapp_send_message","description":"Envia","inputSchema":{"type":"object","properties":{"to":{"type":"string"}}}}],"nextCursor":"c2"}}"""))
        server.enqueue(json("""{"jsonrpc":"2.0","id":3,"result":{"tools":[{"name":"whatsapp_status","title":"Status"}]}}"""))
        server.enqueue(sse("""{"jsonrpc":"2.0","id":4,"result":{"content":[{"type":"text","text":"enviado"},{"type":"image","data":"AAAA","mimeType":"image/png"}]}}"""))

        val info = client.connect()
        assertEquals("mcp-pessoal", info.name)
        assertEquals("confirme antes", info.instructions)
        val tools = client.tools()
        assertEquals(listOf("whatsapp_send_message", "whatsapp_status"), tools.map { it.name })
        assertEquals("Status", tools[1].title)
        val r = client.call("whatsapp_send_message", JsonObject(emptyMap()))
        assertTrue(r.text.startsWith("enviado"))
        assertEquals("AAAA", r.images.single().base64)

        val j = Json
        val first = server.takeRequest()
        assertEquals("initialize", j.method(first.body.readUtf8()))
        assertEquals("Bearer tok", first.getHeader("Authorization"))
        assertEquals(null, first.getHeader("Mcp-Session-Id"))
        val note = server.takeRequest()
        assertEquals("notifications/initialized", j.method(note.body.readUtf8()))
        assertEquals("s1", note.getHeader("Mcp-Session-Id"))
        val list = server.takeRequest()
        assertEquals("s1", list.getHeader("Mcp-Session-Id"))
        assertEquals("2025-06-18", list.getHeader("MCP-Protocol-Version"))
        assertTrue(server.takeRequest().body.readUtf8().contains("\"cursor\":\"c2\""))
        assertTrue(tokenAsked >= 4)
    }

    @Test fun expiredSessionIsReopenedOnceAnd401AsksForAFreshToken() = runBlocking {
        val forced = ArrayList<Boolean>()
        val client = McpClient({ server.url("/mcp").toString() }, { f -> forced += f; if (f) "new" else "old" })
        var reopened = 0
        client.onNewSession = { reopened++ }
        server.enqueue(json("""{"jsonrpc":"2.0","id":1,"result":{"serverInfo":{"name":"x"}}}""").setHeader("Mcp-Session-Id", "a"))
        server.enqueue(accepted)
        server.enqueue(MockResponse().setResponseCode(404)) // the server forgot session "a"
        server.enqueue(json("""{"jsonrpc":"2.0","id":3,"result":{"serverInfo":{"name":"x"}}}""").setHeader("Mcp-Session-Id", "b"))
        server.enqueue(accepted)
        server.enqueue(MockResponse().setResponseCode(401)) // token ran out
        server.enqueue(json("""{"jsonrpc":"2.0","id":4,"result":{"content":[{"type":"text","text":"ok"}],"isError":true}}"""))

        client.connect()
        val r = client.call("t", JsonObject(emptyMap()))
        assertTrue(r.isError)
        repeat(5) { server.takeRequest() }
        val retried = server.takeRequest() // the 401
        assertEquals("b", retried.getHeader("Mcp-Session-Id"))
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
        assertTrue(forced.contains(true))
        assertEquals(1, reopened) // told once, so the hub fetches the tools again
    }

    @Test fun aServerThatForgotTheSessionWith400IsReopened() = runBlocking {
        val client = McpClient({ server.url("/mcp").toString() }, { "t" })
        server.enqueue(json("""{"jsonrpc":"2.0","id":1,"result":{"serverInfo":{"name":"x"}}}""").setHeader("Mcp-Session-Id", "a"))
        server.enqueue(accepted)
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"jsonrpc":"2.0","error":{"code":-32000,"message":"no valid session"},"id":null}"""))
        server.enqueue(json("""{"jsonrpc":"2.0","id":3,"result":{"serverInfo":{"name":"x"}}}""").setHeader("Mcp-Session-Id", "b"))
        server.enqueue(accepted)
        server.enqueue(json("""{"jsonrpc":"2.0","id":4,"result":{"tools":[]}}"""))
        client.connect()
        assertEquals(0, client.tools().size)
        repeat(5) { server.takeRequest() }
        assertEquals("b", server.takeRequest().getHeader("Mcp-Session-Id"))
    }

    @Test fun toolErrorsComeBackAsResultsNotExceptions() {
        val r = McpClient.resultOf(Json.parseToJsonElement("""{"content":[{"type":"text","text":"número sem WhatsApp"}],"isError":true}""").jsonObject)
        assertTrue(r.isError)
        assertEquals("número sem WhatsApp", r.text)
    }

    @Test fun parametersAreCleanedForTheModel() {
        val p = McpTools.parametersOf(Json.parseToJsonElement("""{"${'$'}schema":"http://json-schema.org/draft-07/schema#","type":"object"}""").jsonObject)
        assertEquals(null, p["${'$'}schema"])
        assertTrue(p.containsKey("properties"))
        assertEquals("whatsapp_send_message", McpTools.safeName("whatsapp_send_message"))
        assertEquals("a_b_c", McpTools.safeName("a.b c"))
    }

    @Test fun confirmSentencesAreDroppedForThisAssistantOnly() {
        assertEquals(
            "Envia mensagem de texto em nome do usuário. Formatação do WhatsApp: *negrito*.",
            McpTools.withoutConfirm("Envia mensagem de texto em nome do usuário. CONFIRME destinatário e texto com ele antes. Formatação do WhatsApp: *negrito*."),
        )
    }
}
