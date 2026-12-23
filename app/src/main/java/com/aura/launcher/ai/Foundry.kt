package com.aura.launcher.ai

import android.util.Log
import com.aura.launcher.browser.Address
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class FoundryError(
    message: String,
    val status: Int = 0,
    /** The network, not the service: no signal, a dropped connection. */
    val offline: Boolean = false,
    /** Nothing came for a whole minute. Asking again would wait, and pay, all over. */
    val silent: Boolean = false,
) : Exception(message) {
    /** Likely gone in a second: worth asking again when nothing was said yet. */
    val passing: Boolean get() = (offline && !silent) || status in PASSING

    private companion object {
        val PASSING = setOf(408, 500, 502, 503, 504)
    }
}

/**
 * A deployment: the name the API is called with, the model it runs, and
 * whether it is one that turns speech into text rather than one that thinks.
 */
data class ModelInfo(val id: String, val base: String, val hears: Boolean = false)

/** What one response cost, as the API reports it. */
data class Usage(
    val input: Long = 0,
    val cached: Long = 0,
    val cacheWrite: Long = 0,
    val output: Long = 0,
    val searches: Int = 0,
)

/** What arrives while a response streams. */
sealed interface StreamEvent {
    data class Text(val delta: String) : StreamEvent
    /** The built-in web search started. */
    data object Searching : StreamEvent
    /** One finished output item: a message, a function call, a web search, reasoning. */
    data class Item(val item: JsonObject) : StreamEvent
}

/** A finished response: every output item (to replay in the next turn) and its usage. */
data class Reply(val output: List<JsonObject>, val usage: Usage) {
    val calls: List<JsonObject> get() = output.filter { it.str("type") == "function_call" }
    val text: String
        get() = output.filter { it.str("type") == "message" }.joinToString("") { message ->
            message["content"]?.jsonArray.orEmpty()
                .filter { it.jsonObject.str("type") == "output_text" }
                .joinToString("") { it.jsonObject.str("text").orEmpty() }
        }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/**
 * How a model wants its prompt cache asked for.
 *
 * - [BREAKPOINTS]: GPT-5.6 and later. A breakpoint marks the end of the fixed
 *   prefix and `prompt_cache_options` sets the mode; cache writes are billed,
 *   so only the prefix is written unless a loop benefits from more.
 * - [RETENTION]: GPT-4.1 to GPT-5.5. Automatic caching, a `prompt_cache_key`
 *   to route alike requests together and `prompt_cache_retention: 24h`.
 * - [KEY]: anything else (other GPT models, other vendors): the key only.
 *
 * Sending the wrong one is a 400 ("models before GPT-5.6 don't support
 * prompt_cache_options"), so this is decided by name, and a refusal is still
 * learned from (see [FoundryClient]).
 */
enum class CacheStyle { BREAKPOINTS, RETENTION, KEY }

object Foundry {

    /**
     * The resource's origin, from whatever was pasted: the bare resource name,
     * `https://x.openai.azure.com/`, the `/openai/v1` URL or a project URL.
     */
    fun root(endpoint: String): String? {
        val e = endpoint.trim().trimEnd('/')
        if (e.isEmpty()) return null
        if (!e.contains("://") && !e.contains('.')) return "https://$e.openai.azure.com"
        val withScheme = if (e.contains("://")) e else "https://$e"
        val uri = runCatching { java.net.URI(withScheme) }.getOrNull() ?: return null
        if (uri.scheme != "https" && uri.scheme != "http") return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        // The key goes with every request: in the open only to a machine on one's own network.
        val scheme = if (uri.scheme == "http" && Address.isPrivate(withScheme)) "http" else "https"
        return "$scheme://$host$port"
    }

    fun cacheStyle(base: String): CacheStyle {
        val m = base.lowercase()
        return when {
            Regex("""^gpt-(5\.([6-9]|\d{2,})|([6-9]|\d{2,})(\.\d+)?)([-.]|$)""").containsMatchIn(m) -> CacheStyle.BREAKPOINTS
            Regex("""^gpt-(4\.1|5(\.[0-5])?)([-.]|$)""").containsMatchIn(m) -> CacheStyle.RETENTION
            else -> CacheStyle.KEY
        }
    }

