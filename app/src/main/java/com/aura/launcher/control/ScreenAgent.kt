package com.aura.launcher.control

import android.accessibilityservice.AccessibilityService
import android.util.Log
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ai.Foundry
import com.aura.launcher.ai.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The screen agent: look, decide, act, until the task is done.
 *
 * Each step is one stateless request — the fixed instructions and tools
 * first (cached), then the task, a short log of what was done and the screen
 * as a numbered list. Requests do not grow with the steps, so a long task
 * costs about the same per step as a short one. A picture of the screen is
 * sent only when the model asks to look.
 */
object ScreenAgent {

    @Volatile
    var running: Boolean = false
        private set

    private var job: Job? = null
    private var offLater: Job? = null

    private const val MAX_STEPS = 30
    private const val MAX_REPEATS = 3
    private const val OFF_AFTER_MS = 60_000L

    fun stop() {
        job?.cancel()
    }

    /** A task asked for while the service was off, waiting for the person to switch it on. */
    private data class Pending(val task: String, val startIn: String?, val at: Long)
    private var pending: Pending? = null
    private const val PENDING_MS = 3 * 60_000L

    /** Keeps the task until the service is switched on by hand (see [onServiceReady]). */
    fun startWhenOn(task: String, startIn: String? = null) {
        pending = Pending(task, startIn, System.currentTimeMillis())
    }

    /** The service just connected: a task that was waiting for it starts now. */
    internal fun onServiceReady(app: AuraApp) {
        val p = pending ?: return
        pending = null
        if (System.currentTimeMillis() - p.at > PENDING_MS) return
        app.scope.launch {
            // Android's "allow full control?" dialog is still closing.
            delay(1_200)
            start(app, p.task, p.startIn)
        }
    }

    /**
     * Starts a task; the assistant's window has already stepped aside.
     * [startIn] is the app the task happens in, when the assistant knew it:
     * opened straight away, without a step of the model to decide that.
     */
    fun start(app: AuraApp, task: String, startIn: String? = null) {
        val previous = job
        offLater?.cancel()
        running = true
        job = app.scope.launch {
            // The task before this one (if any) cleans up first, so its
            // ending cannot hide this one's pill or switch the service off.
            previous?.cancelAndJoin()
            running = true
            val res = app.resources
            var service: ScreenService? = null
            try {
                if (!ScreenSwitch.turnOn(app) && !ScreenSwitch.isOn) return@launch
                service = ScreenService.instance ?: return@launch
                service.overlay?.onStop = { stop() }
                service.overlay?.show(res.getString(R.string.agent_starting))
                service.watchClosely(true)
                val message = loop(app, service, task, startIn)
                service.overlay?.show("✓ " + message.ifBlank { res.getString(R.string.agent_done) })
                delay(3_500)
            } catch (e: CancellationException) {
                service?.overlay?.show(res.getString(R.string.agent_stopped))
                withContext(NonCancellable) { delay(1_200) }
            } catch (e: Exception) {
                Log.w(TAG, "Task failed", e)
                service?.overlay?.show(res.getString(R.string.agent_failed, e.message ?: ""))
                withContext(NonCancellable) { delay(4_000) }
            } finally {
                service?.watchClosely(false)
                service?.overlay?.hide()
                if (job == coroutineContext[Job]) {
                    running = false
                    offLater = app.scope.launch {
                        delay(OFF_AFTER_MS)
                        if (!running) ScreenSwitch.turnOff(app)
                    }
                }
            }
        }
    }

