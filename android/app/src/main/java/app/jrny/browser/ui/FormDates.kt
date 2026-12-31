package app.jrny.browser.ui

import app.jrny.browser.tab.PagePrompt.DateTime.Kind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/**
 * A form field's dates and times, read from the values it writes: `2026-12-28`, `2026-12`,
 * `2026-W52`, `13:45` and `2026-12-28T13:45`. The field's min and max limit what can be picked,
 * as in Chrome and Firefox. A month or week counts whole: any day in it can be picked.
 */
object FormDates {
    private val WEEK = Regex("(\\d{4,})-W(\\d{2})")

    /** The first day [value] names for a field of [kind], or null when it names none. */
    fun firstDay(kind: Kind, value: String): LocalDate? = runCatching {
        when (kind) {
            Kind.Date -> LocalDate.parse(value)
            Kind.Month -> LocalDate.parse("$value-01")
            Kind.Week -> WEEK.matchEntire(value)!!.destructured.let { (year, week) ->
                // The 4th of January is always in week 1 of its week-based year.
                LocalDate.of(year.toInt(), 1, 4)
                    .with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, week.toLong())
                    .with(DayOfWeek.MONDAY)
            }
            Kind.DateTimeLocal -> LocalDateTime.parse(value).toLocalDate()
            Kind.Time -> null
        }
    }.getOrNull()

    /** The last day [value] names: the end of a month or week, or the day itself. */
    fun lastDay(kind: Kind, value: String): LocalDate? {
        val first = firstDay(kind, value) ?: return null
        return when (kind) {
            Kind.Month -> first.with(TemporalAdjusters.lastDayOfMonth())
            Kind.Week -> first.plusDays(6)
            else -> first
        }
    }

    /** The time in [value], for a time or date-and-time field, or null. */
    fun time(kind: Kind, value: String): LocalTime? = runCatching {
        when (kind) {
            Kind.Time -> LocalTime.parse(value)
            Kind.DateTimeLocal -> LocalDateTime.parse(value).toLocalTime()
            else -> null
        }
    }.getOrNull()

    /** Whether [day] can be picked for a field of [kind] between [min] and [max]; an empty or unreadable limit holds nothing back. */
    fun allows(kind: Kind, min: String, max: String, day: LocalDate): Boolean {
        val from = firstDay(kind, min)
        val to = lastDay(kind, max)
        return (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to))
    }

    /**
     * Whether [time] on [day] (null for a time field) is within [min] and [max]. A time field
     * whose max comes before its min wraps past midnight, as HTML says, such as 22:00 to 06:00.
     */
    fun allowsTime(kind: Kind, min: String, max: String, day: LocalDate?, time: LocalTime): Boolean {
        if (kind == Kind.DateTimeLocal && day != null) {
            val at = LocalDateTime.of(day, time)
            val from = runCatching { LocalDateTime.parse(min) }.getOrNull()
            val to = runCatching { LocalDateTime.parse(max) }.getOrNull()
            return (from == null || !at.isBefore(from)) && (to == null || !at.isAfter(to))
        }
        if (kind != Kind.Time) return true
        val from = time(kind, min)
        val to = time(kind, max)
        val afterFrom = from == null || !time.isBefore(from)
        val beforeTo = to == null || !time.isAfter(to)
        return if (from != null && to != null && to.isBefore(from)) afterFrom || beforeTo else afterFrom && beforeTo
    }
}
