package com.aura.launcher.ai.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Against a real MCP server, only when asked:
 * MCP_LIVE_URL=http://127.0.0.1:7891/mcp MCP_LIVE_TOKEN=… ./gradlew testDebugUnitTest --tests '*McpLiveTest*'
 * Read-only: lists the tools and calls the first one whose name ends in "_status".
 */
class McpLiveTest {
    @Test fun talksToARealServer() = runBlocking {
        val url = System.getenv("MCP_LIVE_URL").orEmpty()
        assumeTrue("MCP_LIVE_URL not set", url.isNotBlank())
        val client = McpClient({ url }, { System.getenv("MCP_LIVE_TOKEN") })
        val info = client.connect()
        val tools = client.tools()
        println("live: ${info.name} ${info.version}, ${tools.size} tools, instructions ${info.instructions.length} chars")
        assertTrue(tools.isNotEmpty())
        tools.forEach { assertTrue(it.name, McpTools.parametersOf(it.schema)["type"].toString() == "\"object\"") }
        val status = tools.firstOrNull { it.name.endsWith("_status") } ?: return@runBlocking
        val r = client.call(status.name, JsonObject(emptyMap()))
        println("live: ${status.name} → ${r.text.take(200)}")
        assertTrue(r.text.isNotBlank())
    }
}
