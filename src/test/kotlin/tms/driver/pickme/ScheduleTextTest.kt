package tms.driver.pickme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tms.driver.backend.ExpectedPopup
import tms.driver.backend.ScheduleText
import tms.driver.backend.ScheduledTrip
import java.time.LocalDate
import java.time.ZoneId

/** The expected schedule texts the PM-D tests compare the app with; no device or network (tag "config"). */
@Tag("config")
class ScheduleTextTest {
    private val start = 1_796_776_200L // 06:00 AM IST, 9 Dec 2026

    private fun trip(id: Long = 1, startSec: Long = start, lateUntil: Long? = startSec + 15 * 60, driverId: Long = 0, mine: Boolean = false) =
        ScheduledTrip(id, "06:00 AM", startSec, 15, lateUntil, driverId, if (driverId == 0L) "" else "Andrew", mine, isNext = true)

    @Test
    fun `eta format follows formatEta`() {
        assertEquals("Arrived", ScheduleText.formatEta(0))
        assertEquals("1 min", ScheduleText.formatEta(1))
        assertEquals("24 min", ScheduleText.formatEta(24 * 60))
        assertEquals("2 hr", ScheduleText.formatEta(120 * 60))
        assertEquals("7 hr 39 min", ScheduleText.formatEta(459 * 60))
    }

    @Test
    fun `chip counts down, says now in the start minute, then delayed`() {
        assertEquals("STARTS IN 24 MIN", ScheduleText.chip(start, start - 24 * 60)) // seen on staging 2026-12-08
        assertEquals("STARTS IN 2 MIN", ScheduleText.chip(start, start - 90))        // rounded up
        assertEquals("STARTS NOW", ScheduleText.chip(start, start))
        assertEquals("STARTS NOW", ScheduleText.chip(start, start + 59))
        assertEquals("TRIP DELAYED BY 1 MIN", ScheduleText.chip(start, start + 60))
        assertEquals("STARTS IN 1 HR 5 MIN", ScheduleText.chip(start, start - 65 * 60))
    }

    @Test
    fun `popup choice follows StartTripPopup`() {
        assertEquals(ExpectedPopup.TakeOver("Andrew"), ScheduleText.expectedPopup(trip(driverId = 99), start - 3600))
        assertEquals(ExpectedPopup.SeparateTrip(conflict = false, gapMinutes = 15), ScheduleText.expectedPopup(trip(), start - 60 * 60))
        assertEquals(ExpectedPopup.SeparateTrip(conflict = true, gapMinutes = 21), ScheduleText.expectedPopup(trip(), start - 24 * 60))
        assertNull(ScheduleText.expectedPopup(trip(), start - 10 * 60), "inside the buffer (opens 15 min before): no popup")
        assertEquals(ExpectedPopup.SeparateTrip(conflict = true, gapMinutes = 29), ScheduleText.expectedPopup(trip(), start - 16 * 60))
        assertNull(ScheduleText.expectedPopup(null, start), "no next trip: no popup")
    }

    @Test
    fun `only the earliest upcoming trip can start, a late one until its buffer ends`() {
        val first = trip(1, start)
        val second = trip(2, start + 3600, start + 3600 + 900)
        val all = listOf(first, second)
        assertTrue(ScheduleText.canStart(first, all, start - 600))
        assertFalse(ScheduleText.canStart(second, all, start - 600))
        assertTrue(ScheduleText.canStart(first, all, start + 600), "late but inside the buffer")
        assertFalse(ScheduleText.canStart(first, all, start + 16 * 60), "past the buffer")
    }

    @Test
    fun `trip list header and clock`() {
        assertEquals("Today, Dec 9 2026", ScheduleText.tripListHeader("2026-12-09", LocalDate.of(2026, 12, 9)))
        assertEquals("Dec 9 2026", ScheduleText.tripListHeader("2026-12-09", LocalDate.of(2026, 12, 8)))
        assertEquals("06:00 AM", ScheduleText.clock(start, ZoneId.of("Asia/Kolkata")))
    }
}
