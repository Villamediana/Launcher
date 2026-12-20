package com.aura.launcher.ai.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class McpToolsLabelTest {
    private fun args(vararg p: Pair<String, String>) = JsonObject(p.associate { it.first to JsonPrimitive(it.second) })

    @Test fun searchShowsWhatItLooksFor() =
        assertEquals("curriculum Miguel", McpTools.detailOf(args("query" to "curriculum Miguel")))

    @Test fun sendShowsFileAndWho() =
        assertEquals("Resume - Miguel.pdf → eu", McpTools.detailOf(args("to" to "eu", "path" to "/srv/mcp/repo/data/whatsapp/envios/dl-x/Resume - Miguel.pdf")))

    @Test fun idsSayNothing() {
        assertNull(McpTools.detailOf(args("file" to "77A7C3799E2B7D2D!s5fc93a15ef044eaeb7c125110f4d12da")))
        assertNull(McpTools.detailOf(args("limit" to "5")))
    }

    @Test fun longValuesAreCut() =
        assertEquals(40, McpTools.detailOf(args("text" to "a".repeat(80)))!!.length)
}
