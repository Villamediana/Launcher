package com.aura.launcher.ai

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.StatFs
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.KeyEvent
import com.aura.launcher.R
import com.aura.launcher.assist.Attachments
import com.aura.launcher.assist.CameraEye
import com.aura.launcher.assist.ScreenGrab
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Date

/**
 * More of the phone for the assistant: reminders, events straight into the
 * calendar, volume and music, the phone's state, contacts, a text message,
 * the clipboard — and its eyes: the camera and the screen behind the card.
 */
object DeviceTools {

    fun all(): List<AssistTool> = listOf(
        Reminder, ReminderList, CalendarEvent, Volume, Media, PhoneStatus, ContactLookup, Sms, Copy, Look, Screen,
    )

    private fun str(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
    private fun int(d: String) = buildJsonObject { put("type", "integer"); put("description", d) }
    private fun bool(d: String) = buildJsonObject { put("type", "boolean"); put("description", d) }
    private fun enum(d: String, vararg v: String) = buildJsonObject {
        put("type", "string"); put("description", d); put("enum", JsonArray(v.map { JsonPrimitive(it) }))
    }
    private fun props(vararg p: Pair<String, JsonObject>) = JsonObject(p.toMap())
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    /** "2026-12-21T18:00" (the phone's time zone), with an offset, or a plain date. */
    fun parseWhen(s: String?): Long? {
        val t = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(t.replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDate.parse(t).atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
    }

    private fun clock(at: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))

    private const val WHEN = "Local date and time, ISO: 2026-12-21T18:00"

    private object Reminder : AssistTool {
        override val name = "reminder"
        override val final = true
        override val definition = Foundry.function(
            name, "Set a reminder: a notification on this phone at that time. Use for 'remind me…'. For a wake-up alarm use alarm.",
            props("text" to str("What to remind, short, in the person's language"), "at" to str(WHEN), "in_minutes" to int("Or: minutes from now")),
            listOf("text"),
        )
        override fun label(args: JsonObject, res: Resources) =
            res.getString(R.string.tool_reminder, (parseWhen(args.s("at")) ?: args.i("in_minutes")?.let { System.currentTimeMillis() + it * 60_000L })?.let(::clock) ?: "")
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val text = args.s("text") ?: return "error: text is required"
            val at = parseWhen(args.s("at")) ?: args.i("in_minutes")?.let { System.currentTimeMillis() + it * 60_000L }
                ?: return "error: give at or in_minutes"
            if (at < System.currentTimeMillis() - 60_000) return "error: that time has passed"
            val c = host.context.applicationContext
            val granted = android.os.Build.VERSION.SDK_INT < 33 || host.permit(Manifest.permission.POST_NOTIFICATIONS)
            val item = Reminders.add(c, text, at)
            val channel = if (android.os.Build.VERSION.SDK_INT >= 26) c.getSystemService(android.app.NotificationManager::class.java)?.getNotificationChannel(Reminders.CHANNEL) else null
            val blocked = !granted || !androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled() ||
                channel?.importance == android.app.NotificationManager.IMPORTANCE_NONE
            // Not "ok": the model then says it (an "ok" final action ends without a word).
            return when {
                blocked -> "warning: reminder #${item.id} saved for ${clock(at)}, but notifications are off for the launcher so it will not show — tell the person to turn them on"
                !Reminders.exactAllowed(c) -> "warning: reminder #${item.id} saved for ${clock(at)}, but exact alarms are off, so it may come some minutes late — tell the person (Settings › Apps › Launcher › Alarms & reminders)"
                else -> "ok: reminder #${item.id} at ${clock(at)}"
            }
        }
    }