    private suspend fun loop(app: AuraApp, service: ScreenService, task: String, startIn: String?): String {
        val res = app.resources
        val config = app.ai.config.value
        val log = ArrayList<String>()
        if (startIn != null) {
            service.overlay?.show(res.getString(R.string.agent_open, startIn))
            val opened = openApp(app, startIn)
            log += "0. open_app name=$startIn → $opened"
            if (opened.startsWith("ok")) service.settle(min = 500, max = 2_500)
        }
        var look = false
        var last: String? = null
        var repeats = 0
        for (step in 1..MAX_STEPS) {
            val screen = withContext(Dispatchers.IO) { service.read() }
            val picture = if (look && !screen.protected) service.screenshot() else null
            look = false
            val body = Foundry.body(
                config = config,
                prefix = PROMPT,
                input = listOf(turn(task, log, screen, step, picture)),
                tools = TOOLS,
                maxOutput = 700,
                cacheKey = "launcher-screen",
            )
            val reply = app.foundry.respond(body)
            val calls = reply.calls
            if (calls.isEmpty()) return reply.text.trim()
            for (call in calls) {
                val name = call.str("name").orEmpty()
                val args = runCatching { Json.parseToJsonElement(call.str("arguments") ?: "{}").jsonObject }.getOrDefault(JsonObject(emptyMap()))
                if (name == "done") return args.s("message").orEmpty()
                if (name == "look") { look = true; log += "$step. look"; continue }
                val signature = if (name in setOf("scroll", "wait", "back")) null else name + args
                repeats = if (signature != null && signature == last) repeats + 1 else 1
                last = signature
                if (repeats > MAX_REPEATS) return res.getString(R.string.agent_stuck)
                service.overlay?.show(describe(name, args, screen, res))
                val result = act(app, service, screen, name, args)
                log += "$step. $name ${shortArgs(args)} → $result"
                if (name == "open_app") service.settle(min = 500, max = 2_500)
                else if (name != "wait") service.settle()
            }
        }
        return res.getString(R.string.agent_too_long)
    }

