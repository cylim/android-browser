package app.jrny.browser.engine

import app.jrny.browser.engine.UpdateChecks.Companion.DAY_MS
import app.jrny.browser.engine.UpdateChecks.Companion.HOUR_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the quiet check for extension updates runs again (SPEC, "Extensions"). */
class UpdateChecksTest {
    private val start = 1_000_000_000_000L

    @Test
    fun aCheckThatGotThroughIsDueADayLater() {
        val checks = UpdateChecks().succeeded(start)
        assertFalse(checks.due(start + DAY_MS - 1))
        assertTrue(checks.due(start + DAY_MS))
    }

    @Test
    fun aFailingCheckBacksOffAnHourThenSixThenADay() {
        var now = start
        var checks = UpdateChecks().succeeded(now - DAY_MS).failed(now)
        for (wait in listOf(HOUR_MS, 6 * HOUR_MS, DAY_MS, DAY_MS)) {
            // Each return to the app before the wait is over checks nothing.
            assertFalse(checks.due(now + wait - 1))
            assertTrue(checks.due(now + wait))
            now += wait
            checks = checks.failed(now)
        }
        assertEquals(5, checks.failures)
    }

    @Test
    fun checksThatFailForThreeDaysAreToldOnceUntilOneGetsThrough() {
        var checks = UpdateChecks().failed(start)
        checks = checks.failed(start + HOUR_MS).failed(start + 7 * HOUR_MS).failed(start + 31 * HOUR_MS).failed(start + 55 * HOUR_MS)
        assertFalse("not yet three days", checks.shouldTell())
        checks = checks.failed(start + 79 * HOUR_MS)
        assertTrue(checks.shouldTell())
        checks = checks.copy(told = true).failed(start + 103 * HOUR_MS)
        assertFalse("told once", checks.shouldTell())
        // A check that gets through starts over: the next run of failures is told again.
        checks = checks.succeeded(start + 104 * HOUR_MS)
        assertEquals(UpdateChecks(lastSuccess = start + 104 * HOUR_MS), checks)
        assertFalse(checks.shouldTell())
    }
}