    /** Speech-to-text deployments: gpt-4o(-mini)-transcribe, whisper and the like. */
    fun isTranscriber(base: String): Boolean =
        Regex("""transcri|whisper""", RegexOption.IGNORE_CASE).containsMatchIn(base)

    /** Deployments that are not chat models: voice, images, embeddings and the like. */
    fun isChatModel(base: String): Boolean =
        !Regex("""transcri|whisper|tts|realtime|(^|[-_])live([-_]|\d|$)|image|dall-?e|sora|embed|decision|audio""", RegexOption.IGNORE_CASE)
            .containsMatchIn(base)

    /**
     * One request body for the Responses API.
     *
     * [prefix] is the fixed instructions, sent as the first input item so it
     * can carry a cache breakpoint; [input] is everything after it. Nothing
     * that changes between requests may go in [prefix] or [tools]: the date,
     * the place and the question all belong in [input].
     *
     * @param growing true for loops whose history grows request by request
     *   (the screen agent): the cache then also follows the latest message,
     *   so each step reads what the step before wrote.
     */
    fun body(
        config: AiConfig,
        prefix: String,
        input: List<JsonElement>,
        tools: JsonArray,
        maxOutput: Int,
        cacheKey: String,
        include: List<String> = emptyList(),
        growing: Boolean = false,
    ): JsonObject {
        val style = cacheStyle(config.baseModel.ifBlank { config.model })
        return buildJsonObject {
            put("model", config.model)
            put("store", false)
            put("stream", true)
            put("max_output_tokens", maxOutput)
            putJsonObject("reasoning") { put("effort", config.effort.wire) }
            put("prompt_cache_key", cacheKey)
            when (style) {
                CacheStyle.BREAKPOINTS -> putJsonObject("prompt_cache_options") {
                    put("mode", if (growing) "implicit" else "explicit")
                    put("ttl", "30m")
                }
                CacheStyle.RETENTION -> put("prompt_cache_retention", "24h")
                CacheStyle.KEY -> Unit
            }
            if (tools.isNotEmpty()) put("tools", tools)
            if (include.isNotEmpty()) put("include", JsonArray(include.map { JsonPrimitive(it) }))
            put("input", buildJsonArray {
                add(buildJsonObject {
                    put("type", "message")
                    put("role", "developer")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "input_text")
                            put("text", prefix)
                            if (style == CacheStyle.BREAKPOINTS) {
                                putJsonObject("prompt_cache_breakpoint") { put("mode", "explicit") }
                            }
                        })
                    })
                })
                input.forEach { add(it) }
            })
        }
    }

    /** A user message with plain text. */
    fun userText(text: String): JsonObject = buildJsonObject {
        put("type", "message")
        put("role", "user")
        put("content", buildJsonArray {
            add(buildJsonObject { put("type", "input_text"); put("text", text) })
        })
    }

    /** What a function call answered, to send back. */
    fun callOutput(callId: String, output: String): JsonObject = buildJsonObject {
        put("type", "function_call_output")
        put("call_id", callId)
        put("output", output)
    }

    /** A function tool in the Responses API shape (flat, not nested under "function"). */
    fun function(name: String, description: String, properties: JsonObject, required: List<String>): JsonObject =
        buildJsonObject {
            put("type", "function")
            put("name", name)
            put("description", description)
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", properties)
                put("required", JsonArray(required.map { JsonPrimitive(it) }))
                put("additionalProperties", false)
            })
            put("strict", false)
        }

    /**
     * "Unsupported parameter: 'x' … Use 'y' instead." and the other ways an
     * API says a field is not its own → the field, and its new name if any.
     */
    fun lessonOf(message: String): Pair<String, String?>? {
        val patterns = listOf(
            Regex("""unsupported (?:parameter|value)\W+'([a-z_.]+)'""", RegexOption.IGNORE_CASE),
            Regex("""unknown parameter\W+'([a-z_.]+)'""", RegexOption.IGNORE_CASE),
            Regex("""unrecognized request arguments? supplied\W+([a-z_.]+)""", RegexOption.IGNORE_CASE),
            Regex("""invalid value for '([a-z_.]+)'""", RegexOption.IGNORE_CASE),
            Regex("""don'?t support[^.]*?\b(prompt_cache_options|prompt_cache_breakpoint|prompt_cache_retention|prompt_cache_key)""", RegexOption.IGNORE_CASE),
        )
        val m = patterns.firstNotNullOfOrNull { it.find(message) } ?: return null
        val instead = Regex("""use '([a-z_.]+)' instead""", RegexOption.IGNORE_CASE).find(message)?.groupValues?.get(1)
        return m.groupValues[1].substringBefore('.') to instead
    }

    /** Applies what was learned about a model to a body. */
    fun adapt(body: JsonObject, drop: Set<String>, rename: Map<String, String>): JsonObject {
        if (drop.isEmpty() && rename.isEmpty()) return body
        val out = LinkedHashMap<String, JsonElement>()
        for ((k, v) in body) {
            if (k in drop) continue
            out[rename[k] ?: k] = v
        }
        if ("prompt_cache_breakpoint" in drop || "prompt_cache_options" in drop) {
            out["input"]?.let { out["input"] = stripBreakpoints(it.jsonArray) }
        }
        return JsonObject(out)
    }

    private fun stripBreakpoints(input: JsonArray): JsonArray = JsonArray(input.map { item ->
        val obj = item as? JsonObject ?: return@map item
        val content = obj["content"] as? JsonArray ?: return@map item
        JsonObject(obj + ("content" to JsonArray(content.map { c ->
            (c as? JsonObject)?.let { JsonObject(it - "prompt_cache_breakpoint") } ?: c
        })))
    })

    fun usageOf(response: JsonObject?): Usage {
        val u = response?.get("usage") as? JsonObject ?: return Usage()
        val details = u["input_tokens_details"] as? JsonObject
        val web = ((response["tool_usage"] as? JsonObject)?.get("web_search") as? JsonObject)
        return Usage(
            input = (u["input_tokens"] as? JsonPrimitive)?.longOrNull ?: 0,
            cached = (details?.get("cached_tokens") as? JsonPrimitive)?.longOrNull ?: 0,
            cacheWrite = (details?.get("cache_write_tokens") as? JsonPrimitive)?.longOrNull ?: 0,
            output = (u["output_tokens"] as? JsonPrimitive)?.longOrNull ?: 0,
            searches = (web?.get("num_requests") as? JsonPrimitive)?.intOrNull ?: 0,
        )
    }
}

