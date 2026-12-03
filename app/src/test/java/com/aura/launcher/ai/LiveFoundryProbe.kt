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
        val tools = PhoneTools.all(app).map { real ->
            object : AssistTool {
                override val name = real.name
                override val definition = real.definition
                override val final = real.final
                override fun label(args: JsonObject, res: Resources) = real.name
                override suspend fun run(args: JsonObject, host: AssistHost): String {
                    called += "${real.name}$args"
                    return if (real.name == "agenda") "ok:\n- Dentista: 15:00" else "ok"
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
        )) {
            called.clear()
            val a = Assistant(
                app, CoroutineScope(Dispatchers.Unconfined),
                foundry = { FoundryClient({ url!! }, { key }, onUsage = { usage += it }) },
                config = { AiConfig(url!!, true, model, model) },
                tools = { tools },
            )
            a.ask(said, host)
            val s = runBlocking { withTimeout(60_000) { a.state.first { it.working == null && it.turns.lastOrNull()?.done == true } } }
            val t = s.turns.last()
            println("PROBE «$said» → calls=$called answer=${t.answer.take(120).replace("\n", " ")} error=${t.error}")
        }
        println("PROBE usage=" + usage.joinToString { "in ${it.input}/cached ${it.cached}/write ${it.cacheWrite}/out ${it.output}" })
    }
}
