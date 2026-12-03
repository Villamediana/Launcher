package com.aura.launcher.ai

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.text.DateFormat
import java.util.Date

/**
 * The phone's own abilities, as functions for the assistant: apps, the torch,
 * the camera, timers and alarms, directions, a text into another app, a few
 * settings panels, the agenda and the weather the launcher already has.
 *
 * Everything goes through Android's public intents; nothing here reads or
 * drives another app's screen.
 */
object PhoneTools {

    fun all(app: AuraApp): List<AssistTool> = listOf(
        OpenApp(app), FindApps(app), Flashlight, Camera, Timer, Alarm, Directions, Dial, SendText(app),
        OpenLink, SettingsPanel, Agenda(app), WeatherNow(app),
    )

    // -------------------------------------------------------------- helpers --

    private fun str(description: String) = buildJsonObject { put("type", "string"); put("description", description) }
    private fun int(description: String) = buildJsonObject { put("type", "integer"); put("description", description) }
    private fun bool(description: String) = buildJsonObject { put("type", "boolean"); put("description", description) }
    private fun enum(description: String, vararg values: String) = buildJsonObject {
        put("type", "string"); put("description", description)
        put("enum", JsonArray(values.map { JsonPrimitive(it) }))
    }
    private fun props(vararg p: Pair<String, JsonObject>) = JsonObject(p.toMap())

    private fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.i(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
    private fun JsonObject.b(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    /** Starts [intent] from the assistant's window, then lets it close. */
    private suspend fun launch(host: AssistHost, intent: Intent, closes: Boolean = true): String = withContext(Dispatchers.Main) {
        runCatching {
            host.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (closes) host.close()
            "ok"
        }.getOrElse { "error: nothing on this phone handles that (${it.javaClass.simpleName})" }
    }

    // ---------------------------------------------------------------- tools --

    private class OpenApp(private val app: AuraApp) : AssistTool {
        override val name = "open_app"
        override val final = true
        override val definition = Foundry.function(
            name, "Open an installed app by its name (fuzzy: 'zap' finds WhatsApp). Only for opening it: " +
                "when the person also wants something done inside the app (search, play, write), use control_screen instead.",
            props("name" to str("The app's name as the person said it")), listOf("name"),
        )
        override fun label(args: JsonObject, res: Resources) =
            res.getString(R.string.tool_open_app, resolve(args.s("name").orEmpty())?.displayLabel ?: args.s("name").orEmpty())

        private fun resolve(name: String) = app.semanticIndex.value.resolve(name, minScore = 0.6f)

        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val name = args.s("name") ?: return "error: no name"
            val entry = resolve(name) ?: return "error: no app called \"$name\". Closest: " +
                app.semanticIndex.value.search(name, 4).joinToString { it.entry.displayLabel }
            return withContext(Dispatchers.Main) {
                if (app.appRepository.launch(entry)) { host.close(); "ok: opened ${entry.displayLabel}" }
                else "error: ${entry.displayLabel} did not open"
            }
        }
    }

    private class FindApps(private val app: AuraApp) : AssistTool {
        override val name = "find_apps"
        override val definition = Foundry.function(
            name, "List installed apps matching a name or a kind of app (\"music\", \"bank\", \"maps\"). Use only when unsure which app the person means.",
            props("query" to str("Name or kind")), listOf("query"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_find_apps)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val found = app.semanticIndex.value.search(args.s("query").orEmpty(), 12).filter { it.score >= 0.4f }
            return if (found.isEmpty()) "ok: none" else "ok: " + found.joinToString { it.entry.displayLabel }
        }
    }

    private object Flashlight : AssistTool {
        override val name = "flashlight"
        override val final = true
        override val definition = Foundry.function(
            name, "Turn the flashlight on or off.", props("on" to bool("true to turn on")), listOf("on"),
        )
        override fun label(args: JsonObject, res: Resources) =
            res.getString(if (args.b("on") != false) R.string.tool_torch_on else R.string.tool_torch_off)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val manager = host.context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return "error: no camera"
            return runCatching {
                val id = manager.cameraIdList.firstOrNull {
                    manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                } ?: return "error: no flash"
                manager.setTorchMode(id, args.b("on") != false)
                "ok"
            }.getOrElse { "error: ${it.message}" }
        }
    }

    private object Camera : AssistTool {
        override val name = "camera"
        override val final = true
        override val definition = Foundry.function(
            name, "Open the camera.", props("mode" to enum("What to shoot", "photo", "video", "selfie")), listOf("mode"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_camera)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val mode = args.s("mode") ?: "photo"
            val intent = Intent(if (mode == "video") MediaStore.INTENT_ACTION_VIDEO_CAMERA else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            if (mode == "selfie") {
                // Not standard, but read by most camera apps.
                intent.putExtra("android.intent.extras.CAMERA_FACING", 1)
                    .putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                    .putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
            }
            return launch(host, intent)
        }
    }

    private object Timer : AssistTool {
        override val name = "timer"
        override val final = true
        override val definition = Foundry.function(
            name, "Start a countdown timer in the clock app.",
            props("seconds" to int("Length in seconds"), "label" to str("Optional name")), listOf("seconds"),
        )
        override fun label(args: JsonObject, res: Resources): String {
            val s = args.i("seconds") ?: 0
            return res.getString(R.string.tool_timer, if (s >= 60) "${s / 60} min" + (if (s % 60 > 0) " ${s % 60} s" else "") else "$s s")
        }
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val seconds = args.i("seconds")?.takeIf { it in 1..86_400 } ?: return "error: seconds out of range"
            val intent = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            args.s("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            return launch(host, intent, closes = false)
        }
    }