    private fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.i(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
    private fun JsonObject.b(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

    private fun shortArgs(args: JsonObject) = args.entries.joinToString(" ") { (k, v) ->
        "$k=" + ((v as? JsonPrimitive)?.contentOrNull ?: v.toString()).take(40)
    }

    private fun element(screen: Screen, args: JsonObject) = args.i("id")?.let { id -> screen.elements.firstOrNull { it.id == id } }

    private suspend fun act(app: AuraApp, service: ScreenService, screen: Screen, name: String, args: JsonObject): String {
        if (screen.protected && name in setOf("tap", "long_press", "type_text", "scroll")) return "error: protected app, cannot act here"
        return when (name) {
            "tap", "long_press" -> {
                val e = element(screen, args) ?: return "error: no element ${args.i("id")}"
                if (service.click(e, long = name == "long_press")) "ok" else "error: could not tap"
            }
            "type_text" -> {
                val e = element(screen, args) ?: return "error: no element ${args.i("id")}"
                if (service.type(e, args.s("text").orEmpty(), args.b("submit"))) "ok" else "error: not a text field"
            }
            "scroll" -> {
                val forward = args.s("direction") != "up"
                if (service.scroll(element(screen, args), forward, screen.width, screen.height)) "ok" else "error: could not scroll"
            }
            "back" -> if (service.global(AccessibilityService.GLOBAL_ACTION_BACK)) "ok" else "error"
            "home" -> if (service.global(AccessibilityService.GLOBAL_ACTION_HOME)) "ok" else "error"
            "open_app" -> openApp(app, args.s("name").orEmpty())
            "wait" -> { delay(((args.i("seconds") ?: 1).coerceIn(1, 8)) * 1000L); "ok" }
            else -> "error: unknown action $name"
        }
    }

    private suspend fun openApp(app: AuraApp, name: String): String = withContext(Dispatchers.Main) {
        val entry = app.semanticIndex.value.resolve(name, minScore = 0.6f)
            ?: return@withContext "error: no app called \"$name\""
        if (Protected.isProtected(app, entry.packageName)) return@withContext "error: protected app"
        if (app.appRepository.launch(entry)) "ok: opened ${entry.displayLabel}" else "error: did not open"
    }

    private fun describe(name: String, args: JsonObject, screen: Screen, res: android.content.res.Resources): String {
        val target = element(screen, args)?.label?.take(40)?.takeIf { it.isNotBlank() }
        return when (name) {
            "tap" -> res.getString(R.string.agent_tap, target ?: "…")
            "long_press" -> res.getString(R.string.agent_tap, target ?: "…")
            "type_text" -> res.getString(R.string.agent_type, args.s("text").orEmpty().take(40))
            "scroll" -> res.getString(R.string.agent_scroll)
            "back" -> res.getString(R.string.agent_back)
            "home" -> res.getString(R.string.agent_home)
            "open_app" -> res.getString(R.string.agent_open, args.s("name").orEmpty())
            "wait" -> res.getString(R.string.agent_wait)
            else -> name
        }
    }

    internal fun turn(task: String, log: List<String>, screen: Screen, step: Int, picture: String?): JsonObject {
        val text = buildString {
            append("Task: ").append(task).append("\n\n")
            if (log.isNotEmpty()) append("Done so far:\n").append(log.takeLast(14).joinToString("\n")).append("\n\n")
            append("Step ").append(step).append(" of ").append(MAX_STEPS).append(". Screen now — ")
            append(screen.app).append(" (").append(screen.packageName).append(")\n")
            when {
                screen.protected -> append("This is a protected app (bank or payments): you cannot read or act on it. Leave it or finish.")
                screen.elements.isEmpty() -> append("(nothing readable on screen; try look, wait or back)")
                else -> append(UiTree.format(screen.elements))
            }
        }
        return buildJsonObject {
            put("type", "message")
            put("role", "user")
            put("content", buildJsonArray {
                add(buildJsonObject { put("type", "input_text"); put("text", text) })
                if (picture != null) add(buildJsonObject {
                    put("type", "input_image")
                    put("image_url", "data:image/jpeg;base64,$picture")
                    put("detail", "low")
                })
            })
        }
    }

    private fun str(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
    private fun int(d: String) = buildJsonObject { put("type", "integer"); put("description", d) }

    val TOOLS: JsonArray = buildJsonArray {
        add(Foundry.function("tap", "Tap an element by its number.", JsonObject(mapOf("id" to int("Element number"))), listOf("id")))
        add(Foundry.function("long_press", "Long-press an element by its number.", JsonObject(mapOf("id" to int("Element number"))), listOf("id")))
        add(Foundry.function(
            "type_text", "Replace the text of a field with this text. submit=true presses the keyboard's enter/search/send key afterwards.",
            JsonObject(mapOf("id" to int("Field number"), "text" to str("Text to type"), "submit" to buildJsonObject { put("type", "boolean") })),
            listOf("id", "text"),
        ))
        add(Foundry.function(
            "scroll", "Scroll a list (or the whole screen when no id) to see more.",
            JsonObject(mapOf("direction" to buildJsonObject {
                put("type", "string"); put("enum", JsonArray(listOf(JsonPrimitive("down"), JsonPrimitive("up"))))
            }, "id" to int("Optional list number"))),
            listOf("direction"),
        ))
        add(Foundry.function("back", "Press the system back button.", JsonObject(emptyMap()), emptyList()))
        add(Foundry.function("home", "Go to the home screen.", JsonObject(emptyMap()), emptyList()))
        add(Foundry.function("open_app", "Open an app by name. Faster than looking for its icon.", JsonObject(mapOf("name" to str("App name"))), listOf("name")))
        add(Foundry.function("wait", "Wait for something to load.", JsonObject(mapOf("seconds" to int("1-8"))), listOf("seconds")))
        add(Foundry.function("look", "See a picture of the screen next step, when the list is not enough (pictures, maps, canvases).", JsonObject(emptyMap()), emptyList()))
        add(Foundry.function("done", "Finish: the task is done, impossible, or needs the person.", JsonObject(mapOf("message" to str("One short sentence for the person, in their language"))), listOf("message")))
    }

    /** Fixed, and first in every request: what the prompt cache keeps. */
    val PROMPT = """
You operate the person's Android phone to do the task they gave, step by step, like a careful person would. Each step you get the task, what was done so far, and the current screen as a numbered list of elements (role, text, state). Answer only with function calls.

How to work:
- Use only the numbers from the current screen; they change every step.
- To reach an app, use open_app instead of hunting for its icon.
- To write, use type_text on the field's number (it replaces the field's text). Use submit=true to search or send from the keyboard.
- You may chain two or three calls in one step when they belong to the same screen (type, then tap send). Otherwise one call per step, then look at the new screen.
- If something is not in the list, scroll. If the screen did not change after an action, try another way; never repeat the same action more than twice.
- Use look only when the list is not enough to decide (pictures, maps, an empty list).
- Pop-ups, permission prompts and cookie banners: close or accept the harmless option and continue.

Limits — stop with done and say what is ready when the next step would:
- pay, buy, transfer money, sign up or subscribe;
- delete something, or send something to someone the person did not name;
- type a password or a code from a message.
Sending a message the person asked to send, to the person they named, is fine.
Protected apps (banks, payments) cannot be read; leave them or finish.

Finish with done(message): one short sentence in the language the task was written in, saying what was done or what is missing.
""".trim()

    private const val TAG = "ScreenAgent"
}
