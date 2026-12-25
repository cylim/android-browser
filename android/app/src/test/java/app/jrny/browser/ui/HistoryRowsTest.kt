package app.jrny.browser.ui

import app.jrny.browser.library.Visit
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The history list's day headings (SPEC, "Browsing features"). */
class HistoryRowsTest {

    private val zone = ZoneId.of("Asia/Singapore")

    private fun at(date: String, time: String) = java.time.LocalDateTime.parse("${date}T$time").atZone(zone).toInstant().toEpochMilli()

    @Test
    fun theHeadingsMoveOnAtTheNextMidnightOfTheDevicesTimeZone() {
        assertEquals(2 * 60_000L, millisToNextDay(java.time.Instant.ofEpochMilli(at("2026-12-22", "23:58")), zone))
        assertEquals(24 * 3_600_000L, millisToNextDay(java.time.Instant.ofEpochMilli(at("2026-12-23", "00:00")), zone))
        // Never a busy loop at the very end of a day.
        assertEquals(1_000L, millisToNextDay(java.time.Instant.ofEpochMilli(at("2026-12-22", "23:59:59.900")), zone))
    }

    @Test
    fun eachDayStartsWithItsHeadingInTheDevicesTimeZone() {
        val late = Visit(3, "https://a.example/", "A", at("2026-12-23", "00:30"))
        val evening = Visit(2, "https://b.example/", "B", at("2026-12-22", "23:59"))
        val morning = Visit(1, "https://c.example/", "C", at("2026-12-22", "08:00"))
        assertEquals(
            listOf(
                HistoryRow.Day(LocalDate.parse("2026-12-23")),
                HistoryRow.Page(late),
                HistoryRow.Day(LocalDate.parse("2026-12-22")),
                HistoryRow.Page(evening),
                HistoryRow.Page(morning),
            ),
            historyRows(listOf(late, evening, morning), zone),
        )
        assertEquals(emptyList<HistoryRow>(), historyRows(emptyList(), zone))
    }
}
