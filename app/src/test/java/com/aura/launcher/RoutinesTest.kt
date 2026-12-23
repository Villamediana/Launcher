package com.aura.launcher

import com.aura.launcher.routine.Opened
import com.aura.launcher.routine.Routines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoutinesTest {

    private val zone = ZoneId.of("America/Sao_Paulo")
    private val stop = -23.5880 to -46.6340     // the bus stop
    private val office = -23.5615 to -46.6560   // ~3.5 km away
    private val today = LocalDate.of(2026, 12, 3) // a Thursday

    private fun at(day: LocalDate, time: String) = day.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

    private fun open(pkg: String, day: LocalDate, time: String, place: Pair<Double, Double>) =
        Opened(pkg, at(day, time), place.first, place.second)

    /** Weekdays before today, newest first. */
    private val weekdays = generateSequence(today.minusDays(1)) { it.minusDays(1) }
        .filter { it.dayOfWeek.value <= 5 }.take(8).toList()

    @Test fun theBusAppAtTheStopInTheMorning() {
        val events = weekdays.take(4).map { open("bus", it, "07:40", stop) } +
            weekdays.take(4).map { open("badge", it, "08:25", office) } +
            listOf(open("music", weekdays[0], "07:42", stop))
        val s = Routines.suggest(events, at(today, "07:35"), stop.first, stop.second, zone)
        assertEquals("bus", s?.packageName)
        assertEquals(7, s?.hour)
        // At the office, a bit later: the badge app.
        assertEquals("badge", Routines.suggest(events, at(today, "08:20"), office.first, office.second, zone)?.packageName)
    }

    @Test fun twoDaysAreNotAHabit() {
        val events = weekdays.take(2).map { open("bus", it, "07:40", stop) }
        assertNull(Routines.suggest(events, at(today, "07:40"), stop.first, stop.second, zone))
    }

    @Test fun anotherHourOrAnotherPlaceSuggestsNothing() {
        val events = weekdays.take(5).map { open("bus", it, "07:40", stop) }
        assertNull(Routines.suggest(events, at(today, "15:00"), stop.first, stop.second, zone))
        assertNull(Routines.suggest(events, at(today, "07:40"), office.first, office.second, zone))
    }

    @Test fun nothingWhenItWasJustOpened() {
        val events = weekdays.take(5).map { open("bus", it, "07:40", stop) } + open("bus", today, "07:38", stop)
        assertNull(Routines.suggest(events, at(today, "07:41"), stop.first, stop.second, zone))
    }

    @Test fun noClearWinnerNoSuggestion() {
        val events = weekdays.take(4).flatMap { listOf(open("a", it, "12:00", stop), open("b", it, "12:05", stop), open("c", it, "12:10", stop)) }
        assertNull(Routines.suggest(events, at(today, "12:00"), stop.first, stop.second, zone))
    }

    @Test fun noHabitAtThisHourMeansNoReasonToAskWhereThePhoneIs() {
        val events = weekdays.take(4).map { open("bus", it, "07:40", stop) }
        assertTrue(Routines.anyHabitAt(events, at(today, "07:35"), zone))
        assertFalse(Routines.anyHabitAt(events, at(today, "15:00"), zone))
        assertFalse(Routines.anyHabitAt(events.take(2), at(today, "07:35"), zone))
    }
}
