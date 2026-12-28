package app.jrny.browser.engine

/**
 * When the quiet daily check for extension updates runs (SPEC, "Extensions"). A check that
 * reached every extension's server is due again a day later. One that failed, such as for an
 * extension whose update server is gone, is tried again after 1 hour, then 6, then every 24, not
 * at each return to the app. Once checks have failed for [TELL_AFTER_MS], the person is told
 * once, until a check gets through again.
 *
 * Times are milliseconds since the epoch; 0 is never.
 */
data class UpdateChecks(
    /** The last check that reached every server. */
    val lastSuccess: Long = 0,
    /** Checks that failed in a row since then. */
    val failures: Int = 0,
    /** The last check that failed. */
    val lastFailure: Long = 0,
    /** The first of the checks that failed in a row. */
    val firstFailure: Long = 0,
    /** Whether the person was told that checks keep failing. */
    val told: Boolean = false,
) {
    fun due(now: Long): Boolean =
        if (failures == 0) now - lastSuccess >= DAY_MS else now - lastFailure >= BACKOFF_MS[minOf(failures, BACKOFF_MS.size) - 1]

    fun succeeded(now: Long) = UpdateChecks(lastSuccess = now)

    /** After a check failed at [now]. */
    fun failed(now: Long) = copy(failures = failures + 1, lastFailure = now, firstFailure = if (failures == 0) now else firstFailure)

    /** Whether a quiet check that failed should tell the person now: once checks have failed for days. */
    fun shouldTell(): Boolean = failures > 0 && !told && lastFailure - firstFailure >= TELL_AFTER_MS

    companion object {
        const val HOUR_MS = 60L * 60 * 1000
        const val DAY_MS = 24 * HOUR_MS
        val BACKOFF_MS = listOf(HOUR_MS, 6 * HOUR_MS, DAY_MS)
        const val TELL_AFTER_MS = 3 * DAY_MS
    }
}
