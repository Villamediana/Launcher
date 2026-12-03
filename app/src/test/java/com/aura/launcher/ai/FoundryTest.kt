package com.aura.launcher.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request shapes that were checked against a real Foundry (gpt-5.6-luna
 * and gpt-6-luna, 2026-12-03): tool calls, cache hits on the second call and
 * web search with images. These keep them from drifting.
 */
class FoundryTest {

    private fun config(base: String) = AiConfig(endpoint = "x", hasKey = true, model = "dep", baseModel = base)

    @Test fun rootFromAnythingPasted() {
        assertEquals("https://r.openai.azure.com", Foundry.root("https://r.openai.azure.com/"))
        assertEquals("https://r.openai.azure.com", Foundry.root("https://r.openai.azure.com/openai/v1"))
        assertEquals("https://r.openai.azure.com", Foundry.root("r"))
        assertEquals("https://p.services.ai.azure.com", Foundry.root("p.services.ai.azure.com/api/projects/x"))
        assertNull(Foundry.root(""))
    }

    @Test fun cacheStyleByModel() {
        assertEquals(CacheStyle.BREAKPOINTS, Foundry.cacheStyle("gpt-5.6-luna"))
        assertEquals(CacheStyle.BREAKPOINTS, Foundry.cacheStyle("gpt-6-luna"))
        assertEquals(CacheStyle.BREAKPOINTS, Foundry.cacheStyle("gpt-6.1-sol"))
        assertEquals(CacheStyle.RETENTION, Foundry.cacheStyle("gpt-5.5"))
        assertEquals(CacheStyle.RETENTION, Foundry.cacheStyle("gpt-5-mini"))
        assertEquals(CacheStyle.RETENTION, Foundry.cacheStyle("gpt-4.1"))
        assertEquals(CacheStyle.KEY, Foundry.cacheStyle("gpt-4o-mini"))
        assertEquals(CacheStyle.KEY, Foundry.cacheStyle("Kimi-K2.6"))
    }

    @Test fun chatModelsOnly() {
        assertTrue(Foundry.isChatModel("gpt-6-luna"))
        assertTrue(Foundry.isChatModel("Kimi-K2.6"))
        assertFalse(Foundry.isChatModel("gpt-4o-mini-transcribe"))
        assertFalse(Foundry.isChatModel("gpt-live-1"))
        assertFalse(Foundry.isChatModel("gpt-realtime-2.1"))
        assertFalse(Foundry.isChatModel("gpt-image-2"))
        assertFalse(Foundry.isChatModel("Microsoft-Decision-1"))
    }

    @Test fun newModelsGetABreakpointOnTheFixedPrefixOnly() {
        val body = Foundry.body(config("gpt-6-luna"), "fixo", listOf(Foundry.userText("oi")), JsonArray(emptyList()), 500, "k")
        assertEquals("500", body["max_output_tokens"]!!.jsonPrimitive.content)
        assertFalse("max_tokens" in body || "max_completion_tokens" in body)
        assertEquals("false", body["store"]!!.jsonPrimitive.content)
        assertEquals("explicit", body["prompt_cache_options"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertFalse("prompt_cache_retention" in body)
        val input = body["input"]!!.jsonArray
        val first = input[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("fixo", first["text"]!!.jsonPrimitive.content)
        assertTrue("prompt_cache_breakpoint" in first)
        val user = input[1].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertFalse("prompt_cache_breakpoint" in user)
    }

    @Test fun olderModelsGetRetentionAndNoBreakpoint() {
        val body = Foundry.body(config("gpt-5.5"), "fixo", emptyList(), JsonArray(emptyList()), 500, "k")
        assertEquals("24h", body["prompt_cache_retention"]!!.jsonPrimitive.content)
        assertFalse("prompt_cache_options" in body)
        val first = body["input"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertFalse("prompt_cache_breakpoint" in first)
    }

    @Test fun growingLoopsUseImplicitMode() {
        val body = Foundry.body(config("gpt-5.6-luna"), "fixo", emptyList(), JsonArray(emptyList()), 500, "k", growing = true)
        assertEquals("implicit", body["prompt_cache_options"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
    }

    @Test fun lessonsFromRefusals() {
        assertEquals("max_tokens" to "max_completion_tokens",
            Foundry.lessonOf("Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."))
        assertEquals("prompt_cache_retention" to null, Foundry.lessonOf("Unknown parameter: 'prompt_cache_retention'."))
        assertEquals("reasoning" to null, Foundry.lessonOf("Unsupported parameter: 'reasoning.effort' is not supported with this model."))
        assertNull(Foundry.lessonOf("Rate limit exceeded"))
    }

    @Test fun adaptDropsAndStripsBreakpoints() {
        val body = Foundry.body(config("gpt-6-luna"), "fixo", emptyList(), JsonArray(emptyList()), 500, "k")
        val out = Foundry.adapt(body, setOf("prompt_cache_options", "prompt_cache_breakpoint"), emptyMap())
        assertFalse("prompt_cache_options" in out)
        val first = out["input"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertFalse("prompt_cache_breakpoint" in first)
    }

    @Test fun usageWithCacheAndSearches() {
        val response = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"usage":{"input_tokens":2269,"input_tokens_details":{"cache_write_tokens":0,"cached_tokens":2259},"output_tokens":19},
               "tool_usage":{"web_search":{"num_requests":3}}}""",
        ) as JsonObject
        assertEquals(Usage(2269, 2259, 0, 19, 3), Foundry.usageOf(response))
    }
}
