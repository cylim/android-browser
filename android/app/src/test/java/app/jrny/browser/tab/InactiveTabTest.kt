package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which Tabs are Inactive Tabs (SPEC, "Inactive Tabs"). */
class InactiveTabTest {

    private val now = 100L * 24 * 60 * 60 * 1000
    private val day = 24L * 60 * 60 * 1000

    private fun tab(shownDaysAgo: Long, selected: Boolean = false, private: Boolean = false, bookmarkId: Long? = null) =
        SavedTab(TabId(1), ProfileId("1"), "https://example.com/", "", 0, selected, private, bookmarkId, shownAt = now - shownDaysAgo * day)

    @Test
    fun aTabNotShownFor14DaysIsInactive() {
        assertFalse(tab(shownDaysAgo = 13).isInactive(now))
        assertTrue(tab(shownDaysAgo = 14).isInactive(now))
    }

    @Test
    fun theShownTabAPinnedTabAndAPrivateTabNeverAre() {
        assertFalse(tab(shownDaysAgo = 30, selected = true).isInactive(now))
        assertFalse(tab(shownDaysAgo = 30, bookmarkId = 7).isInactive(now))
        assertFalse(tab(shownDaysAgo = 30, private = true).isInactive(now))
    }
}