    private object ReminderList : AssistTool {
        override val name = "reminders"
        override val definition = Foundry.function(
            name, "List the reminders still to come, or cancel one by its number.",
            props("cancel" to int("Number of the reminder to cancel (optional)")), emptyList(),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_reminders)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val c = host.context.applicationContext
            args.i("cancel")?.let { return if (Reminders.cancel(c, it)) "ok: cancelled #$it" else "error: no reminder #$it" }
            val all = Reminders.all(c).filter { it.at > System.currentTimeMillis() - 60_000 }
            return if (all.isEmpty()) "ok: none" else "ok:\n" + all.joinToString("\n") { "#${it.id} ${clock(it.at)}: ${it.text}" }
        }
    }

    private object CalendarEvent : AssistTool {
        override val name = "calendar_event"
        override val final = true
        override val definition = Foundry.function(
            name, "Add an event straight to the person's calendar.",
            props(
                "title" to str("Title"), "start" to str(WHEN), "end" to str("$WHEN (optional; default one hour later)"),
                "all_day" to bool("A whole-day event"), "location" to str("Where (optional)"), "notes" to str("Notes (optional)"),
            ),
            listOf("title", "start"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_event, args.s("title").orEmpty())
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val title = args.s("title") ?: return "error: title is required"
            val start = parseWhen(args.s("start")) ?: return "error: start is not a date"
            val allDay = args.b("all_day") == true
            val end = parseWhen(args.s("end")) ?: (start + if (allDay) 86_400_000L else 3_600_000L)
            // Without the grant the calendar app opens filled in; the person saves.
            suspend fun openFilled(): String {
                val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                    .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay).putExtra(CalendarContract.Events.TITLE, title)
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, args.s("location")).putExtra(CalendarContract.Events.DESCRIPTION, args.s("notes"))
                return withContext(Dispatchers.Main) {
                    runCatching { host.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); host.close(); "ok: the calendar opened filled in; the person saves it" }
                        .getOrElse { "error: no calendar app" }
                }
            }
            // Finding a calendar reads, adding an event writes: both, or the filled-in form.
            if (!host.permit(Manifest.permission.WRITE_CALENDAR) || !host.permit(Manifest.permission.READ_CALENDAR)) return openFilled()
            return runCatching { insert(host, title, start, end, allDay, args) }.getOrElse { if (it is SecurityException) openFilled() else throw it }
        }

        private suspend fun insert(host: AssistHost, title: String, start: Long, end: Long, allDay: Boolean, args: JsonObject): String {
            return withContext(Dispatchers.IO) {
                val r = host.context.contentResolver
                val calendar = r.query(
                    CalendarContract.Calendars.CONTENT_URI,
                    arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
                    "${CalendarContract.Calendars.VISIBLE}=1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}",
                    null, null,
                )?.use { c ->
                    var best: Long? = null
                    while (c.moveToNext()) { if (best == null || c.getInt(1) == 1) best = c.getLong(0); if (c.getInt(1) == 1) break }
                    best
                } ?: return@withContext "error: no calendar on this phone can take events"
                val utc = allDay
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendar)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DTSTART, if (utc) dayUtc(start) else start)
                    put(CalendarContract.Events.DTEND, if (utc) dayUtc(start) + 86_400_000L * maxOf(1, ((end - start + 86_399_999L) / 86_400_000L)) else end)
                    put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
                    put(CalendarContract.Events.EVENT_TIMEZONE, if (utc) "UTC" else ZoneId.systemDefault().id)
                    args.s("location")?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
                    args.s("notes")?.let { put(CalendarContract.Events.DESCRIPTION, it) }
                }
                val uri = runCatching { r.insert(CalendarContract.Events.CONTENT_URI, values) }.getOrNull()
                    ?: return@withContext "error: the calendar refused the event"
                "ok: event added (${clock(start)}, id ${uri.lastPathSegment})"
            }
        }

        private fun dayUtc(local: Long): Long {
            val d = java.time.Instant.ofEpochMilli(local).atZone(ZoneId.systemDefault()).toLocalDate()
            return d.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        }
    }

    private object Volume : AssistTool {
        override val name = "volume"
        override val final = true
        override val definition = Foundry.function(
            name, "Set the volume (0–100) of media, ringtone, alarm or calls, or switch the ringer to normal or vibrate.",
            props("stream" to enum("Which volume", "media", "ring", "alarm", "call"), "level" to int("0 to 100 (optional)"), "ringer" to enum("Ringer mode (optional)", "normal", "vibrate")),
            emptyList(),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_volume)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val am = host.context.getSystemService(AudioManager::class.java) ?: return "error: no audio"
            return runCatching {
                args.s("ringer")?.let { am.ringerMode = if (it == "vibrate") AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL }
                args.i("level")?.let { level ->
                    val stream = when (args.s("stream")) { "ring" -> AudioManager.STREAM_RING; "alarm" -> AudioManager.STREAM_ALARM; "call" -> AudioManager.STREAM_VOICE_CALL; else -> AudioManager.STREAM_MUSIC }
                    val max = am.getStreamMaxVolume(stream)
                    am.setStreamVolume(stream, (level.coerceIn(0, 100) * max + 50) / 100, AudioManager.FLAG_SHOW_UI)
                }
                "ok"
            }.getOrElse { "error: ${it.message} (do-not-disturb may block ringer changes)" }
        }
    }

    private object Media : AssistTool {
        override val name = "media"
        override val final = true
        override val definition = Foundry.function(
            name, "Control what is playing (music, podcast, video) in any app.",
            props("action" to enum("What to do", "play_pause", "play", "pause", "next", "previous")), listOf("action"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_media)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val am = host.context.getSystemService(AudioManager::class.java) ?: return "error: no audio"
            val key = when (args.s("action")) {
                "play" -> KeyEvent.KEYCODE_MEDIA_PLAY; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            return "ok"
        }
    }

    private object PhoneStatus : AssistTool {
        override val name = "phone_status"
        override val definition = Foundry.function(name, "The phone's state: battery, charging, network, free storage, ringer, volumes.", props(), emptyList())
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_status)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val c = host.context
            val bm = c.getSystemService(BatteryManager::class.java)
            val battery = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm?.isCharging == true
            val cm = c.getSystemService(ConnectivityManager::class.java)
            val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
            val net = when {
                caps == null -> "offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                else -> "online"
            }
            val free = runCatching { StatFs(c.filesDir.absolutePath).availableBytes / 1_000_000_000.0 }.getOrNull()
            val am = c.getSystemService(AudioManager::class.java)
            val ringer = when (am?.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal" }
            fun pct(s: Int) = am?.let { (it.getStreamVolume(s) * 100) / maxOf(1, it.getStreamMaxVolume(s)) }
            return "ok: battery ${battery ?: "?"}%${if (charging) " (charging)" else ""}; network $net; free storage ${free?.let { "%.1f GB".format(it) } ?: "?"}; ringer $ringer; volume media ${pct(AudioManager.STREAM_MUSIC)}%, ring ${pct(AudioManager.STREAM_RING)}%, alarm ${pct(AudioManager.STREAM_ALARM)}%"
        }
    }

    private object ContactLookup : AssistTool {
        override val name = "contact_lookup"
        override val definition = Foundry.function(
            name, "Find someone in the phone's contacts: their numbers and e-mails.",
            props("name" to str("The name, or part of it")), listOf("name"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_contact, args.s("name").orEmpty())
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val q = args.s("name") ?: return "error: name is required"
            if (!host.permit(Manifest.permission.READ_CONTACTS)) return "error: no permission to read contacts"
            return withContext(Dispatchers.IO) {
                val r = host.context.contentResolver
                val found = LinkedHashMap<String, MutableSet<String>>()
                r.query(
                    ContactsContract.Data.CONTENT_URI,
                    arrayOf(ContactsContract.Data.DISPLAY_NAME, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1),
                    "${ContactsContract.Data.DISPLAY_NAME} LIKE ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?)",
                    arrayOf("%$q%", ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE),
                    ContactsContract.Data.DISPLAY_NAME,
                )?.use { c ->
                    while (c.moveToNext() && found.size <= 8) {
                        val name = c.getString(0) ?: continue
                        val value = c.getString(2) ?: continue
                        found.getOrPut(name) { LinkedHashSet() } += value
                    }
                }
                if (found.isEmpty()) "ok: nobody named \"$q\" in the contacts"
                else "ok:\n" + found.entries.take(8).joinToString("\n") { (n, v) -> "- $n: ${v.joinToString(", ")}" }
            }
        }
    }

    private object Sms : AssistTool {
        override val name = "sms"
        override val final = true
        override val definition = Foundry.function(
            name, "Open a text message (SMS) to a number with the words already written; the person taps send.",
            props("number" to str("Phone number"), "text" to str("The message")), listOf("number", "text"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_sms, args.s("number").orEmpty())
        override suspend fun run(args: JsonObject, host: AssistHost): String = withContext(Dispatchers.Main) {
            val number = args.s("number") ?: return@withContext "error: number is required"
            runCatching {
                host.context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).putExtra("sms_body", args.s("text").orEmpty()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                host.close()
                "ok"
            }.getOrElse { "error: no SMS app" }
        }
    }

    private object Copy : AssistTool {
        override val name = "copy"
        override val final = true
        override val definition = Foundry.function(name, "Copy text to the clipboard, to paste anywhere.", props("text" to str("What to copy")), listOf("text"))
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_copy)
        override suspend fun run(args: JsonObject, host: AssistHost): String = withContext(Dispatchers.Main) {
            val cm = host.context.getSystemService(ClipboardManager::class.java) ?: return@withContext "error: no clipboard"
            cm.setPrimaryClip(ClipData.newPlainText("assistente", args.s("text").orEmpty()))
            "ok"
        }
    }

    private object Look : AssistTool {
        override val name = "look"
        override val definition = Foundry.function(
            name, "See through the phone's camera right now: the back one (what is in front of the person), the front one (the person), or both. The photo comes back for you to look at.",
            props("camera" to enum("Which camera", "back", "front", "both")), listOf("camera"),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_look)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val owner = host.cameraOwner ?: return "error: the assistant is closed; the camera only works with it open"
            if (!host.permit(Manifest.permission.CAMERA)) return "error: no camera permission"
            val which = when (args.s("camera")) { "front" -> listOf(true); "both" -> listOf(false, true); else -> listOf(false) }
            val shots = which.mapNotNull { front ->
                runCatching { withContext(Dispatchers.Main) { CameraEye.shoot(host.context, owner, front) } }.getOrNull()
                    ?.let { Attachments.fromBitmap(if (front) "front camera" else "back camera", it) }
            }
            if (shots.isEmpty()) return "error: the camera did not answer"
            host.show(shots.map { WebImage(it.thumb!!, it.thumb, "", it.name) })
            host.see(shots)
            return "ok: ${shots.joinToString(" and ") { it.name }} photo attached below"
        }
    }

    private object Screen : AssistTool {
        override val name = "look_at_screen"
        override val definition = Foundry.function(
            name, "See the screen the person was on when they opened you (the app behind the card): its picture and its text. Use when they say 'this', 'here', 'on the screen', or the question is about what they are looking at.",
            props(), emptyList(),
        )
        override fun label(args: JsonObject, res: Resources) = res.getString(R.string.tool_screen)
        override suspend fun run(args: JsonObject, host: AssistHost): String {
            val (picture, words) = ScreenGrab.latest()
            if (picture == null && words == null && ScreenGrab.wasAsked) return "error: the phone did not hand over the screen this time; they can attach a screenshot with the clip button"
            if (picture == null && words == null) return "error: the screen was not shared. To turn it on: Settings › Apps › Default apps › Digital assistant — pick Launcher again, then turn on 'Use screenshot' (and 'Use text from screen'). Until then they can attach a screenshot with the clip button."
            picture?.let { b -> Attachments.fromBitmap("screen", b).let { host.see(listOf(it)) } }
            return "ok: " + (if (picture != null) "screenshot attached below" else "no picture") + (words?.let { "\nText on the screen:\n$it" } ?: "")
        }
    }
}
