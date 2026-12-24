package com.aura.launcher.ai.follow

import android.Manifest
import android.content.res.Resources
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.aura.launcher.R
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.AssistTool
import com.aura.launcher.ai.DeviceTools
import com.aura.launcher.ai.Foundry
import com.aura.launcher.ai.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Following things, in the assistant's hands: starting, changing and dropping
 * them in a conversation, and, when it is looking at one alone ([reporting]),
 * saying what came of it. The same function both ways, so every request the
 * assistant makes shares the same cached beginning.
 */
class FollowTool(
    private val follows: () -> Follows,
    private val reporting: Follow? = null,
    private val report: (Report) -> Unit = {},
) : AssistTool {

    override val name = "follow"
    /** Reported: there is nobody to say anything else to. */
    override val final = reporting != null
    override val staysOnPhone = true

    override val definition: JsonObject = Foundry.function(
        name, DESCRIPTION,
        JsonObject(mapOf(
            "action" to text("start | change | stop | list | report"),
            "id" to number("Its number (change, stop)"),
            "title" to text("Two to five words in the person's language: \"Pedido da Amazon\""),
            "task" to text("Everything you will need to do it later without this conversation: where to look (site, address, order, account), what matters, when to tell the person and when to keep quiet, when it is over"),
            "every_minutes" to number("Look again this often (15 or more)"),
            "times" to text("Or at these times of day: \"08:00, 18:30\""),
            "days" to text("Only on these days, with times: \"mon, wed\""),
            "next" to text("When to look next, ISO local time: 2026-12-21T18:00. Alone, without every_minutes or times: only that once"),
            "paused" to flag("change: true to pause, false to go on"),
            "note" to text("For yourself at the next look: how things stand now and the shortest way to see it (the address, the script that worked)"),
            "seen" to text("How things stand, two to six words in the person's language: \"saiu para entrega\""),
            "tell" to text("report: what the person should know now, as you would say it. Leave out when there is nothing new for them"),
            "done" to flag("report: true when there is nothing left to follow"),
        )),
        listOf("action"),
    )

    override fun label(args: JsonObject, res: Resources): String {
        val title = args.s("title") ?: args.n("id")?.let { follows().get(it)?.title }.orEmpty()
        return when (args.s("action")) {
            "start" -> res.getString(R.string.follow_step_start, title)
            "change" -> res.getString(R.string.follow_step_change, title)
            "stop" -> res.getString(R.string.follow_step_stop, title)
            else -> res.getString(R.string.follow_title)
        }
    }

    override suspend fun run(args: JsonObject, host: AssistHost): String = withContext(Dispatchers.Main.immediate) {
        val all = follows()
        val action = args.s("action")
        if (reporting != null && action != "report" && action != "list") return@withContext "error: nobody is here to ask for that; only report"
        when (action) {
            "start" -> {
                val title = args.s("title") ?: return@withContext "error: title is required"
                val task = args.s("task") ?: return@withContext "error: task is required"
                val now = System.currentTimeMillis()
                val first = args.s("next")?.let { DeviceTools.parseWhen(it) ?: return@withContext "error: next is not a date" }
                val plan = Follow(0, title.take(60), task.take(MAX_TASK), args.n("every_minutes")?.coerceIn(Follow.LEAST, 60 * Follow.DAY) ?: 0, Follow.timesOf(args.s("times").orEmpty()), Follow.daysOf(args.s("days").orEmpty()), 0, note = args.s("note").orEmpty(), seen = args.s("seen").orEmpty(), seenAt = if (args.s("seen") != null) now else 0)
                val next = first?.takeIf { it > now } ?: plan.after(now) ?: return@withContext "error: say when to look: every_minutes, times or next"
                val granted = Build.VERSION.SDK_INT < 33 || host.permit(Manifest.permission.POST_NOTIFICATIONS)
                val made = all.add { plan.copy(id = it, next = next) } ?: return@withContext "error: already following ${Follows.MOST}, the most there can be; stop one first"
                when {
                    !granted || !NotificationManagerCompat.from(host.context).areNotificationsEnabled() ->
                        "warning: following as #${made.id}, but notifications are off for the launcher, so nothing you find will show: tell the person to turn them on"
                    !Reminders.exactAllowed(host.context) ->
                        "warning: following as #${made.id}, but exact alarms are off, so it may not run with the phone idle: tell the person (Settings › Apps › Launcher › Alarms & reminders)"
                    else -> "ok: following. ${told(made)}"
                }
            }
            "change" -> {
                val id = args.n("id") ?: return@withContext "error: id is required. ${every(all)}"
                val now = System.currentTimeMillis()
                val first = args.s("next")?.let { DeviceTools.parseWhen(it) ?: return@withContext "error: next is not a date" }
                val newTimes = args["every_minutes"] != null && args.n("every_minutes") != null || args.s("times") != null || args.s("days") != null
                val changed = all.change(id) { f ->
                    val c = f.copy(
                        title = args.s("title")?.take(60) ?: f.title, task = args.s("task")?.take(MAX_TASK) ?: f.task,
                        every = if (args.s("times") != null) 0 else args.n("every_minutes")?.let { if (it <= 0) 0 else it.coerceIn(Follow.LEAST, 60 * Follow.DAY) } ?: f.every,
                        times = args.s("times")?.let(Follow::timesOf) ?: if ((args.n("every_minutes") ?: 0) > 0) emptyList() else f.times,
                        days = args.s("days")?.let(Follow::daysOf) ?: f.days,
                        note = args.s("note") ?: f.note, seen = args.s("seen") ?: f.seen,
                        paused = args.b("paused") ?: f.paused,
                    )
                    val next = first ?: if (newTimes || c.over || c.next <= now) c.after(now) ?: c.next else c.next
                    c.copy(next = next, over = c.over && next <= now, fails = 0, trouble = "")
                } ?: return@withContext "error: there is no #$id. ${every(all)}"
                "ok: ${told(changed)}"
            }
            "stop" -> {
                val id = args.n("id") ?: return@withContext "error: id is required. ${every(all)}"
                if (all.remove(id)) "ok: no longer following #$id" else "error: there is no #$id. ${every(all)}"
            }
            "list" -> "ok: ${every(all)}"
            "report" -> {
                if (reporting == null) return@withContext "error: report is only for when you are looking at one alone"
                val next = args.s("next")?.let { DeviceTools.parseWhen(it) }
                report(Report(args.s("tell").orEmpty(), args.s("seen").orEmpty(), args.s("note").orEmpty(), next, args.b("done") == true))
                "ok"
            }
            else -> "error: action is start, change, stop, list or report"
        }
    }

    private fun every(all: Follows): String = all.list.value.filterNot { it.over }.let { l -> if (l.isEmpty()) "Nothing is being followed." else l.joinToString("\n", prefix = "Following:\n", transform = ::told) }

    private fun told(f: Follow): String = buildString {
        append('#').append(f.id).append(" \"").append(f.title).append("\", ")
        append(when {
            f.paused -> "paused"
            else -> "next look " + WHEN.format(Instant.ofEpochMilli(f.next).atZone(ZoneId.systemDefault()))
        })
        append(when {
            f.every > 0 -> ", every ${f.every} min"
            f.times.isNotEmpty() -> ", at ${f.times.joinToString()}" + if (f.days.isEmpty()) "" else " on days ${f.days.joinToString()} (Monday is 1)"
            else -> ", once"
        })
        if (f.seen.isNotBlank()) append("; last seen: ").append(f.seen)
        if (f.trouble.isNotBlank()) append("; could not look: ").append(f.trouble)
        append("; task: ").append(f.task.take(300))
    }

    companion object {
        private const val MAX_TASK = 2_000
        private val WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        private val DESCRIPTION = """
Things you keep an eye on for the person by yourself, with the phone in their pocket: at the times you set you are called again, alone, do the task with all your functions (the browser with their logins included), and they get a notification when there is something to tell. Use it whenever they want to be told how something goes on, or want something looked at or done again and again. For a plain nudge at a time use reminder.
""".trim()

        private fun text(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
        private fun number(d: String) = buildJsonObject { put("type", "integer"); put("description", d) }
        private fun flag(d: String) = buildJsonObject { put("type", "boolean"); put("description", d) }
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.let { p -> p.doubleOrNull?.toInt() ?: p.contentOrNull?.filter { it.isDigit() }?.toIntOrNull() }
        private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
    }
}
