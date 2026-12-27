package app.jrny.browser.engine

/**
 * When the quiet check for extension updates is due (SPEC, "Extensions"): a day after the last
 * check that reached every extension's server. After a check that failed, the next waits 1 hour,
 * then 6, then 24 for each failure after, so a server that is gone isn't asked again each time
 * the app comes to the front.
 */
object UpdateChecks {
    const val HOUR_MS = 60L * 60 * 1000
    const val DAY_MS = 24 * HOUR_MS

    /** How long a check waits after [failures] failed ones in a row. */
    fun wait(failures: Int): Long = when {
        failures <= 0 -> 0
        failures == 1 -> HOUR_MS
        failures == 2 -> 6 * HOUR_MS
        else -> DAY_MS
    }

    /**
     * Whether a check is due at [now], [lastReached] being the time of the last check that reached
     * every server and [lastFailed] that of the last of the [failures] failed ones since.
     */
    fun due(now: Long, lastReached: Long, lastFailed: Long, failures: Int): Boolean =
        now - lastReached > DAY_MS && now - lastFailed >= wait(failures)
}
