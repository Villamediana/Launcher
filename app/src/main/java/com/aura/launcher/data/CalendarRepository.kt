package com.aura.launcher.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.aura.launcher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class UpcomingEvent(
    val id: Long,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    /** Where it is, as typed into the calendar — an address, a place name, a room. */
    val location: String? = null,
) {
    /**
     * "in 20 min", "14:30", "tomorrow 09:00" — whichever is shortest while
     * still saying when. A date is only useful once "today" stops being
     * obvious. In the language of [res], the one the launcher is set to.
     */
    fun whenLabel(res: Resources, now: Long = System.currentTimeMillis()): String {
        val locale = res.configuration.locales[0] ?: Locale.getDefault()
        // Several days long and in the middle of them: it is on today, whenever it began.
        val day = if (allDay && startMillis <= now && endMillis > now) null else dayLabel(res, startMillis, now, locale)

        // An all-day event has no time to give, but it still has a day — and
        // "All day" on its own was the one label that never said when, which is
        // the only thing the line exists to answer.
        if (allDay) return listOfNotNull(day, res.getString(R.string.day_sheet_all_day)).joinToString(" · ")

        val minutesAway = TimeUnit.MILLISECONDS.toMinutes(startMillis - now)
        if (minutesAway in 2..59) return res.getString(R.string.event_in_minutes, minutesAway.toInt())
        if (minutesAway <= 1 && endMillis > now) return res.getString(R.string.day_sheet_now)

        val time = SimpleDateFormat("HH:mm", locale).format(Date(startMillis))
        // Today needs no date; anything else does, or "09:00" could be any
        // morning this fortnight.
        return if (day == null) time else "$day $time"
    }
}

/**
 * The day part of a time, or null when it is today.
 *
 * "tomorrow" up to a day out, then the weekday and the date, because past
 * tomorrow a weekday alone starts being ambiguous in the other direction.
 */
private fun dayLabel(res: Resources, at: Long, now: Long, locale: Locale): String? {
    val start = Calendar.getInstance().apply { timeInMillis = at }
    val reference = Calendar.getInstance().apply { timeInMillis = now }

    fun sameDay() = start.get(Calendar.YEAR) == reference.get(Calendar.YEAR) &&
        start.get(Calendar.DAY_OF_YEAR) == reference.get(Calendar.DAY_OF_YEAR)

    if (sameDay()) return null

    reference.add(Calendar.DAY_OF_YEAR, 1)
    if (sameDay()) return res.getString(R.string.day_sheet_tomorrow)

    return SimpleDateFormat("EEE d MMM", locale).format(Date(at))
}

/** "18:00", "tomorrow 08:00", "Mon 28 Dec 08:00". */
fun whenIs(res: Resources, at: Long, now: Long = System.currentTimeMillis()): String {
    val locale = res.configuration.locales[0] ?: Locale.getDefault()
    return listOfNotNull(dayLabel(res, at, now, locale), SimpleDateFormat("HH:mm", locale).format(Date(at))).joinToString(" ")
}

/**
 * The calendar files a whole day as midnight to midnight in Greenwich, which
 * in Brazil is nine in the evening of the day before: Christmas would be on
 * the 24th. The same date, at midnight here.
 */
internal fun wholeDay(at: Long, from: ZoneId = ZoneOffset.UTC, to: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(at).atZone(from).toLocalDate().atStartOfDay(to).toInstant().toEpochMilli()

/**
 * Reads the next few events from whatever calendars the phone already syncs.
 *
 * Queries `Instances` rather than `Events`: a weekly meeting is one event but
 * many instances, and only the instance table knows when the next one actually
 * falls.
 */
class CalendarRepository(private val context: Context) {

    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    suspend fun upcoming(limit: Int = 3, withinDays: Int = 14): List<UpcomingEvent> =
        withContext(Dispatchers.IO) {
            if (!hasPermission) return@withContext emptyList()

            val now = System.currentTimeMillis()
            val until = now + TimeUnit.DAYS.toMillis(withinDays.toLong())

            // A day wider on both sides: whole days are filed by another clock (see [wholeDay]).
            val day = TimeUnit.DAYS.toMillis(1)
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .let { ContentUris.appendId(it, now - day); ContentUris.appendId(it, until + day); it.build() }

            val projection = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
            )

            runCatching {
                context.contentResolver.query(
                    uri,
                    projection,
                    // Declined invitations are not upcoming events.
                    "${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ?",
                    arrayOf(CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED.toString()),
                    "${CalendarContract.Instances.BEGIN} ASC",
                )?.use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            val title = cursor.getString(1)?.trim().orEmpty()
                            val allDay = cursor.getInt(4) == 1
                            val begin = cursor.getLong(2).let { if (allDay) wholeDay(it) else it }
                            val end = cursor.getLong(3).let { if (allDay) wholeDay(it) else it }
                            // An event already finished is not upcoming, even if
                            // the instance window still includes it.
                            if (end <= now || begin > until) continue
                            add(
                                UpcomingEvent(
                                    id = cursor.getLong(0),
                                    title = title.ifBlank { context.getString(R.string.event_untitled) },
                                    startMillis = begin,
                                    endMillis = end,
                                    allDay = allDay,
                                    location = cursor.getString(5)?.trim()?.takeIf { it.isNotEmpty() },
                                )
                            )
                        }
                    }.sortedBy { it.startMillis }.take(limit)
                }.orEmpty()
            }.getOrDefault(emptyList())
        }

    /** Opens the event in whatever calendar app handles it. */
    fun open(event: UpcomingEvent): Boolean = runCatching {
        fun filed(at: Long) = if (event.allDay) wholeDay(at, ZoneId.systemDefault(), ZoneOffset.UTC) else at
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, filed(event.startMillis))
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, filed(event.endMillis))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrElse {
        // Some calendar apps do not handle a direct event URI; fall back to
        // opening the day it falls on.
        runCatching {
            val builder = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
            ContentUris.appendId(builder, event.startMillis)
            context.startActivity(
                Intent(Intent.ACTION_VIEW, builder.build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }
}
