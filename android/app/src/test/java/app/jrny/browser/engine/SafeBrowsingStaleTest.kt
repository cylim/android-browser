package app.jrny.browser.engine

import app.jrny.browser.engine.SafeBrowsingLists.STALE_MS
import app.jrny.browser.engine.SafeBrowsingLists.stale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Settings says that Google's lists have stopped updating (SPEC, "Browsing features"). */
class SafeBrowsingStaleTest {
    private val now = 100 * STALE_MS

    @Test
    fun listsUpdatedWithinThreeDaysAreFresh() {
        assertFalse(stale(lastUpdate = now - STALE_MS, firstStart = 0, now = now))
        assertFalse(stale(lastUpdate = now - 1, firstStart = 0, now = now))
    }

    @Test
    fun listsOlderThanThreeDaysAreStale() {
        assertTrue(stale(lastUpdate = now - STALE_MS - 1, firstStart = 0, now = now))
    }

    @Test
    fun aNewInstallWaitsThreeDaysForItsFirstUpdate() {
        assertFalse(stale(lastUpdate = null, firstStart = now - STALE_MS, now = now))
        assertTrue(stale(lastUpdate = null, firstStart = now - STALE_MS - 1, now = now))
    }
}
