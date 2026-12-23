package com.aura.launcher.routine

import android.content.Context
import android.location.Location
import android.util.Log
import com.aura.launcher.data.Locator
import com.aura.launcher.data.readTextAtomically
import com.aura.launcher.data.writeTextAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/** One app opened: which, when, and where the phone was (if it knew). */
@Serializable
data class Opened(val p: String, val t: Long, val lat: Double? = null, val lon: Double? = null)

/** "Open Moovit": the app, and why it is being offered. */
data class Suggestion(val packageName: String, val hour: Int, val days: Int)

/**
 * The launcher noticing habits: the bus app at the bus stop, the badge app at
 * the office turnstile.
 *
 * Every app opened from the launcher is noted with the time and the last
 * position Android already had. When the home screen shows, the same place
 * and the same time of day on the same kind of day are looked up; an app
 * opened there on at least three different days, and most of the time, is
 * offered with one tap.
 *
 * Nothing leaves the phone and no model is asked: it is counting, and it
 * costs nothing. The notes are kept for 60 days and can be erased in Settings.
 */
class Routines(private val context: Context, private val scope: CoroutineScope) {

    private val file = File(context.filesDir, FILE)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private var events: MutableList<Opened>? = null

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ON, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _suggestion = MutableStateFlow<Suggestion?>(null)
    val suggestion: StateFlow<Suggestion?> = _suggestion.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ON, on).apply()
        _enabled.value = on
        if (!on) _suggestion.value = null
    }

    fun erase() {
        scope.launch {
            lock.withLock {
                events = mutableListOf()
                withContext(Dispatchers.IO) { file.delete() }
            }
            _suggestion.value = null
        }
    }

    /** Called for every app the launcher opens. */
    fun noteOpened(packageName: String) {
        if (!_enabled.value || packageName == context.packageName) return
        _suggestion.value = _suggestion.value?.takeUnless { it.packageName == packageName }
        scope.launch {
            // A place two hours old is home, not the bus stop: ask for a fresh one.
            val here = whereNow()
            val event = Opened(packageName, System.currentTimeMillis(), here?.latitude, here?.longitude)
            lock.withLock {
                val list = load()
                list += event
                val cutoff = System.currentTimeMillis() - KEEP_MS
                list.removeAll { it.t < cutoff }
                while (list.size > MAX_EVENTS) list.removeAt(0)
                withContext(Dispatchers.IO) {
                    runCatching { file.writeTextAtomically(json.encodeToString(list.toList())) }
                        .onFailure { Log.w(TAG, "Could not save", it) }
                }
            }
        }
    }

    /** Called when the home screen shows: looks for the app this place and hour call for. */
    fun refresh() {
        if (!_enabled.value || !Locator.hasPermission(context)) {
            _suggestion.value = null
            return
        }
        scope.launch {
            val list = lock.withLock { load().toList() }
            val now = System.currentTimeMillis()
            // Coming home happens a hundred times a day. No habit at this hour,
            // anywhere: there is no reason to ask where the phone is.
            val here = if (anyHabitAt(list, now)) whereNow() else null
            _suggestion.value = here?.let { suggest(list, System.currentTimeMillis(), it.latitude, it.longitude) }
                ?.takeUnless { isPutAside(it.packageName) }
        }
    }

    /** The phone's position if it is recent enough to mean anything, asking for one now and then at most. */
    private suspend fun whereNow(): Location? {
        val now = System.currentTimeMillis()
        val known = Locator.lastKnown(context)?.takeIf { now - it.time in 0 until FIX_FRESH_MS }
        if (known != null || now - askedAt < ASK_EVERY_MS || savingPower()) return known
        askedAt = now
        return Locator.currentOrLastKnown(context, FIX_FRESH_MS)?.takeIf { System.currentTimeMillis() - it.time < FIX_FRESH_MS }
    }

    private var askedAt = 0L

    private fun savingPower() = context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true

    /** Put aside: not offered again for a few hours. */
    fun dismiss() {
        val p = _suggestion.value?.packageName ?: return
        prefs.edit().putString(KEY_ASIDE, p).putLong(KEY_ASIDE_UNTIL, System.currentTimeMillis() + ASIDE_MS).apply()
        _suggestion.value = null
    }

    private fun isPutAside(packageName: String): Boolean =
        prefs.getString(KEY_ASIDE, null) == packageName && System.currentTimeMillis() < prefs.getLong(KEY_ASIDE_UNTIL, 0)

    private suspend fun load(): MutableList<Opened> {
        events?.let { return it }
        val read = withContext(Dispatchers.IO) {
            runCatching {
                if (file.exists()) json.decodeFromString<List<Opened>>(file.readTextAtomically()) else emptyList()
            }.getOrDefault(emptyList())
        }
        return read.toMutableList().also { events = it }
    }

    companion object {
        private const val TAG = "Routines"
        private const val FILE = "routines.json"
        private const val PREFS = "routines"
        private const val KEY_ON = "on"
        private const val KEEP_MS = 60L * 24 * 60 * 60 * 1000
        private const val MAX_EVENTS = 4000
        /** A position older than this may be somewhere else already. */
        private const val FIX_FRESH_MS = 5 * 60 * 1000L
        /** And a new one is asked for no more often than this. */
        private const val ASK_EVERY_MS = 3 * 60 * 1000L
        private const val KEY_ASIDE = "aside"
        private const val KEY_ASIDE_UNTIL = "aside_until"
        private const val ASIDE_MS = 4 * 60 * 60 * 1000L

        /** Within this, "the same place" — a bus stop, a building's entrance. */
        const val NEAR_M = 250f
        /** Within this, "the same time of day". */
        const val WINDOW_MIN = 50

        /** Whether some app was opened around this hour on enough days to be a habit, wherever it was. */
        fun anyHabitAt(events: List<Opened>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
            val minuteNow = Instant.ofEpochMilli(now).atZone(zone).let { it.hour * 60 + it.minute }
            val days = HashMap<String, HashSet<Long>>()
            for (e in events) {
                if (e.lat == null || e.lon == null) continue
                val at = Instant.ofEpochMilli(e.t).atZone(zone)
                val diff = abs(at.hour * 60 + at.minute - minuteNow)
                if (min(diff, 1440 - diff) > WINDOW_MIN) continue
                val seen = days.getOrPut(e.p) { HashSet() }
                seen += at.toLocalDate().toEpochDay()
                if (seen.size >= MIN_DAYS) return true
            }
            return false
        }

        /**
         * The app most opened here, at this hour, on this kind of day — or
         * null when no habit is clear enough to be worth a tap.
         */
        fun suggest(events: List<Opened>, now: Long, lat: Double, lon: Double, zone: ZoneId = ZoneId.systemDefault()): Suggestion? {
            val nowAt = Instant.ofEpochMilli(now).atZone(zone)
            val nowMinute = nowAt.hour * 60 + nowAt.minute
            val nowWeekend = nowAt.dayOfWeek == DayOfWeek.SATURDAY || nowAt.dayOfWeek == DayOfWeek.SUNDAY
            // Opened in the last few minutes: already done, nothing to offer.
            val recent = events.filter { now - it.t in 0..RECENT_MS }.map { it.p }.toSet()

            class Score { var w = 0.0; val days = HashSet<Long>(); var minutes = 0L; var n = 0 }
            val scores = HashMap<String, Score>()
            var total = 0.0
            val distance = FloatArray(1)
            for (e in events) {
                if (e.lat == null || e.lon == null || e.t > now) continue
                Location.distanceBetween(lat, lon, e.lat, e.lon, distance)
                if (distance[0] > NEAR_M) continue
                val at = Instant.ofEpochMilli(e.t).atZone(zone)
                val minute = at.hour * 60 + at.minute
                val diff = min(abs(minute - nowMinute), 1440 - abs(minute - nowMinute))
                if (diff > WINDOW_MIN) continue
                val weekend = at.dayOfWeek == DayOfWeek.SATURDAY || at.dayOfWeek == DayOfWeek.SUNDAY
                val ageDays = (now - e.t) / 86_400_000.0
                val w = (1.0 - diff / (WINDOW_MIN * 2.0)) *
                    (if (weekend == nowWeekend) 1.0 else 0.35) *
                    0.5.pow(ageDays / 30.0)
                total += w
                val s = scores.getOrPut(e.p) { Score() }
                s.w += w
                s.days += at.toLocalDate().toEpochDay()
                s.minutes += minute
                s.n++
            }
            val best = scores.filterKeys { it !in recent }.maxByOrNull { it.value.w } ?: return null
            val s = best.value
            if (s.days.size < MIN_DAYS || s.w < MIN_WEIGHT || s.w / total < MIN_SHARE) return null
            return Suggestion(best.key, (s.minutes / s.n / 60).toInt(), s.days.size)
        }

        private const val RECENT_MS = 10 * 60 * 1000L
        private const val MIN_DAYS = 3
        private const val MIN_WEIGHT = 1.6
        private const val MIN_SHARE = 0.45
    }
}
