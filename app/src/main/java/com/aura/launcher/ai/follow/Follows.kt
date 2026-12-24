package com.aura.launcher.ai.follow

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ai.AssistToolbox
import com.aura.launcher.ai.Assistant
import com.aura.launcher.ai.Conversation
import com.aura.launcher.ai.Reminders
import com.aura.launcher.ai.WorkService
import com.aura.launcher.assist.AssistActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What the assistant follows on its own, and the clock that wakes it.
 *
 * One alarm, for whichever is next. When it rings, each one due is looked at
 * in turn by an assistant of its own (same model, same functions, no card),
 * which ends by reporting: something for the person, a note for itself, when
 * to look again. The person's own questions always come first: a look in the
 * way of one steps aside and is taken up again a few minutes later.
 * Main thread only.
 */
class Follows(
    private val app: AuraApp,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The person is asking something right now. */
    private val busy: () -> Boolean = { app.assistant.working },
    /** One look: what came of it, or an exception with the reason. */
    private val look: suspend (Follow) -> Report = { Look(app, scope).at(it) },
) {
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _list = MutableStateFlow(read())
    val list: StateFlow<List<Follow>> = _list.asStateFlow()

    private val _looking = MutableStateFlow<Follow?>(null)
    /** The one being looked at now. */
    val looking: StateFlow<Follow?> = _looking.asStateFlow()

    private var job: Job? = null

    private fun read(): List<Follow> = runCatching { json.decodeFromString(ListSerializer(Follow.serializer()), prefs.getString(LIST, "[]")!!) }.getOrDefault(emptyList())

    private fun set(items: List<Follow>) {
        val now = clock()
        // One that is over stays a few days, for its notification to open on.
        _list.value = items.filterNot { it.over && now - it.seenAt > KEEP_OVER_MS }
        prefs.edit().putString(LIST, json.encodeToString(ListSerializer(Follow.serializer()), _list.value)).apply()
        arm()
    }

    fun get(id: Int): Follow? = _list.value.firstOrNull { it.id == id }

    /** Null when there are too many already. */
    fun add(make: (id: Int) -> Follow): Follow? {
        if (_list.value.count { !it.over } >= MOST) return null
        val id = prefs.getInt(LAST, 0) + 1
        prefs.edit().putInt(LAST, id).apply()
        return make(id).also { set(_list.value + it) }
    }

    fun change(id: Int, how: (Follow) -> Follow): Follow? {
        if (get(id) == null) return null
        set(_list.value.map { if (it.id == id) how(it) else it })
        return get(id)
    }

    fun remove(id: Int): Boolean {
        val there = get(id) ?: return false
        set(_list.value - there)
        if (_looking.value?.id == id) stopLooking()
        return true
    }

    fun pause(id: Int, on: Boolean) = change(id) { f ->
        val now = clock()
        if (on) f.copy(paused = true) else f.copy(paused = false, over = false, fails = 0, trouble = "", next = if (f.next > now) f.next else f.after(now) ?: now)
    }

    /** The person wants to know now, whatever the time. */
    fun lookNow(id: Int) {
        change(id) { it.copy(next = clock(), paused = false, over = false) } ?: return
        WorkService.start(app)
        due()
    }

    // ----------------------------------------------------------- the clock --

    private val wake: PendingIntent get() = PendingIntent.getBroadcast(
        app, 0, Intent(app, FollowReceiver::class.java).setAction(FollowReceiver.ACTION), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Sets the alarm for whichever is next; none when there is nothing to follow. */
    fun arm() {
        // In the middle of a look its time is still the past one; set again when it ends.
        if (_looking.value != null) return
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val next = _list.value.filter { it.live }.minOfOrNull { it.next }
        if (next == null) { am.cancel(wake); return }
        val at = maxOf(next, clock() + 1_000)
        // Exact, for what Android ties to it: only an exact alarm may start work with the app out of sight.
        if (Reminders.exactAllowed(app)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
    }

    /** Looks at everything whose time has come, one after the other. */
    fun due() {
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                while (true) {
                    val f = _list.value.filter { it.live && it.next <= clock() + SLACK_MS }.minByOrNull { it.next } ?: break
                    if (busy()) { later(f.id, ASIDE_MS); continue }
                    _looking.value = f
                    lookAt(f)
                }
            } finally {
                _looking.value = null
                arm()
            }
        }
    }

    private suspend fun lookAt(f: Follow) {
        val report = try {
            withTimeoutOrNull(LOOK_MS) { look(f) } ?: throw LookFailed(app.getString(R.string.follow_too_long))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Look #${f.id} came to nothing", e)
            missed(f.id, e.message.orEmpty())
            return
        }
        val now = clock()
        val after = change(f.id) { c ->
            val next = report.next?.takeIf { it > now }?.coerceAtLeast(now + LEAST_MS) ?: c.after(now)
            c.copy(
                note = report.note.ifBlank { c.note }.take(MAX_NOTE), seen = report.seen.ifBlank { c.seen }.take(MAX_SEEN), seenAt = now,
                told = report.tell.ifBlank { c.told }, fails = 0, trouble = "",
                over = report.done || next == null, next = next ?: c.next,
            )
        } ?: return
        if (report.tell.isNotBlank()) notify(after, report.tell)
    }

    /** Tried again sooner than usual, less and less; the person hears of it once, when it keeps failing. */
    private fun missed(id: Int, why: String) {
        val now = clock()
        val f = change(id) { c ->
            val again = now + RETRY_MS * (1L shl c.fails.coerceAtMost(4))
            c.copy(fails = c.fails + 1, trouble = why.take(MAX_SEEN).ifBlank { "?" }, next = c.after(now)?.let { minOf(it, again) }?.coerceAtLeast(now + RETRY_MS) ?: again)
        } ?: return
        if (f.fails == SAY_AT) notify(f, app.getString(R.string.follow_failing, f.trouble))
    }

    private fun later(id: Int, ms: Long) = change(id) { it.copy(next = clock() + ms) }

    /** The person asked something: whatever was being looked at waits its turn. */
    fun giveWay() = cut(ASIDE_MS)

    /** Stopped by the person: until its usual time. */
    fun stopLooking() = cut(null)

    private fun cut(ms: Long?) {
        val f = _looking.value ?: return
        job?.cancel()
        job = null
        _looking.value = null
        val now = clock()
        change(f.id) { it.copy(next = if (ms != null) now + ms else it.after(now) ?: (now + Follow.DAY * 60_000L)) }
    }

    // --------------------------------------------------------- the person --

    private fun notify(f: Follow, text: String) {
        Reminders.channel(app, CHANNEL, app.getString(R.string.follow_title), NotificationManager.IMPORTANCE_HIGH)
        val open = PendingIntent.getActivity(
            app, NOTICE + f.id,
            Intent(app, AssistActivity::class.java).putExtra(AssistActivity.EXTRA_SHOW, true).putExtra(AssistActivity.EXTRA_FOLLOW, f.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hidden = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(app.getString(R.string.follow_title)).build()
        Reminders.post(
            app, NOTICE + f.id,
            NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(f.title)
                .setContentText(plain(text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(plain(text).take(1_000)))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(hidden)
                .build(),
        )
    }

    private fun plain(text: String) = text.replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1").replace(Regex("[*#`>]"), "").trim()

    companion object {
        private const val TAG = "Follows"
        private const val PREFS = "follows"
        private const val LIST = "list"
        private const val LAST = "last"
        const val CHANNEL = "follows"
        private const val NOTICE = 8_000
        const val MOST = 20
        private const val MAX_NOTE = 1_500
        private const val MAX_SEEN = 80
        private const val SLACK_MS = 30_000L
        private const val LEAST_MS = 5 * 60_000L
        /** How long a look steps aside for the person. */
        private const val ASIDE_MS = 3 * 60_000L
        private const val RETRY_MS = 10 * 60_000L
        private const val SAY_AT = 3
        /** One look, with a slow site and a slow network, and not a minute more. */
        private const val LOOK_MS = 6 * 60_000L
        private const val KEEP_OVER_MS = 3 * 86_400_000L
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/** A look that came to nothing, and why, in the person's words. */
class LookFailed(why: String) : Exception(why)

/** One look at one thing: the assistant with nobody in front of it. */
internal class Look(
    private val app: AuraApp,
    private val scope: CoroutineScope,
    private val assistant: (tools: List<com.aura.launcher.ai.AssistTool>) -> Assistant = { tools ->
        Assistant(app, scope, tools = { tools }, conversation = Conversation(), browserPage = { null }, openSites = { emptyList() }, notifyDone = { _, _ -> })
    },
    private val tools: (FollowTool) -> List<com.aura.launcher.ai.AssistTool> = { AssistToolbox.all(app, alone = it) },
) {
    suspend fun at(f: Follow): Report {
        var report: Report? = null
        val worker = assistant(tools(FollowTool({ app.follows }, reporting = f) { report = it }))
        if (!worker.ready) throw LookFailed(app.getString(R.string.assist_not_ready_title))
        runCatching { app.mcp.refreshIfStale() }
        try {
            worker.finish(request(f))
            // It answered in words to nobody: once more, for the report itself.
            if (report == null && worker.state.value.turns.lastOrNull()?.error == null) worker.finish("[Nobody reads what you write here. Call follow with action \"report\" now, with what you found.]")
        } finally {
            worker.cancel()
            app.endErrands()
        }
        return report ?: throw LookFailed(worker.state.value.turns.lastOrNull()?.error ?: app.getString(R.string.assist_no_answer))
    }

    private suspend fun Assistant.finish(question: String) {
        ask(question)
        state.first { s -> s.working == null && s.turns.lastOrNull()?.done == true }
    }

    companion object {
        internal fun request(f: Follow): String = buildString {
            append("[Follow #").append(f.id).append(" \"").append(f.title).append("\": its time came. The person is not here.]\n")
            append(f.task)
            if (f.note.isNotBlank()) append("\n\n[Your note from the last look").append(if (f.seenAt > 0) ", " + java.time.Instant.ofEpochMilli(f.seenAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().withNano(0).withSecond(0) else "").append("]\n").append(f.note)
            if (f.told.isNotBlank()) append("\n\n[The last thing you told the person about it]\n").append(f.told.take(600))
        }
    }
}

/** The alarm. */
class FollowReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        WorkService.start(context)
        (context.applicationContext as AuraApp).follows.due()
    }

    companion object { const val ACTION = "com.aura.launcher.FOLLOW" }
}
