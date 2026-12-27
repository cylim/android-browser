package app.jrny.browser.engine

import app.jrny.browser.engine.UpdateChecks.DAY_MS
import app.jrny.browser.engine.UpdateChecks.HOUR_MS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateChecksTest {
    private val start = 1_000 * DAY_MS

    @Test
    fun aCheckIsDueADayAfterTheLastOneThatReachedEveryServer() {
        assertFalse(UpdateChecks.due(start + DAY_MS - 1, lastReached = start, lastFailed = 0, failures = 0))
        assertTrue(UpdateChecks.due(start + DAY_MS + 1, lastReached = start, lastFailed = 0, failures = 0))
        // Never checked before.
        assertTrue(UpdateChecks.due(start, lastReached = 0, lastFailed = 0, failures = 0))
    }

    @Test
    fun afterAFailedCheckTheNextWaitsLongerEachTimeUpToADay() {
        val failedAt = start + 2 * DAY_MS
        for ((failures, wait) in listOf(1 to HOUR_MS, 2 to 6 * HOUR_MS, 3 to DAY_MS, 10 to DAY_MS)) {
            assertFalse("$failures", UpdateChecks.due(failedAt + wait - 1, lastReached = start, lastFailed = failedAt, failures = failures))
            assertTrue("$failures", UpdateChecks.due(failedAt + wait, lastReached = start, lastFailed = failedAt, failures = failures))
        }
    }
}
