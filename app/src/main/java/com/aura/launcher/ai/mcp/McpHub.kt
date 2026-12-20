package com.aura.launcher.ai.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.aura.launcher.ai.Sealer
import com.aura.launcher.ai.VaultSealer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** How the app proves who it is to the server. */
enum class McpAuthMode { NONE, OAUTH, TOKEN }

data class McpState(
    val url: String = "",
    val mode: McpAuthMode = McpAuthMode.NONE,
    val server: String = "",
    val tools: List<McpTool> = emptyList(),
    val disabled: Set<String> = emptySet(),
    val busy: Boolean = false,
    val error: String? = null,
) {
    val connected: Boolean get() = mode != McpAuthMode.NONE && url.isNotBlank()
    val enabled: List<McpTool> get() = if (connected) tools.filter { it.name !in disabled } else emptyList()
}

@Serializable
private data class StoredTool(val name: String, val title: String? = null, val description: String = "", val schema: String = "{}")

/**
 * The one MCP server the assistant uses: its address, the login, the tools it
 * offers (kept on the phone, so opening the assistant never waits for the
 * network) and which of them are switched off.
 *
 * Tokens are sealed with the phone's keystore ([Sealer]) and the file is kept
 * off backups (backup_rules.xml).
 */
class McpHub(
    context: Context,
    private val scope: CoroutineScope,
    private val sealer: Sealer = VaultSealer,
    private val auth: McpAuth = McpAuth(),
    private val clock: () -> Long = System::currentTimeMillis,
    clientVersion: String = "1",
) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<McpState> = _state.asStateFlow()
    private val tokenLock = Mutex()

    val client = McpClient(url = { _state.value.url }, token = ::bearer, clientVersion = clientVersion).also {
        // New session = maybe a restarted server with new tools: fetch the list again.
        it.onNewSession = { refreshTools() }
    }

    /** The server's own notes for the model (how to use its tools). */
    val instructions: String get() = prefs.getString(INSTRUCTIONS, "").orEmpty()

    private fun read(): McpState = McpState(
        url = prefs.getString(URL, "").orEmpty(),
        mode = runCatching { McpAuthMode.valueOf(prefs.getString(MODE, null) ?: "NONE") }.getOrDefault(McpAuthMode.NONE),
        server = prefs.getString(SERVER, "").orEmpty(),
        tools = readTools(),
        disabled = prefs.getStringSet(DISABLED, emptySet()).orEmpty().toSet(),
    )

    private fun readTools(): List<McpTool> = runCatching {
        McpClient.JSON.decodeFromString(ListSerializer(StoredTool.serializer()), prefs.getString(TOOLS, "[]") ?: "[]").map {
            McpTool(it.name, it.title, it.description, McpClient.JSON.parseToJsonElement(it.schema) as? JsonObject ?: McpClient.EMPTY_SCHEMA)
        }
    }.getOrDefault(emptyList())

    private fun publish(error: String? = _state.value.error, busy: Boolean = _state.value.busy) {
        _state.value = read().copy(error = error, busy = busy)
    }

    // ------------------------------------------------------------- settings --

    /** A new address forgets the old server entirely: login, tools, switches. */
    fun setUrl(value: String) {
        val v = value.trim()
        if (v == _state.value.url) return
        forget()
        prefs.edit().putString(URL, v).apply()
        client.reset()
        publish(error = null)
    }

    /** A fixed token instead of the login. Blank: back to nothing. */
    fun useToken(value: String) {
        val v = value.trim()
        if (v.isBlank()) return
        prefs.edit().putString(STATIC, sealer.seal(v)).putString(MODE, McpAuthMode.TOKEN.name).apply()
        client.reset()
        publish(error = null)
        refreshTools()
    }

    fun setEnabled(name: String, on: Boolean) {
        val now = _state.value.disabled.toMutableSet()
        if (on) now -= name else now += name
        prefs.edit().putStringSet(DISABLED, now).apply()
        publish()
    }

    fun setAllEnabled(on: Boolean) {
        prefs.edit().putStringSet(DISABLED, if (on) emptySet() else _state.value.tools.map { it.name }.toSet()).apply()
        publish()
    }

    /** Leaves the server: the login is revoked there (best effort) and forgotten here. */
    fun disconnect() {
        val endpoints = endpoints()
        val clientId = prefs.getString(CLIENT, null)
        val refresh = prefs.getString(REFRESH, null)?.let(sealer::open)
        forget()
        client.reset()
        publish(error = null)
        if (endpoints != null && clientId != null && refresh != null) scope.launch { auth.revoke(endpoints, clientId, refresh) }
    }

    private fun forget() {
        prefs.edit()
            .remove(MODE).remove(STATIC).remove(ACCESS).remove(REFRESH).remove(EXPIRES)
            .remove(TOOLS).remove(SERVER).remove(INSTRUCTIONS).remove(DISABLED).remove(REFRESHED)
            .remove(PENDING_VERIFIER).remove(PENDING_STATE).remove(PENDING_ENDPOINTS).remove(PENDING_CLIENT)
            .apply()
    }

    // ---------------------------------------------------------------- login --

    /** The browser intent that opens the server's login page. */
    suspend fun loginIntent(): Intent {
        val url = _state.value.url
        if (url.isBlank()) throw McpError("coloque o endereço do MCP")
        _state.update { it.copy(busy = true, error = null) }
        try {
            val e = auth.discover(url)
            // Registered again on every sign-in: an id the server forgot (it wiped
            // its clients) would otherwise lock the login out for good.
            val clientId = auth.register(e, McpAuth.REDIRECT, "Launcher")
            val verifier = McpAuth.randomToken(48)
            val stateToken = McpAuth.randomToken(16)
            // Kept apart until the login finishes: a sign-in given up halfway must not
            // touch the login that works (its refresh token belongs to the old client).
            prefs.edit()
                .putString(PENDING_ENDPOINTS, McpClient.JSON.encodeToString(McpEndpoints.serializer(), e))
                .putString(PENDING_CLIENT, clientId)
                .putString(PENDING_VERIFIER, sealer.seal(verifier))
                .putString(PENDING_STATE, stateToken)
                .apply()
            val page = auth.authorizeUrl(e, clientId, McpAuth.REDIRECT, McpAuth.challengeOf(verifier), stateToken)
            return Intent(Intent.ACTION_VIEW, Uri.parse(page)).addCategory(Intent.CATEGORY_BROWSABLE)
        } catch (e: Exception) {
            _state.update { it.copy(error = e.message) }
            throw e
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    /** The browser came back with `?code=…&state=…` (or an error). */
    suspend fun finishLogin(back: Uri) {
        val expected = prefs.getString(PENDING_STATE, null)
        val verifier = prefs.getString(PENDING_VERIFIER, null)?.let(sealer::open)
        // Anything without this login's state is someone else's link: ignored, the real login goes on.
        if (expected == null || verifier == null || back.getQueryParameter("state") != expected) return
        val e = prefs.getString(PENDING_ENDPOINTS, null)?.let { runCatching { McpClient.JSON.decodeFromString(McpEndpoints.serializer(), it) }.getOrNull() }
        val clientId = prefs.getString(PENDING_CLIENT, null)
        prefs.edit().remove(PENDING_STATE).remove(PENDING_VERIFIER).remove(PENDING_ENDPOINTS).remove(PENDING_CLIENT).apply()
        val error = back.getQueryParameter("error")
        val code = back.getQueryParameter("code")
        when {
            error != null -> return publish(error = "login cancelado ($error)")
            code == null -> return publish(error = "login sem código")
        }
        if (e == null || clientId == null) return publish(error = "login expirado — tente de novo")
        _state.update { it.copy(busy = true, error = null) }
        try {
            val tokens = withContext(NonCancellable) { auth.exchange(e, clientId, McpAuth.REDIRECT, code!!, verifier) }
            tokenLock.withLock {
                prefs.edit()
                    .putString(ENDPOINTS, McpClient.JSON.encodeToString(McpEndpoints.serializer(), e))
                    .putString(CLIENT, clientId)
                    .putString(MODE, McpAuthMode.OAUTH.name)
                    .apply()
                save(tokens)
            }
            client.reset()
            publish(error = null, busy = false)
            refreshTools()
        } catch (x: Exception) {
            publish(error = x.message, busy = false)
        }
    }

    private fun save(t: McpTokens) {
        prefs.edit()
            .putString(ACCESS, sealer.seal(t.access))
            .apply { if (t.refresh != null) putString(REFRESH, sealer.seal(t.refresh)) }
            .putLong(EXPIRES, t.expiresAt)
            .apply()
    }

    private fun endpoints(): McpEndpoints? = prefs.getString(ENDPOINTS, null)?.let {
        runCatching { McpClient.JSON.decodeFromString(McpEndpoints.serializer(), it) }.getOrNull()
    }

    /** The token for the next request; renewed a minute before it runs out, or when the server said 401. */
    private suspend fun bearer(force: Boolean): String? = when (_state.value.mode) {
        McpAuthMode.NONE -> null
        McpAuthMode.TOKEN -> prefs.getString(STATIC, null)?.let(sealer::open)
        McpAuthMode.OAUTH -> tokenLock.withLock {
            val access = prefs.getString(ACCESS, null)?.let(sealer::open)
            if (!force && access != null && prefs.getLong(EXPIRES, 0) - clock() > 60_000) return@withLock access
            val refresh = prefs.getString(REFRESH, null)?.let(sealer::open)
            val e = endpoints()
            val clientId = prefs.getString(CLIENT, null)
            if (refresh == null || e == null || clientId == null) return@withLock access
            try {
                // Not cut short by a cancelled question: the server already rotated the
                // refresh token, and losing the new one would end the login.
                withContext(NonCancellable) { auth.refresh(e, clientId, refresh).also(::save).access }
            } catch (x: McpError) {
                if (x.status == 401) {
                    // The login is gone (revoked, expired): say so instead of failing quietly forever.
                    prefs.edit().remove(MODE).remove(ACCESS).remove(REFRESH).apply()
                    publish(error = "o login do MCP expirou — entre de novo")
                    throw McpError("o login do MCP expirou — entre de novo nos ajustes", 401)
                }
                throw x
            }
        }
    }

    // ---------------------------------------------------------------- tools --

    /** Asks the server for its tools again (in the background). */
    fun refreshTools() {
        if (!_state.value.connected) return
        scope.launch { runCatching { reload() } }
    }

    /** When the assistant opens: a list older than [STALE_MS] is fetched again, quietly. */
    fun refreshIfStale() {
        if (_state.value.connected && clock() - prefs.getLong(REFRESHED, 0) > STALE_MS) refreshTools()
    }

    suspend fun reload() {
        _state.update { it.copy(busy = true, error = null) }
        try {
            val info = client.connect()
            val tools = client.tools()
            val stored = tools.map { StoredTool(it.name, it.title, it.description, it.schema.toString()) }
            prefs.edit()
                .putString(TOOLS, McpClient.JSON.encodeToString(ListSerializer(StoredTool.serializer()), stored))
                .putString(SERVER, info.name)
                .putString(INSTRUCTIONS, info.instructions.take(MAX_INSTRUCTIONS))
                .putLong(REFRESHED, clock())
                .apply()
            publish(error = null, busy = false)
        } catch (e: Exception) {
            publish(error = e.message ?: e.javaClass.simpleName, busy = false)
            throw e
        }
    }

    suspend fun call(name: String, arguments: JsonObject): McpResult = client.call(name, arguments)

    companion object {
        /** Also named in backup_rules.xml / data_extraction_rules.xml, which keep it off backups. */
        const val FILE = "mcp"
        private const val URL = "url"
        private const val MODE = "mode"
        private const val STATIC = "static_token"
        private const val ACCESS = "access"
        private const val REFRESH = "refresh"
        private const val EXPIRES = "expires"
        private const val CLIENT = "client_id"
        private const val ENDPOINTS = "endpoints"
        private const val PENDING_VERIFIER = "pending_verifier"
        private const val PENDING_STATE = "pending_state"
        private const val PENDING_ENDPOINTS = "pending_endpoints"
        private const val PENDING_CLIENT = "pending_client"
        private const val TOOLS = "tools"
        private const val SERVER = "server"
        private const val INSTRUCTIONS = "instructions"
        private const val DISABLED = "disabled"
        private const val REFRESHED = "refreshed"
        private const val STALE_MS = 30 * 60 * 1000L
        private const val MAX_INSTRUCTIONS = 4_000
    }
}
