package com.aura.launcher.ai

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Talks to a real Foundry, only when FOUNDRY_PROBE_KEY and FOUNDRY_PROBE_URL
 * are set (never in a normal run). Prints which functions the model picks
 * for a few things people say, with the real instructions and tool list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveFoundryProbe {

    private val key = System.getenv("FOUNDRY_PROBE_KEY")
    private val url = System.getenv("FOUNDRY_PROBE_URL")
    private val model = System.getenv("FOUNDRY_PROBE_MODEL") ?: "gpt-5.6-luna"

    @Test fun whatTheModelCalls() {
        assumeTrue(key != null && url != null)
        val app: AuraApp = ApplicationProvider.getApplicationContext()
        val called = mutableListOf<String>()
        val tools = (PhoneTools.all(app) + ScreenTool(app) + ReadScreenTool()).map { real ->
            object : AssistTool {
                override val name = real.name
                override val definition = real.definition
                override val final = real.final
                override fun label(args: JsonObject, res: Resources) = real.name
                override suspend fun run(args: JsonObject, host: AssistHost): String {
                    called += "${real.name}$args"
                    return when (real.name) {
                        "agenda" -> "ok:\n- Dentista: 15:00"
                        "read_screen" -> "ok: WhatsApp shows:\nMãe\nfilho, amanhã o almoço é às 13h na casa da vó, traz o bolo\n14:02"
                        else -> "ok"
                    }
                }
            }
        }
        val host = object : AssistHost {
            override val context: Context get() = app
            override fun close() {}
        }
        val usage = mutableListOf<Usage>()
        for (said in listOf(
            "abre o whatsapp",
            "liga a lanterna",
            "põe um timer de 5 minutos pro arroz",
            "o que eu tenho hoje na agenda?",
            "quanto é 17 vezes 23?",
            "compartilha no whatsapp o texto: bom dia!",
            "manda uma mensagem pro João no WhatsApp dizendo que eu chego às 8",
            "abre o youtube e procura receita de bolo de cenoura",
            "resume isso aqui pra mim",
            "o que significa essa mensagem?",
        )) {
            called.clear()
            val a = Assistant(
                app, CoroutineScope(Dispatchers.Unconfined),
                foundry = { FoundryClient({ url!! }, { key }, onUsage = { usage += it }) },
                config = { AiConfig(url!!, true, model, model) },
                tools = { tools },
                conversation = Conversation(),
            )
            a.ask(said, host)
            val s = runBlocking { withTimeout(60_000) { a.state.first { it.working == null && it.turns.lastOrNull()?.done == true } } }
            val t = s.turns.last()
            println("PROBE «$said» → calls=$called answer=${t.answer.take(120).replace("\n", " ")} error=${t.error}")
        }
        println("PROBE usage=" + usage.joinToString { "in ${it.input}/cached ${it.cached}/write ${it.cacheWrite}/out ${it.output}" })
    }

    /** One step of the screen agent on a fake WhatsApp chat list. */
    @Test fun screenAgentStep() {
        assumeTrue(key != null && url != null)
        val screen = com.aura.launcher.control.Screen(
            "WhatsApp", "com.whatsapp", com.aura.launcher.control.FakeScreens.chats(), false, 1080, 2400,
        )
        val client = FoundryClient({ url!! }, { key })
        repeat(2) {
            val body = Foundry.body(
                AiConfig(url!!, true, model, model), com.aura.launcher.control.ScreenAgent.PROMPT,
                listOf(com.aura.launcher.control.ScreenAgent.turn("manda pro João que eu chego às 8", listOf("1. open_app name=WhatsApp → ok"), screen, 2, null)),
                com.aura.launcher.control.ScreenAgent.TOOLS, 700, "launcher-screen",
            )
            val reply = runBlocking { client.respond(body) }
            println("PROBE screen → " + reply.calls.joinToString { "${it.str("name")}${it.str("arguments")}" } +
                " usage in ${reply.usage.input}/cached ${reply.usage.cached}/out ${reply.usage.output}")
        }
    }
    /** Latency of the knobs that could make it faster: verbosity, reasoning effort. */
    @Test fun speed() {
        assumeTrue(key != null && url != null)
        val client = FoundryClient({ url!! }, { key })
        fun timed(label: String, body: JsonObject) {
            val t0 = System.nanoTime()
            var first = 0L
            val reply = runBlocking { client.respond(body) { if (first == 0L && it is StreamEvent.Text) first = System.nanoTime() } }
            val total = (System.nanoTime() - t0) / 1_000_000
            val ttft = if (first == 0L) -1 else (first - t0) / 1_000_000
            println("PROBE speed $label: total ${total}ms first ${ttft}ms out ${reply.usage.output} → " +
                (reply.calls.joinToString { "${it.str("name")}${it.str("arguments")}" }.ifEmpty { reply.text.take(80).replace("\n", " ") }))
        }
        val cfg = AiConfig(url!!, true, model, model)
        val ask = Foundry.body(cfg, Assistant.PROMPT, listOf(Foundry.userText("[quarta, 3 dez 2026, 18:00 · America/Sao_Paulo · São Paulo]\nqual a capital da Austrália e por que não é Sydney?")),
            kotlinx.serialization.json.JsonArray(emptyList()), 1600, "launcher-assist")
        val verbose = kotlinx.serialization.json.buildJsonObject { put("verbosity", kotlinx.serialization.json.JsonPrimitive("low")) }
        repeat(2) {
            timed("ask/plain", ask)
            timed("ask/verbosity-low", JsonObject(ask + ("text" to verbose)))
        }
        val screen = com.aura.launcher.control.Screen("WhatsApp", "com.whatsapp", com.aura.launcher.control.FakeScreens.chats(), false, 1080, 2400)
        val step = Foundry.body(cfg, com.aura.launcher.control.ScreenAgent.PROMPT,
            listOf(com.aura.launcher.control.ScreenAgent.turn("manda pro João que eu chego às 8", listOf("1. open_app name=WhatsApp → ok"), screen, 2, null)),
            com.aura.launcher.control.ScreenAgent.TOOLS, 700, "launcher-screen")
        for (effort in listOf("low", "none", "minimal")) repeat(2) {
            val r = kotlinx.serialization.json.buildJsonObject { put("effort", kotlinx.serialization.json.JsonPrimitive(effort)) }
            runCatching { timed("screen/$effort", JsonObject(step + ("reasoning" to r) + ("text" to verbose))) }
                .onFailure { println("PROBE speed screen/$effort failed: ${it.message}") }
        }
    }
    /** Does a tiny request made while the person talks leave the cache warm for the real one? */
    @Test fun warmUp() {
        assumeTrue(key != null && url != null)
        val client = FoundryClient({ url!! }, { key })
        val app: AuraApp = ApplicationProvider.getApplicationContext()
        val tools = kotlinx.serialization.json.buildJsonArray { (PhoneTools.all(app) + ScreenTool(app)).forEach { add(it.definition) }; add(Assistant.WEB_SEARCH) }
        val cfg = AiConfig(url!!, true, model, model)
        val cacheKey = "probe-warm-" + System.currentTimeMillis()
        fun body(text: String, max: Int) = Foundry.body(cfg, Assistant.PROMPT, listOf(Foundry.userText(text)), tools, max, cacheKey, listOf("web_search_call.results"))
        val t0 = System.nanoTime()
        val warm = runCatching { runBlocking { client.respond(body("ping", 16)) } }
        println("PROBE warm took ${(System.nanoTime() - t0) / 1_000_000}ms usage=${warm.getOrNull()?.usage} err=${warm.exceptionOrNull()?.message}")
        Thread.sleep(500)
        val t1 = System.nanoTime()
        val real = runBlocking { client.respond(body("[quarta, 3 dez 2026, 18:00]\nquanto é 17 vezes 23?", 1600)) }
        println("PROBE warm→real took ${(System.nanoTime() - t1) / 1_000_000}ms usage=${real.usage} text=${real.text.take(40)}")
    }
    /** The app's own transcription call on a real recording (FOUNDRY_PROBE_AUDIO, an .ogg). */
    @Test fun transcribe() {
        val audio = System.getenv("FOUNDRY_PROBE_AUDIO")
        assumeTrue(key != null && url != null && audio != null)
        val usage = mutableListOf<Usage>()
        val client = FoundryClient({ url!! }, { key }, onUsage = { usage += it })
        val t0 = System.nanoTime()
        var first = 0L
        val text = runBlocking {
            client.transcribe(java.io.File(audio!!), "audio/ogg", "gpt-4o-mini-transcribe", prompt = "WhatsApp, Moovit, Nubank") {
                if (first == 0L) first = System.nanoTime()
            }
        }
        println("PROBE transcribe first ${(first - t0) / 1_000_000}ms total ${(System.nanoTime() - t0) / 1_000_000}ms usage=$usage → $text")
    }
    /** Follow-ups that need the exchange before: an action, a read screen, pictures from a search. */
    @Test fun followUps() {
        assumeTrue(key != null && url != null)
        val app: AuraApp = ApplicationProvider.getApplicationContext()
        val called = mutableListOf<String>()
        val tools = (PhoneTools.all(app) + ScreenTool(app) + ReadScreenTool()).map { real ->
            object : AssistTool {
                override val name = real.name
                override val definition = real.definition
                override val final = real.final
                override fun label(args: JsonObject, res: Resources) = real.name
                override suspend fun run(args: JsonObject, host: AssistHost): String {
                    called += "${real.name}$args"
                    return if (real.name == "read_screen") "ok: WhatsApp shows:\nMãe\nfilho, amanhã o almoço é às 13h na casa da vó, traz o bolo\n14:02" else "ok"
                }
            }
        }
        val host = object : AssistHost {
            override val context: Context get() = app
            override fun close() {}
        }
        for (chat in listOf(
            listOf("liga a lanterna", "agora desliga"),
            listOf("o que significa essa mensagem?", "responde ela dizendo que eu vou sim e levo o bolo"),
            listOf("me mostra fotos da torre eiffel", "qual a altura dela?", "abre a página da segunda foto"),
        )) {
            val memory = Conversation()
            for (said in chat) {
                called.clear()
                val a = Assistant(
                    app, CoroutineScope(Dispatchers.Unconfined),
                    foundry = { FoundryClient({ url!! }, { key }) },
                    config = { AiConfig(url!!, true, model, model) },
                    tools = { tools },
                    conversation = memory,
                )
                a.ask(said, host)
                val st = runBlocking { withTimeout(90_000) { a.state.first { it.working == null && it.turns.lastOrNull()?.done == true } } }
                val t = st.turns.last()
                println("PROBE follow «$said» → calls=$called images=${t.images.size} answer=${t.answer.take(140).replace("\n", " ")} error=${t.error}")
            }
        }
    }
}
