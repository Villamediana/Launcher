package com.aura.launcher.ai

import android.content.res.Resources
import android.widget.Toast
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.control.ScreenAgent
import com.aura.launcher.control.ScreenService
import com.aura.launcher.control.ScreenSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Hands a task to the screen agent: the card closes and the agent works on the real screen. */
class ScreenTool(private val app: AuraApp) : AssistTool {
    override val name = "control_screen"
    override val final = true
    override val definition = Foundry.function(
        name,
        "Do something inside apps by operating the screen like a person (tap, type, scroll): " +
            "open an app and search or play something in it, send a WhatsApp message to someone, find a setting deep in an app, fill a form. " +
            "Use only when your other functions cannot do it. Give the whole task in the person's words.",
        JsonObject(mapOf(
            "task" to buildJsonObject { put("type", "string"); put("description", "The full task") },
            "app" to buildJsonObject { put("type", "string"); put("description", "The app the task happens in, when it is clear (WhatsApp, YouTube…); it is opened straight away") },
        )),
        listOf("task"),
    )

    override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_screen)

    override suspend fun run(args: JsonObject, host: AssistHost): String {
        val task = (args["task"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return "error: no task"
        val startIn = (args["app"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val context = host.context
        if (!ScreenSwitch.isOn && !ScreenSwitch.canToggle(context)) {
            // Off, and only the person can switch it on: take them to the
            // switch and start the moment it is on.
            ScreenAgent.startWhenOn(task, startIn)
            val hint = context.getString(R.string.screen_turn_on_toast)
            withContext(Dispatchers.Main) {
                ScreenSwitch.openSettings(app)
                Toast.makeText(app, hint, Toast.LENGTH_LONG).show()
                host.close()
            }
            return "ok: screen control was off; its switch is open and the task starts once it is on"
        }
        withContext(Dispatchers.Main) { host.close() }
        ScreenAgent.start(app, task, startIn)
        return "ok: started"
    }
}

/** Reads the app behind the card, when the person points at it ("summarize this"). */
class ReadScreenTool : AssistTool {
    override val name = "read_screen"
    override val definition = Foundry.function(
        name,
        "Read the text of the app the person is looking at, behind this card. Call it when they refer to what is on their screen: " +
            "\"this\", \"this message\", \"summarize this\", \"what does it say\", \"translate this\", \"reply to this\". " +
            "Needs screen control switched on.",
        JsonObject(emptyMap()),
        emptyList(),
    )

    override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_read_screen)

    override suspend fun run(args: JsonObject, host: AssistHost): String {
        val service = ScreenService.instance
            ?: return "error: screen control is off, so the screen cannot be read. Tell the person to switch it on in Settings › Assistant."
        return when (val seen = withContext(Dispatchers.IO) { service.readBehind() }) {
            is ScreenService.Behind.Text -> "ok: ${seen.app} shows:\n${seen.text}"
            ScreenService.Behind.Protected -> "error: that is a bank or payment app, which is never read"
            ScreenService.Behind.Nothing -> "error: nothing readable on screen"
        }
    }
}
