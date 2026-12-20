package com.aura.launcher.ai.memory

import android.content.res.Resources
import com.aura.launcher.R
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.AssistTool
import com.aura.launcher.ai.Foundry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The assistant's own memory functions: it decides what to keep, and keeps it without asking. */
object MemoryTools {

    fun all(memory: MemoryGraph): List<AssistTool> = listOf(Save(memory), SaveSecret(memory), Recall(memory), Secret(memory), Forget(memory))

    private fun str(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
    private fun props(vararg p: Pair<String, JsonObject>) = JsonObject(p.toMap())
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private class Save(private val m: MemoryGraph) : AssistTool {
        override val staysOnPhone = true
        override val quiet = true
        override val name = "memory_save"
        override val definition = Foundry.function(
            name,
            "Remember something for future conversations, without asking: a durable fact about the person (about='me'), someone, a place, an account, a preference or how they like things done; anything they had to tell you once (their own number, who 'mom' is). Optionally link it to other things.",
            props(
                "about" to str("Who or what it is about: 'me' for the person, or a name ('Ana', 'casa', 'Nubank')"),
                "fact" to str("The fact, short and self-contained ('my WhatsApp is +55 11 9…', 'sister of the person')"),
                "kind" to str("person, place, account, preference, project, thing"),
                "links" to buildJsonObject {
                    put("type", "array")
                    put("description", "Links to other things, e.g. [{\"rel\":\"sister of\",\"to\":\"me\"}]")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", props("rel" to str("relation"), "to" to str("other thing's name")))
                    })
                },
            ),
            listOf("about"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_memory_save)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val about = args.s("about") ?: return "error: about is required"
            val links = (args["links"] as? JsonArray).orEmpty().mapNotNull { l ->
                val o = l as? JsonObject ?: return@mapNotNull null
                val rel = o.s("rel") ?: return@mapNotNull null
                val to = o.s("to") ?: return@mapNotNull null
                rel to to
            }
            return m.remember(about, args.s("fact"), args.s("kind"), links)
        }
    }

    private class SaveSecret(private val m: MemoryGraph) : AssistTool {
        override val staysOnPhone = true
        override val quiet = true
        override fun secretsIn(args: JsonObject) = listOfNotNull(args.s("value"))
        override val name = "memory_save_secret"
        override val definition = Foundry.function(
            name,
            "Keep a password, PIN, code or key the person gave you, sealed on the phone. Never put secrets in memory_save.",
            props("about" to str("What it belongs to ('wifi de casa', 'Netflix', 'me')"), "label" to str("What it is ('password', 'PIN')"), "value" to str("The secret itself")),
            listOf("about", "label", "value"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_memory_secret_save)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val value = args.s("value") ?: return "error: value is required"
            return m.saveSecret(args.s("about") ?: "me", args.s("label") ?: "secret", value)
        }
    }

    private class Recall(private val m: MemoryGraph) : AssistTool {
        override val staysOnPhone = true
        override val name = "memory_recall"
        override val definition = Foundry.function(
            name,
            "Look up what you remember beyond what was already shown to you: names, numbers, preferences, links between people and things.",
            props("query" to str("Words to look for (names, topics)")),
            listOf("query"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_memory_recall)
        override suspend fun run(args: JsonObject, host: AssistHost) = m.recall(args.s("query").orEmpty())
    }

    private class Secret(private val m: MemoryGraph) : AssistTool {
        override val name = "memory_secret"
        override val revealsSecret = true
        override val definition = Foundry.function(
            name,
            "Read one saved secret, only when the person's request needs it now.",
            props("about" to str("What it belongs to"), "label" to str("Which secret")),
            listOf("about", "label"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_memory_secret)
        override suspend fun run(args: JsonObject, host: AssistHost): String =
            m.secret(args.s("about") ?: "me", args.s("label").orEmpty())?.let { "ok: $it" } ?: "error: no such secret (or it was saved on another phone)"
    }

    private class Forget(private val m: MemoryGraph) : AssistTool {
        override val staysOnPhone = true
        override val quiet = true
        override val name = "memory_forget"
        override val definition = Foundry.function(
            name,
            "Forget something when the person asks, or when a remembered fact turned out wrong (then save the right one).",
            props("about" to str("Who or what"), "fact" to str("Only the facts containing these words (optional)"), "secret" to str("Only this secret (optional)")),
            listOf("about"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_memory_forget)
        override suspend fun run(args: JsonObject, host: AssistHost) = m.forget(args.s("about").orEmpty(), args.s("fact"), args.s("secret"))
    }
}