    private object Alarm : AssistTool {
        override val name = "alarm"
        override val final = true
        override val definition = Foundry.function(
            name, "Set an alarm in the clock app.",
            props("hour" to int("0-23"), "minute" to int("0-59"), "label" to str("Optional name")), listOf("hour", "minute"),
        )
        override fun label(args: JsonObject, res: Resources) =
            res.getString(R.string.tool_alarm, String.format(java.util.Locale.ROOT, "%02d:%02d", args.i("hour") ?: 0, args.i("minute") ?: 0))
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val hour = args.i("hour")?.takeIf { it in 0..23 } ?: return "error: hour"
            val minute = args.i("minute")?.takeIf { it in 0..59 } ?: 0
            val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            args.s("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            return launch(host, intent, closes = false)
        }
    }

    private object Directions : AssistTool {
        override val name = "directions"
        override val final = true
        override val definition = Foundry.function(
            name, "Open the maps app with directions to a place.",
            props("destination" to str("Address or place name"), "mode" to enum("How to go", "driving", "walking", "transit", "bicycling")),
            listOf("destination"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_directions, args.s("destination").orEmpty())
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val destination = args.s("destination") ?: return "error: no destination"
            val uri = Uri.parse("https://www.google.com/maps/dir/?api=1")
                .buildUpon()
                .appendQueryParameter("destination", destination)
                .appendQueryParameter("travelmode", args.s("mode") ?: "driving")
                .build()
            return launch(host, Intent(Intent.ACTION_VIEW, uri))
        }
    }

    private object Dial : AssistTool {
        override val name = "dial"
        override val final = true
        override val definition = Foundry.function(
            name, "Open the phone dialer with a number filled in (the person presses call).",
            props("number" to str("Phone number")), listOf("number"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_dial, args.s("number").orEmpty())
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val number = args.s("number")?.filter { it.isDigit() || it == '+' } ?: return "error: no number"
            return launch(host, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
        }
    }

    private class SendText(private val app: AuraApp) : AssistTool {
        override val name = "send_text"
        override val final = true
        override val definition = Foundry.function(
            name, "Hand a text to a messaging app's share screen (WhatsApp, Telegram, e-mail…) so the person picks the chat and sends. " +
                "When the person names who should get it, prefer control_screen, which sends it to that chat.",
            props("app" to str("App name"), "text" to str("The text")), listOf("app", "text"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_send_text, args.s("app").orEmpty())
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val entry = app.semanticIndex.value.resolve(args.s("app").orEmpty(), minScore = 0.6f)
                ?: return "error: no app called \"${args.s("app")}\""
            val intent = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .setPackage(entry.packageName)
                .putExtra(Intent.EXTRA_TEXT, args.s("text").orEmpty())
            return launch(host, intent)
        }
    }

    private object OpenLink : AssistTool {
        override val name = "open_link"
        override val final = true
        override val definition = Foundry.function(
            name, "Open a web page in the browser.", props("url" to str("Full URL")), listOf("url"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_open_link)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val url = args.s("url") ?: return "error: no url"
            return launch(host, Intent(Intent.ACTION_VIEW, Uri.parse(if (url.contains("://")) url else "https://$url")))
        }
    }

    private object SettingsPanel : AssistTool {
        override val name = "settings_panel"
        override val final = true
        override val definition = Foundry.function(
            name, "Open a quick settings panel or page so the person can change it.",
            props("which" to enum("Which one", "wifi", "internet", "bluetooth", "volume", "display", "battery", "location", "airplane", "nfc", "do_not_disturb")),
            listOf("which"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_settings)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val panel = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            val action = when (args.s("which")) {
                "wifi" -> if (panel) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
                "internet" -> if (panel) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS
                "volume" -> if (panel) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
                "nfc" -> if (panel) Settings.Panel.ACTION_NFC else Settings.ACTION_NFC_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display" -> Settings.ACTION_DISPLAY_SETTINGS
                "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                "do_not_disturb" -> Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            return launch(host, Intent(action))
        }
    }

    private class Agenda(private val app: AuraApp) : AssistTool {
        override val name = "agenda"
        override val definition = Foundry.function(
            name, "Read the person's upcoming calendar events.",
            props("days" to int("How many days ahead, 1 = today only")), listOf("days"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_agenda)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val days = (args.i("days") ?: 1).coerceIn(1, 14)
            val events = runCatching { app.calendar.upcoming(limit = 15, withinDays = days) }.getOrElse {
                return "error: no calendar permission"
            }
            if (events.isEmpty()) return "ok: nothing in the next $days day(s)"
            val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            return "ok:\n" + events.joinToString("\n") { e ->
                "- ${e.title}: ${if (e.allDay) "all day " + DateFormat.getDateInstance().format(Date(e.startMillis)) else format.format(Date(e.startMillis))}" +
                    (e.location?.takeIf { it.isNotBlank() }?.let { " @ $it" } ?: "")
            }
        }
    }

    private class WeatherNow(private val app: AuraApp) : AssistTool {
        override val name = "weather_here"
        override val definition = Foundry.function(
            name, "Current weather and the next hours where the person is (cheaper than a web search).",
            JsonObject(emptyMap()), emptyList(),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_weather)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val now = app.weather.current() ?: return "error: no location or no network"
            val next = app.weather.forecast()?.hourly.orEmpty().take(8)
            val hours = next.joinToString { p ->
                java.time.Instant.ofEpochMilli(p.atMillis).atZone(java.time.ZoneId.systemDefault()).hour.toString() + "h ${p.celsius}°C code ${p.code}"
            }
            return "ok: now ${now.celsius}°C, WMO code ${now.code}, wind ${now.windKmh.toInt()} km/h, rain ${now.precipitationMm} mm. Next hours: $hours"
        }
    }
}
