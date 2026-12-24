package com.aura.launcher.ai.follow

import android.content.res.Resources
import com.aura.launcher.R
import com.aura.launcher.data.whenIs
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Something the assistant looks at again by itself: an order on its way, a
 * price, a page that has to change, the report of every Monday.
 *
 * What it does each time is not a recipe: [task] is a request in plain words,
 * written by the assistant for itself, and it is worked on with everything the
 * assistant has. [note] is what it left written the last time, for the next.
 */
@Serializable
data class Follow(
    val id: Int,
    val title: String,
    /** All it will have to go by when the time comes: where to look, what matters, when to speak. */
    val task: String,
    /** Minutes from one look to the next; 0: at [times], or only once. */
    val every: Int = 0,
    /** Times of day, "08:00". */
    val times: List<String> = emptyList(),
    /** Days of the week, Monday is 1; none: every day. */
    val days: List<Int> = emptyList(),
    val next: Long,
    /** What it found and the shortest way there, in its own words, for its next look. */
    val note: String = "",
    /** How things stood at the last look, in a few words, for the list. */
    val seen: String = "",
    val seenAt: Long = 0,
    /** The last thing the person was told. */
    val told: String = "",
    val paused: Boolean = false,
    /** Finished: kept a while, so its last notification still opens on something. */
    val over: Boolean = false,
    /** Looks in a row that came to nothing, and why the last one did. */
    val fails: Int = 0,
    val trouble: String = "",
) {
    val live: Boolean get() = !paused && !over

    /** When to look again after [now]; null when once was all. */
    fun after(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (every > 0) return now + every * 60_000L
        val clock = times.mapNotNull(::timeOf).sorted()
        if (clock.isEmpty()) return null
        val here = Instant.ofEpochMilli(now).atZone(zone)
        return (0L..7L).asSequence().map { here.toLocalDate().plusDays(it) }
            .filter { days.isEmpty() || it.dayOfWeek.value in days }
            .flatMap { d -> clock.asSequence().map { d.atTime(it).atZone(zone).toInstant().toEpochMilli() } }
            .firstOrNull { it > now }
    }

    /** "a cada 6 h", "seg, qua · 08:00", in the language of [res]. */
    fun rhythm(res: Resources): String {
        val names = days.sorted().map { java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, res.configuration.locales[0]).trimEnd('.') }
        return when {
            every >= DAY && every % DAY == 0 -> if (every == DAY) res.getString(R.string.follow_daily) else res.getString(R.string.follow_every_days, every / DAY)
            every >= 60 && every % 60 == 0 -> res.getString(R.string.follow_every_hours, every / 60)
            every > 0 -> res.getString(R.string.follow_every_minutes, every)
            times.isNotEmpty() -> listOfNotNull(names.takeIf { it.isNotEmpty() }?.joinToString(", "), times.joinToString(", ")).joinToString(" · ")
            else -> res.getString(R.string.follow_once)
        }
    }

    /** The one line under the title: how it stands, and when it is looked at again. */
    fun line(res: Resources, now: Long): String = listOfNotNull(
        trouble.ifBlank { seen }.takeIf { it.isNotBlank() },
        when {
            over -> res.getString(R.string.follow_over)
            paused -> res.getString(R.string.follow_paused)
            else -> res.getString(R.string.follow_next, whenIs(res, maxOf(next, now), now))
        },
    ).joinToString(" · ")

    companion object {
        const val DAY = 24 * 60
        /** Closer together than this the phone never rests, and nothing worth following changes so fast. */
        const val LEAST = 15

        fun timeOf(s: String): LocalTime? = Regex("""(\d{1,2})(?:[:h](\d{2})?)?""").matchEntire(s.trim().lowercase())?.let { m ->
            runCatching { LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].ifEmpty { "0" }.toInt()) }.getOrNull()
        }

        /** "08:00, 18:30" as it is kept. */
        fun timesOf(s: String): List<String> = s.split(',', ';', ' ').filter { it.isNotBlank() }.mapNotNull(::timeOf).distinct().sorted().map { "%02d:%02d".format(java.util.Locale.ROOT, it.hour, it.minute) }

        private val WEEK = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        fun daysOf(s: String): List<Int> = s.lowercase().split(',', ';', ' ').mapNotNull { d -> WEEK.indexOf(d.trim().take(3)).takeIf { it >= 0 }?.plus(1) }.distinct().sorted()
            .let { if (it.size == 7) emptyList() else it }
    }
}

/** What came of one look. */
data class Report(
    /** For the person, now; blank: nothing worth a notification. */
    val tell: String = "",
    val seen: String = "",
    val note: String = "",
    /** A better moment for the next look than the usual one. */
    val next: Long? = null,
    val done: Boolean = false,
)
