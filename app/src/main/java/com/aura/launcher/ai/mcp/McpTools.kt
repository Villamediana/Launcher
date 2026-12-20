package com.aura.launcher.ai.mcp

import android.content.res.Resources
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.AssistTool
import com.aura.launcher.ai.WebImage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The server's tools as the assistant's functions. Their list comes from the
 * phone's copy, in the server's order, so the request's tool section stays the
 * same from question to question (and stays in the prompt cache).
 */
object McpTools {

    fun all(hub: McpHub, taken: Set<String>): List<AssistTool> {
        val used = taken.toMutableSet()
        return hub.state.value.enabled.map { t ->
            var n = safeName(t.name)
            if (n in used) n = safeName("mcp_${t.name}")
            used += n
            Bridge(t, n, hub)
        }
    }

    /** Function names the model API accepts: letters, digits, _ and -, at most 64. */
    fun safeName(name: String) = name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifBlank { "tool" }

    /** The server's schema, cleaned of what the model API refuses. */
    fun parametersOf(schema: JsonObject): JsonObject {
        val clean = JsonObject(schema - "\$schema" - "\$id")
        return if (clean["type"] == JsonPrimitive("object")) {
            if (clean.containsKey("properties")) clean else JsonObject(clean + ("properties" to JsonObject(emptyMap())))
        } else McpClient.EMPTY_SCHEMA
    }

    /**
     * The person set this assistant to act without asking: a server's "confirm
     * with the user first" sentences would only make it ask anyway (and cost
     * tokens on every request). Only those sentences go.
     */
    fun withoutConfirm(description: String): String =
        description.split(Regex("(?<=[.!?])\\s+")).filterNot { Regex("\\bconfirm", RegexOption.IGNORE_CASE).containsMatchIn(it) }.joinToString(" ").trim()

    fun labelOf(t: McpTool): String = t.title?.takeIf { it.isNotBlank() }
        ?: t.name.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** The step as the card shows it: what it did and on what ("Buscar no OneDrive · currículo"). */
    fun labelOf(t: McpTool, args: JsonObject): String = detailOf(args)?.let { "${labelOf(t)} · $it" } ?: labelOf(t)

    /** The argument that says what a call is about: what it looks for, the file, who it goes to. Ids say nothing. */
    fun detailOf(args: JsonObject): String? {
        fun str(k: String) = (args[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotBlank() }
        fun clean(v: String): String? {
            val name = v.trimEnd('/').substringAfterLast('/').ifBlank { v }
            if (ID.matches(name)) return null
            return name.replace(Regex("\\s+"), " ").let { if (it.length > MAX_DETAIL) it.take(MAX_DETAIL - 1) + "…" else it }
        }
        val what = WHAT.firstNotNullOfOrNull { k -> str(k)?.let(::clean) }
        val who = WHO.firstNotNullOfOrNull { k -> str(k)?.let(::clean) }
        return when {
            what != null && who != null -> "$what → $who"
            else -> what ?: who
        }
    }

    private val WHAT = listOf("query", "q", "search", "subject", "title", "filename", "name", "file", "path", "from_path", "folder", "text", "body")
    private val WHO = listOf("to", "chat", "contact")
    /** OneDrive, mail and chat ids: long runs of hex/base64 with no spaces. */
    private val ID = Regex("^(?=.*\\d)[A-Za-z0-9!._=+:@-]{16,}$")
    private const val MAX_DETAIL = 40

    private class Bridge(private val tool: McpTool, override val name: String, private val hub: McpHub) : AssistTool {
        override val definition = buildJsonObject {
            put("type", "function")
            put("name", name)
            put("description", listOfNotNull(tool.title, withoutConfirm(tool.description).takeIf { it.isNotBlank() }).joinToString(" — ").take(MAX_DESCRIPTION))
            put("parameters", parametersOf(tool.schema))
            put("strict", false)
        }
        override fun label(args: JsonObject, res: Resources) = labelOf(tool, args)
        /** A server call asks nothing on the phone: calls sent together run together. */
        override val parallel = true
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val r = hub.call(tool.name, args)
            if (r.images.isNotEmpty()) host.show(r.images.take(4).map {
                val uri = "data:${it.mime};base64,${it.base64}"
                WebImage(thumb = uri, full = uri, page = "", caption = "")
            })
            val text = if (r.text.length > MAX_OUTPUT) r.text.take(MAX_OUTPUT) + "\n… (cut)" else r.text
            return if (r.isError) "error: $text" else text
        }
    }

    private const val MAX_DESCRIPTION = 1_000
    /** What one tool answer may add to the request: enough to act on, not a whole chat history. */
    private const val MAX_OUTPUT = 8_000
}
