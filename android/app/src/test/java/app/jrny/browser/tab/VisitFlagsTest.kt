package app.jrny.browser.tab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.GeckoSession.HistoryDelegate

/** Which visits the engine reports make a link show as visited: the pages the history keeps. */
class VisitFlagsTest {
    @Test
    fun onlyAPageShownInTheTabThatIsNoRedirectStopOrErrorCounts() {
        assertTrue(VisitedLinks.isPage(HistoryDelegate.VISIT_TOP_LEVEL))
        assertTrue(VisitedLinks.isPage(HistoryDelegate.VISIT_TOP_LEVEL or HistoryDelegate.VISIT_REDIRECT_TEMPORARY))
        assertFalse(VisitedLinks.isPage(0))
        assertFalse(VisitedLinks.isPage(HistoryDelegate.VISIT_TOP_LEVEL or HistoryDelegate.VISIT_REDIRECT_SOURCE))
        assertFalse(VisitedLinks.isPage(HistoryDelegate.VISIT_TOP_LEVEL or HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT))
        assertFalse(VisitedLinks.isPage(HistoryDelegate.VISIT_TOP_LEVEL or HistoryDelegate.VISIT_UNRECOVERABLE_ERROR))
    }
}
