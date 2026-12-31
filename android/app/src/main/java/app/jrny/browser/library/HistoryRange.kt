package app.jrny.browser.library

import java.time.Instant
import java.time.ZoneId

/**
 * How far back clearing a Profile's history goes (SPEC, "Browsing features"), the choices
 * Firefox for Android offers. It clears recently closed Tabs over the same time.
 */
enum class HistoryRange {
    LastHour,
    TodayAndYesterday,
    Everything,
    ;

    /** The earliest time it clears, in milliseconds since the epoch, at [now] in [zone]. */
    fun since(now: Long, zone: ZoneId): Long = when (this) {
        LastHour -> now - HOUR_MS
        TodayAndYesterday -> Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        Everything -> Long.MIN_VALUE
    }

    private companion object {
        const val HOUR_MS = 60L * 60 * 1000
    }
}