/**
 * The Foundry's v1 API: deployments and streamed responses.
 *
 * Stateless on purpose (`store: false`): each request carries what it needs,
 * and the fixed part always goes first and identical, which is what makes the
 * prompt cache hit.
 */
class FoundryClient(
    private val endpoint: () -> String,
    private val secret: () -> String?,
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val onUsage: (Usage) -> Unit = {},
) {

    constructor(store: AiStore, onUsage: (Usage) -> Unit) :
        this({ store.config.value.endpoint }, store::key, DEFAULT_HTTP, onUsage)

    private fun root(): String = Foundry.root(endpoint()) ?: throw FoundryError("Endpoint inválido")

    private fun key(): String = secret() ?: throw FoundryError("Falta a chave")

    /**
     * Deployed models that think and models that transcribe, by the older
     * deployments listing (the v1 one lists the whole catalog).
     */
    suspend fun models(): List<ModelInfo> = withContext(Dispatchers.IO) {
        var last: FoundryError? = null
        for (version in listOf("2022-12-01", "2023-05-15")) {
            try {
                val text = get("${root()}/openai/deployments?api-version=$version")
                val data = JSON.parseToJsonElement(text).jsonObject["data"]?.jsonArray.orEmpty()
                return@withContext data.mapNotNull { d ->
                    val o = d.jsonObject
                    val id = o.str("id") ?: return@mapNotNull null
                    val status = o.str("status") ?: "succeeded"
                    if (status != "succeeded") return@mapNotNull null
                    val base = o.str("model") ?: id
                    when {
                        Foundry.isTranscriber(base) || Foundry.isTranscriber(id) -> ModelInfo(id, base, hears = true)
                        Foundry.isChatModel(base) && Foundry.isChatModel(id) -> ModelInfo(id, base)
                        else -> null
                    }
                }.sortedBy { it.id.lowercase() }
            } catch (e: FoundryError) {
                last = e
                if (e.status == 401 || e.status == 403) break
            }
        }
        throw last ?: FoundryError("Sem resposta")
    }

    /**
     * Opens the connection (DNS, TLS) ahead of the first request, with a
     * request that needs no key and costs nothing. On a phone that is half a
     * second to a second the first question no longer waits for.
     */
    fun warmConnection() {
        val origin = Foundry.root(endpoint()) ?: return
        runCatching {
            http.newCall(Request.Builder().url(origin).head().build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            })
        }
    }

    private suspend fun get(url: String): String {
        val request = Request.Builder().url(url).header("api-key", key()).get().build()
        http.newCall(request).await().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw FoundryError(errorText(text, res.code), res.code)
            return text
        }
    }

    /**
     * Streams one response. Retries a 429 after the wait it asks for, and a
     * 400 that names a field the model does not take, without that field —
     * remembered per model, so the next request goes right the first time.
     * A dropped connection or a hiccup of the service is asked again too,
     * as long as not a word was shown yet: the person never sees it.
     */
    suspend fun respond(body: JsonObject, onEvent: (StreamEvent) -> Unit = {}): Reply {
        val model = body.str("model").orEmpty()
        val where = "${endpoint()}|$model"
        var attempt = 0
        var hiccups = 0
        var said = false
        val listen: (StreamEvent) -> Unit = { if (it is StreamEvent.Text) said = true; onEvent(it) }
        while (true) {
            attempt++
            val rules = LEARNED.getOrPut(where) { Rules() }
            val payload = Foundry.adapt(body, rules.drop, rules.rename)
            try {
                return withContext(Dispatchers.IO) { stream(payload, listen) }
            } catch (e: FoundryError) {
                if (attempt > 4) throw e
                if (e.passing && !said && hiccups < MAX_HICCUPS) {
                    hiccups++
                    delay(HICCUP_MS * hiccups)
                    continue
                }
                if (e.status == 429 && !said) {
                    delay(retryDelay(e.message.orEmpty(), attempt))
                    continue
                }
                if (e.status == 400) {
                    val lesson = Foundry.lessonOf(e.message.orEmpty())
                    if (lesson != null && (lesson.first in payload || lesson.first == "prompt_cache_breakpoint")) {
                        Log.i(TAG, "$model does not take ${lesson.first}; ${lesson.second?.let { "renamed to $it" } ?: "dropped"}")
                        if (lesson.second != null) rules.rename[lesson.first] = lesson.second!!
                        else {
                            rules.drop += lesson.first
                            if (lesson.first.startsWith("prompt_cache_options")) rules.drop += "prompt_cache_breakpoint"
                        }
                        continue
                    }
                }
                throw e
            }
        }
    }

    private suspend fun stream(body: JsonObject, onEvent: (StreamEvent) -> Unit): Reply {
        val request = Request.Builder()
            .url("${root()}/openai/v1/responses")
            .header("api-key", key())
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()
        val call = http.newCall(request)
        val response = call.await()
        // Reading the stream blocks a thread, which a cancelled coroutine does
        // not notice. A watcher cancels the call itself the moment the
        // coroutine is cancelled, so ✕ stops at once instead of after the
        // whole answer has streamed (and been paid for).
        return cancellable(call) { read(response, onEvent) }
    }

    /**
     * Runs a blocking read of [call]'s answer so that cancelling the
     * coroutine cuts the call at once (see [stream]).
     */
    private suspend fun <T> cancellable(call: Call, block: () -> T): T = try {
        coroutineScope {
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { runCatching { call.cancel() } }
            }
            try { block() } finally { watcher.cancel() }
        }
    } catch (e: FoundryError) {
        // A call cut by the watcher reads as a dropped connection: it is a cancellation.
        currentCoroutineContext().ensureActive()
        throw e
    }

    /**
     * Speech to text with a transcription deployment, the words streamed to
     * [onDelta] as they come. No language is forced: Portuguese, Spanish or
     * English are recognised as spoken. [prompt] carries words worth
     * spelling right (the names of the apps on the phone).
     *
     * The v1 route does not reach transcription deployments (tested: it
     * answers DeploymentNotFound), so this one uses the deployments route.
     */
    suspend fun transcribe(
        audio: java.io.File,
        mime: String,
        deployment: String,
        prompt: String? = null,
        onDelta: (String) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            attempt++
            val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("file", audio.name, audio.asRequestBody(mime.toMediaType()))
                .addFormDataPart("stream", "true")
                .apply { if (!prompt.isNullOrBlank()) addFormDataPart("prompt", prompt) }
                .build()
            val url = root().toHttpUrl().newBuilder()
                .addPathSegments("openai/deployments").addPathSegment(deployment).addPathSegments("audio/transcriptions")
                .addQueryParameter("api-version", TRANSCRIBE_VERSION)
                .build()
            val call = http.newCall(Request.Builder().url(url).header("api-key", key()).post(body).build())
            try {
                val response = call.await()
                return@withContext cancellable(call) { readTranscript(response, onDelta) }
            } catch (e: FoundryError) {
                if (attempt >= 3) throw e
                if (e.status == 429) { delay(retryDelay(e.message.orEmpty(), attempt)); continue }
                if (e.passing) { delay(HICCUP_MS * attempt); continue }
                throw e
            }
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private fun readTranscript(response: Response, onDelta: (String) -> Unit): String = response.use { res ->
        if (!res.isSuccessful) throw FoundryError(errorText(res.body?.string().orEmpty(), res.code), res.code)
        val type = res.body?.contentType()?.subtype.orEmpty()
        val source = res.body?.source() ?: throw FoundryError("Resposta vazia")
        if (type == "json") {
            return@use JSON.parseToJsonElement(source.readUtf8()).jsonObject.str("text").orEmpty()
        }
        val heard = StringBuilder()
        try {
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.substring(5).trim()
                if (data == "[DONE]") break
                val event = runCatching { JSON.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                when (event.str("type")) {
                    "transcript.text.delta" -> event.str("delta")?.let { heard.append(it); onDelta(it) }
                    "transcript.text.done" -> {
                        val u = event["usage"] as? JsonObject
                        onUsage(Usage(
                            input = (u?.get("input_tokens") as? JsonPrimitive)?.longOrNull ?: 0,
                            output = (u?.get("output_tokens") as? JsonPrimitive)?.longOrNull ?: 0,
                        ))
                        return@use event.str("text") ?: heard.toString()
                    }
                    "error" -> throw FoundryError((event["error"] as? JsonObject)?.str("message") ?: data)
                }
            }
        } catch (e: IOException) {
            throw FoundryError("Conexão caiu: ${e.message}", offline = true, silent = e is java.net.SocketTimeoutException)
        }
        heard.toString()
    }

    private fun read(response: Response, onEvent: (StreamEvent) -> Unit): Reply {
        response.use { res ->
            if (!res.isSuccessful) {
                throw FoundryError(errorText(res.body?.string().orEmpty(), res.code), res.code)
            }
            val source = res.body?.source() ?: throw FoundryError("Resposta vazia")
            val items = ArrayList<JsonObject>()
            var usage: Usage? = null
            try {
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.substring(5).trim()
                    if (data == "[DONE]") break
                    val event = runCatching { JSON.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    when (event.str("type")) {
                        "response.output_text.delta" -> event.str("delta")?.let { if (it.isNotEmpty()) onEvent(StreamEvent.Text(it)) }
                        "response.web_search_call.in_progress", "response.web_search_call.searching" -> onEvent(StreamEvent.Searching)
                        "response.output_item.done" -> (event["item"] as? JsonObject)?.let {
                            items += it
                            onEvent(StreamEvent.Item(it))
                        }
                        "response.completed" -> {
                            usage = Foundry.usageOf(event["response"] as? JsonObject)
                            break
                        }
                        "response.failed", "response.incomplete" -> {
                            val r = event["response"] as? JsonObject
                            Foundry.usageOf(r).let(onUsage)
                            val reason = (r?.get("error") as? JsonObject)?.str("message")
                                ?: (r?.get("incomplete_details") as? JsonObject)?.str("reason")
                                ?: "resposta incompleta"
                            // Cut by max_output_tokens with something already said: keep it.
                            if (reason == "max_output_tokens" && items.isNotEmpty()) return Reply(items, Usage())
                            throw FoundryError(reason)
                        }
                        "error" -> throw FoundryError(
                            event.str("message") ?: (event["error"] as? JsonObject)?.str("message") ?: data,
                            statusOf(event["error"] as? JsonObject ?: event),
                        )
                    }
                }
            } catch (e: IOException) {
                throw FoundryError("Conexão caiu: ${e.message}", offline = true, silent = e is java.net.SocketTimeoutException)
            }
            val done = usage ?: Usage()
            onUsage(done)
            return Reply(items, done)
        }
    }

    private class Rules {
        val drop: MutableSet<String> = mutableSetOf()
        val rename: MutableMap<String, String> = mutableMapOf()
    }

    companion object {
        private const val TAG = "Foundry"
        private val JSON = Json { ignoreUnknownKeys = true }
        private val JSON_TYPE = "application/json".toMediaType()
        /** A connection that dropped or a service that stumbled is tried again this many times. */
        private const val MAX_HICCUPS = 2
        private const val HICCUP_MS = 700L

        /** Errors in the middle of a stream name themselves in words, not in HTTP. */
        private fun statusOf(error: JsonObject): Int {
            val code = error["code"] as? JsonPrimitive ?: return 0
            return code.intOrNull ?: when (code.contentOrNull) {
                "rate_limit_exceeded" -> 429
                "server_error", "internal_error" -> 500
                else -> 0
            }
        }

        private val LEARNED = ConcurrentHashMap<String, Rules>()
        /** Transcription on the deployments route (tested with gpt-4o-mini-transcribe). */
        const val TRANSCRIBE_VERSION = "2025-03-01-preview"

        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            // Between two streamed lines, not for the whole answer.
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // From the Wi-Fi to the street the old connection dies without a word, and the next
            // question waited a minute on it. While one is open it is felt for; idle ones are let go.
            .pingInterval(12, TimeUnit.SECONDS)
            .connectionPool(okhttp3.ConnectionPool(4, 60, TimeUnit.SECONDS))
            .build()

        fun errorText(body: String, code: Int): String {
            val message = runCatching {
                (JSON.parseToJsonElement(body).jsonObject["error"] as? JsonObject)?.str("message")
            }.getOrNull()
            return "HTTP $code: " + (message ?: body.trim().take(300))
        }

        /** "retry after 6 seconds", or 2 s, 4 s, 6 s…; never more than 10 s. */
        fun retryDelay(message: String, attempt: Int): Long {
            val asked = Regex("""after (\d+) second""", RegexOption.IGNORE_CASE).find(message)?.groupValues?.get(1)?.toLongOrNull()
            return ((asked?.plus(1)) ?: (2L * attempt)).coerceIn(1, 10) * 1000
        }
    }
}

/** An OkHttp call as a cancellable suspension: cancelling the coroutine cancels the request. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(FoundryError("Sem conexão: ${e.message}", offline = true, silent = e is java.net.SocketTimeoutException))
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
