package app.jrny.browser.library

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** How far back clearing history goes (SPEC, "Browsing features"). */
class HistoryRangeTest {

    private val zone = ZoneId.of("Europe/Istanbul")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun theLastHourIsAnHourAndTodayAndYesterdayStartAtYesterdaysMidnight() {
        val now = at("2026-12-25T00:30:00")
        assertEquals(at("2026-12-24T23:30:00"), HistoryRange.LastHour.since(now, zone))
        // Half an hour into the day, yesterday still began at midnight the day before.
        assertEquals(at("2026-12-24T00:00:00"), HistoryRange.TodayAndYesterday.since(now, zone))
        assertEquals(Long.MIN_VALUE, HistoryRange.Everything.since(now, zone))
    }
}
