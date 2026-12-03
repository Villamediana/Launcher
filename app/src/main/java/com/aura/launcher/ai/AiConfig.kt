package com.aura.launcher.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How hard the model thinks before answering. Sent as `reasoning.effort`. */
enum class Effort(val wire: String) { LOW("low"), MEDIUM("medium") }

/**
 * Which Foundry, which model.
 *
 * [model] is the deployment name (what the API calls `model`) of the model
 * that thinks; [baseModel] is what that deployment runs, which decides how
 * caching is asked for. [hearModel] is the deployment that transcribes.
 */
data class AiConfig(
    val endpoint: String = "",
    val hasKey: Boolean = false,
    val model: String = "",
    val baseModel: String = "",
    val effort: Effort = Effort.LOW,
    /** The deployment that turns the voice into text; empty: the phone's own recogniser. */
    val hearModel: String = "",
) {
    val ready: Boolean get() = endpoint.isNotBlank() && hasKey && model.isNotBlank()
}

/**
 * The connection settings, in their own small preferences file.
 *
 * Kept apart from the launcher's DataStore on purpose: the key is sealed by
 * [KeyVault], and nothing else in the launcher needs to know any of this.
 */
class AiStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(read())
    val config: StateFlow<AiConfig> = _config.asStateFlow()

    private fun read() = AiConfig(
        endpoint = prefs.getString(ENDPOINT, "").orEmpty(),
        hasKey = !prefs.getString(KEY, null).isNullOrEmpty(),
        model = prefs.getString(MODEL, "").orEmpty(),
        baseModel = prefs.getString(BASE, "").orEmpty(),
        effort = runCatching { Effort.valueOf(prefs.getString(EFFORT, null) ?: "LOW") }.getOrDefault(Effort.LOW),
        hearModel = prefs.getString(HEAR, "").orEmpty(),
    )

    /** The key in plain text, only for building a request. */
    fun key(): String? = prefs.getString(KEY, null)?.let { KeyVault.open(it) }

    fun setEndpoint(value: String) = edit { putString(ENDPOINT, value.trim()) }

    fun setKey(value: String) = edit {
        if (value.isBlank()) remove(KEY) else putString(KEY, KeyVault.seal(value.trim()))
    }

    fun setModel(id: String, base: String) = edit { putString(MODEL, id).putString(BASE, base) }

    fun setEffort(effort: Effort) = edit { putString(EFFORT, effort.name) }

    /** Empty: listen with the phone's recogniser. */
    fun setHearModel(id: String) = edit { putString(HEAR, id) }

    /** When the assistant last sent its fixed instructions: is the prompt cache still warm? */
    var lastAssistAt: Long
        get() = prefs.getLong("assist_at", 0)
        set(value) = prefs.edit().putLong("assist_at", value).apply()

    /** Tokens and searches, today and since the start, for the line under the model. */
    data class Spent(val today: Usage, val total: Usage)

    private val _spent = MutableStateFlow(readSpent())
    val spent: StateFlow<Spent> = _spent.asStateFlow()

    private fun today(): String = java.time.LocalDate.now().toString()

    private fun readUsage(prefix: String) = Usage(
        input = prefs.getLong("${prefix}in", 0),
        cached = prefs.getLong("${prefix}cached", 0),
        cacheWrite = prefs.getLong("${prefix}write", 0),
        output = prefs.getLong("${prefix}out", 0),
        searches = prefs.getInt("${prefix}search", 0),
    )

    private fun readSpent(): Spent {
        val day = if (prefs.getString("spent_day", null) == today()) readUsage("d_") else Usage()
        return Spent(day, readUsage("t_"))
    }

    @Synchronized
    fun addUsage(u: Usage) {
        if (u == Usage()) return
        val sameDay = prefs.getString("spent_day", null) == today()
        val day = if (sameDay) readUsage("d_") else Usage()
        val total = readUsage("t_")
        fun android.content.SharedPreferences.Editor.write(prefix: String, a: Usage) = this
            .putLong("${prefix}in", a.input + u.input)
            .putLong("${prefix}cached", a.cached + u.cached)
            .putLong("${prefix}write", a.cacheWrite + u.cacheWrite)
            .putLong("${prefix}out", a.output + u.output)
            .putInt("${prefix}search", a.searches + u.searches)
        prefs.edit().putString("spent_day", today()).write("d_", day).write("t_", total).apply()
        _spent.value = readSpent()
    }

    private fun edit(block: android.content.SharedPreferences.Editor.() -> android.content.SharedPreferences.Editor) {
        prefs.edit().block().apply()
        _config.value = read()
    }

    companion object {
        /** Also named in backup_rules.xml, which keeps it off backups. */
        const val FILE = "ai"
        private const val ENDPOINT = "endpoint"
        private const val KEY = "key"
        private const val MODEL = "model"
        private const val BASE = "base_model"
        private const val EFFORT = "effort"
        private const val HEAR = "hear_model"
    }
}
