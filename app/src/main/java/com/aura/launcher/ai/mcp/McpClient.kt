package com.aura.launcher.ai.mcp

import com.aura.launcher.browser.Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A tool as the server describes it. [schema] is its JSON Schema for the arguments. */
data class McpTool(val name: String, val title: String?, val description: String, val schema: JsonObject)

/** A picture a tool returned: base64 bytes and their type. */
data class McpImage(val mime: String, val base64: String)

/** What a tool call gave back. */
data class McpResult(val text: String, val images: List<McpImage> = emptyList(), val isError: Boolean = false)

/** Who answered: name, version and the server's own notes for the model. */
data class McpServerInfo(val name: String, val version: String, val instructions: String)

class McpError(message: String, val status: Int = 0) : Exception(message)

/**
 * A Model Context Protocol client over Streamable HTTP — the transport every
 * remote MCP server speaks. One POST per JSON-RPC message; the answer comes as
 * plain JSON or as a short event stream, and both are read here.
 *
 * Generic on purpose: any MCP server works, not only ours.
 *
 * [token] gives the bearer token (null: none); asked again with
 * `forceRefresh = true` once when the server says 401.
 */
class McpClient(
    private val url: () -> String,
    private val token: suspend (forceRefresh: Boolean) -> String?,
    private val clientVersion: String = "1",
    private val http: OkHttpClient = DEFAULT_HTTP,
) {
    private val lock = Mutex()
    private var session: String? = null
    private var initialized = false
    private var protocol = PROTOCOL
    private var info: McpServerInfo? = null
    private var ids = 0L

    /** A session the server forgot was opened again: it may have restarted with other tools. */
    var onNewSession: (() -> Unit)? = null

    /** Opens the session if needed; who the server is. */
    suspend fun connect(): McpServerInfo = lock.withLock { ensure() }

    /** Every tool the server offers, all pages. */
    suspend fun tools(): List<McpTool> {
        val out = ArrayList<McpTool>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val result = request("tools/list", cursor?.let { c -> buildJsonObject { put("cursor", c) } })
            (result["tools"] as? JsonArray).orEmpty().forEach { t ->
                val o = t as? JsonObject ?: return@forEach
                val name = o.s("name") ?: return@forEach
                out += McpTool(
                    name = name,
                    title = o.s("title") ?: (o["annotations"] as? JsonObject)?.s("title"),
                    description = o.s("description").orEmpty(),
                    schema = (o["inputSchema"] as? JsonObject) ?: EMPTY_SCHEMA,
                )
            }
            cursor = result.s("nextCursor") ?: return out
        }
        return out
    }

    /** Runs one tool. A tool that failed comes back with [McpResult.isError], not as an exception. */
    suspend fun call(name: String, arguments: JsonObject): McpResult {
        val result = request("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
        return resultOf(result)
    }

    /** Forgets the session: the next request opens a new one. */
    fun reset() {
        session = null
        initialized = false
        info = null
    }

    // ------------------------------------------------------------- internals --

    private suspend fun ensure(): McpServerInfo {
        info?.let { if (initialized) return it }
        val result = send("initialize", buildJsonObject {
            put("protocolVersion", PROTOCOL)
            putJsonObject("capabilities") {}
            putJsonObject("clientInfo") { put("name", "Launcher"); put("version", clientVersion) }
        }, retry = true)
        protocol = result.s("protocolVersion") ?: PROTOCOL
        val server = result["serverInfo"] as? JsonObject
        val got = McpServerInfo(
            name = server?.s("title") ?: server?.s("name") ?: "MCP",
            version = server?.s("version").orEmpty(),
            instructions = result.s("instructions").orEmpty(),
        )
        notify("notifications/initialized")
        info = got
        initialized = true
        return got
    }

    private suspend fun request(method: String, params: JsonObject?): JsonObject {
        // The session this request goes with, read under the lock: never one that
        // another request is just replacing (that went out with none and failed).
        var sid = lock.withLock { ensure(); session }
        var opened = false
        repeat(MAX_REOPEN) {
            try {
                return send(method, params, retry = true, sid = sid).also { if (opened) onNewSession?.invoke() }
            } catch (e: McpError) {
                // The server forgot the session (restart, idle reaper). Open a new one —
                // unless another request already did: then use that one.
                if (e.status != 404) throw e
                sid = lock.withLock {
                    if (session == sid) { reset(); ensure(); opened = true }
                    session
                }
            }
        }
        return send(method, params, retry = true, sid = sid).also { if (opened) onNewSession?.invoke() }
    }

    private suspend fun notify(method: String) {
        val body = buildJsonObject { put("jsonrpc", "2.0"); put("method", method) }
        post(body, expectId = null, retryAuth = true)
    }

    private suspend fun send(method: String, params: JsonObject?, retry: Boolean, sid: String? = session): JsonObject {
        val id = synchronized(this) { ++ids }
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        val message = post(body, expectId = id, retryAuth = retry, sid = sid) ?: throw McpError("$method: no answer")
        (message["error"] as? JsonObject)?.let { e -> throw McpError(e.s("message") ?: "error ${e["code"]}") }
        return message["result"] as? JsonObject ?: JsonObject(emptyMap())
    }

    /** One POST. Returns the JSON-RPC answer with [expectId], or null for a notification. */
    private suspend fun post(body: JsonObject, expectId: Long?, retryAuth: Boolean, forceToken: Boolean = false, sid: String? = session): JsonObject? {
        val target = url().trim()
        // The token goes along: without encryption only on one's own network.
        if (!target.startsWith("https://") && !(target.startsWith("http://") && Address.isPrivate(target))) throw McpError("endereço do MCP inválido")
        val bearer = token(forceToken)
        val request = Request.Builder()
            .url(target)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("Accept", "application/json, text/event-stream")
            .apply {
                if (bearer != null) header("Authorization", "Bearer $bearer")
                sid?.let { header("Mcp-Session-Id", it) }
                if (initialized) header("MCP-Protocol-Version", protocol)
            }
            .build()
        val call = http.newCall(request)
        // Cancelled question: the read stops too, not only the wait for headers.
        val stop = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try { return exchange(call, body, expectId, retryAuth, sid) } finally { stop?.dispose() }
    }

    private suspend fun exchange(call: Call, body: JsonObject, expectId: Long?, retryAuth: Boolean, sid: String?): JsonObject? {
        val response = call.await()
        // Only a 401 is sent again (with a fresh token): the server did nothing then.
        // Anything else is never repeated — a repeated tools/call could send a message twice.
        if (response.code == 401 && retryAuth) {
            response.close()
            return post(body, expectId, retryAuth = false, forceToken = true, sid = sid)
        }
        return response.use { r ->
            // Only the answer that opens a session names it: a late answer from the old one never replaces the new.
            if (sid == null && session == null) r.header("Mcp-Session-Id")?.let { session = it }
            when {
                r.code == 401 -> throw McpError("o servidor recusou o acesso (entre de novo)", 401)
                // 404 is the spec's "session gone"; older servers say 400 — either way nothing ran.
                (r.code == 404 || r.code == 400) && sid != null -> throw McpError("sessão do MCP expirou", 404)
                r.code == 202 || expectId == null -> JsonObject(emptyMap())
                !r.isSuccessful -> throw McpError("HTTP ${r.code}", r.code)
                else -> withContext(Dispatchers.IO) { read(r, expectId) }
            }
        }
    }

    private fun read(r: Response, id: Long): JsonObject? {
        val type = r.header("Content-Type").orEmpty()
        val source = r.body?.source() ?: return null
        if (!type.contains("text/event-stream")) {
            val text = source.readUtf8()
            return pick(JSON.parseToJsonElement(text), id)
        }
        // Server-sent events: "data:" lines, a blank line ends each event.
        val data = StringBuilder()
        while (true) {
            val line = source.readUtf8Line() ?: break
            when {
                line.startsWith("data:") -> data.append(line.removePrefix("data:").removePrefix(" ")).append('\n')
                line.isEmpty() && data.isNotEmpty() -> {
                    val event = runCatching { JSON.parseToJsonElement(data.toString()) }.getOrNull()
                    data.clear()
                    if (event != null) pick(event, id)?.let { return it }
                }
            }
        }
        if (data.isNotEmpty()) runCatching { JSON.parseToJsonElement(data.toString()) }.getOrNull()?.let { pick(it, id) }?.let { return it }
        return null
    }

    private fun pick(element: JsonElement, id: Long): JsonObject? = when (element) {
        is JsonArray -> element.firstNotNullOfOrNull { pick(it, id) }
        is JsonObject -> element.takeIf {
            val i = (it["id"] as? JsonPrimitive)?.contentOrNull
            i == id.toString() && (it.containsKey("result") || it.containsKey("error"))
        }
        else -> null
    }

    companion object {
        const val PROTOCOL = "2025-06-18"
        private const val MAX_PAGES = 20
        /** New sessions one request may open before it gives up. */
        private const val MAX_REOPEN = 2
        private val JSON_TYPE = "application/json".toMediaType()
        internal val JSON = Json { ignoreUnknownKeys = true }
        val EMPTY_SCHEMA = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }

        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            // A tool may take its time (a transcription, a history request).
            .readTimeout(150, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        /** A tool's content as text for the model, pictures apart. */
        fun resultOf(result: JsonObject): McpResult {
            val texts = ArrayList<String>()
            val images = ArrayList<McpImage>()
            (result["content"] as? JsonArray).orEmpty().forEach { c ->
                val o = c as? JsonObject ?: return@forEach
                when (o.s("type")) {
                    "text" -> o.s("text")?.let(texts::add)
                    "image" -> {
                        val data = o.s("data")
                        if (data != null) images += McpImage(o.s("mimeType") ?: "image/png", data)
                        texts += "[picture shown to the person]"
                    }
                    "audio" -> texts += "[audio]"
                    "resource" -> (o["resource"] as? JsonObject)?.let { r -> texts += r.s("text") ?: "[resource ${r.s("uri").orEmpty()}]" }
                    "resource_link" -> texts += "[${o.s("name") ?: "link"}: ${o.s("uri").orEmpty()}]"
                }
            }
            if (texts.isEmpty()) result["structuredContent"]?.takeIf { it !is JsonNull }?.let { texts += it.toString() }
            val isError = (result["isError"] as? JsonPrimitive)?.contentOrNull == "true"
            return McpResult(texts.joinToString("\n").ifBlank { if (isError) "error" else "ok" }, images, isError)
        }
    }
}

internal fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** OkHttp's call, suspended; cancelled with the coroutine. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(McpError(e.message ?: "sem conexão"))
        }
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
