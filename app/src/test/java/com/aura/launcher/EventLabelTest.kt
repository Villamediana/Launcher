package com.aura.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.data.UpcomingEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** The agenda speaks the launcher's language, not English with a Portuguese title. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class EventLabelTest {
    private val res get() = ApplicationProvider.getApplicationContext<Context>().resources
    private val noon = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 23, 12, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    private val minute = 60_000L
    private fun event(inMinutes: Long, lasts: Long = 60, allDay: Boolean = false) =
        UpcomingEvent(1, "Dentista", noon + inMinutes * minute, noon + (inMinutes + lasts) * minute, allDay)

    @Test fun saysWhenInPortuguese() {
        assertEquals("em 20 min", event(20).whenLabel(res, noon))
        assertEquals("agora", event(1).whenLabel(res, noon))
        assertEquals("agora", event(-30).whenLabel(res, noon))
        assertEquals("14:30", event(150).whenLabel(res, noon))
        assertEquals("amanhã 12:00", event(24 * 60).whenLabel(res, noon))
        assertEquals("amanhã · dia todo", event(24 * 60, allDay = true).whenLabel(res, noon))
        assertEquals("dia todo", event(0, allDay = true).whenLabel(res, noon))
        // Começou anteontem e ainda não acabou: é hoje.
        assertEquals("dia todo", event(-2 * 24 * 60, lasts = 5 * 24 * 60, allDay = true).whenLabel(res, noon))
    }

    /** The calendar files whole days in Greenwich's midnight: here Christmas was showing on the 24th. */
    @Test fun aWholeDayIsOnItsOwnDate() {
        val here = java.time.ZoneId.of("America/Sao_Paulo")
        val filed = java.time.Instant.parse("2026-12-25T00:00:00Z").toEpochMilli()
        val shown = com.aura.launcher.data.wholeDay(filed, to = here)
        assertEquals("2026-12-25T00:00-03:00[America/Sao_Paulo]", java.time.Instant.ofEpochMilli(shown).atZone(here).toString())
        assertEquals(filed, com.aura.launcher.data.wholeDay(shown, here, java.time.ZoneOffset.UTC))
        val east = java.time.ZoneId.of("Asia/Tokyo")
        assertEquals("2026-12-25", java.time.Instant.ofEpochMilli(com.aura.launcher.data.wholeDay(filed, to = east)).atZone(east).toLocalDate().toString())
    }
}
