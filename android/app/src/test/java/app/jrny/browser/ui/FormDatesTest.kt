package app.jrny.browser.ui

import app.jrny.browser.tab.PagePrompt.DateTime.Kind
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormDatesTest {
    private fun day(text: String) = LocalDate.parse(text)

    @Test
    fun aWeekIsReadFromItsMondayToItsSunday() {
        assertEquals(day("2026-09-28"), FormDates.firstDay(Kind.Week, "2026-W40"))
        assertEquals(day("2026-10-04"), FormDates.lastDay(Kind.Week, "2026-W40"))
        // Week 1 of 2026 starts in 2025, and 2026 has a week 53.
        assertEquals(day("2025-12-29"), FormDates.firstDay(Kind.Week, "2026-W01"))
        assertEquals(day("2026-12-28"), FormDates.firstDay(Kind.Week, "2026-W53"))
        assertNull(FormDates.firstDay(Kind.Week, "2026-W54"))
        assertNull(FormDates.firstDay(Kind.Week, "2026-40"))
    }

    @Test
    fun aMonthCountsWhole() {
        assertEquals(day("2026-02-01"), FormDates.firstDay(Kind.Month, "2026-02"))
        assertEquals(day("2026-02-28"), FormDates.lastDay(Kind.Month, "2026-02"))
        assertTrue(FormDates.allows(Kind.Month, "2026-02", "2026-03", day("2026-03-31")))
        assertFalse(FormDates.allows(Kind.Month, "2026-02", "2026-03", day("2026-01-31")))
    }

    @Test
    fun daysOutsideMinAndMaxCantBePicked() {
        assertFalse(FormDates.allows(Kind.Date, "2026-12-08", "2026-12-20", day("2026-12-07")))
        assertTrue(FormDates.allows(Kind.Date, "2026-12-08", "2026-12-20", day("2026-12-08")))
        assertTrue(FormDates.allows(Kind.Date, "2026-12-08", "2026-12-20", day("2026-12-20")))
        assertFalse(FormDates.allows(Kind.Date, "2026-12-08", "2026-12-20", day("2026-12-21")))
        // A date-and-time field's limits count by their day here, and by their time once the day is picked.
        assertTrue(FormDates.allows(Kind.DateTimeLocal, "2026-12-08T13:00", "", day("2026-12-08")))
        assertFalse(FormDates.allowsTime(Kind.DateTimeLocal, "2026-12-08T13:00", "", day("2026-12-08"), LocalTime.of(12, 59)))
        assertTrue(FormDates.allowsTime(Kind.DateTimeLocal, "2026-12-08T13:00", "", day("2026-12-09"), LocalTime.of(0, 0)))
    }

    @Test
    fun anEmptyOrUnreadableLimitHoldsNothingBack() {
        assertTrue(FormDates.allows(Kind.Date, "", "", day("1900-01-01")))
        assertTrue(FormDates.allows(Kind.Date, "soon", "later", day("2100-01-01")))
        assertTrue(FormDates.allowsTime(Kind.Time, "", "", null, LocalTime.MIDNIGHT))
    }

    @Test
    fun aTimeFieldsLimitsMayWrapPastMidnight() {
        assertFalse(FormDates.allowsTime(Kind.Time, "13:00", "18:00", null, LocalTime.of(9, 0)))
        assertTrue(FormDates.allowsTime(Kind.Time, "13:00", "18:00", null, LocalTime.of(18, 0)))
        assertTrue(FormDates.allowsTime(Kind.Time, "22:00", "06:00", null, LocalTime.of(23, 30)))
        assertTrue(FormDates.allowsTime(Kind.Time, "22:00", "06:00", null, LocalTime.of(5, 0)))
        assertFalse(FormDates.allowsTime(Kind.Time, "22:00", "06:00", null, LocalTime.of(12, 0)))
    }
}
