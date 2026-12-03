package com.aura.launcher.ai

import android.content.res.Resources
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.control.ScreenAgent
import com.aura.launcher.control.ScreenSwitch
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
        JsonObject(mapOf("task" to buildJsonObject { put("type", "string"); put("description", "The full task") })),
        listOf("task"),
    )

    override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_screen)

    override suspend fun run(args: JsonObject, host: AssistHost): String {
        val task = (args["task"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return "error: no task"
        val context = host.context
        if (!ScreenSwitch.isOn && !ScreenSwitch.canToggle(context)) {
            return "error: screen control is not set up. Tell the person: Settings › Assistant › Screen control."
        }
        host.close()
        ScreenAgent.start(app, task)
        return "ok: started"
    }
}
