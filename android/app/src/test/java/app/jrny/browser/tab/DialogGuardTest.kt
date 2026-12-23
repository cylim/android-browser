package app.jrny.browser.tab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogGuardTest {

    private var clock = 0L
    private val guard = DialogGuard { clock }

    /** Shows a dialog from [site], answers it [after] milliseconds later, and says whether it offered to stop. */
    private fun dialog(site: String = "scam.example", after: Long = 100, restored: Boolean = false): Boolean {
        val offered = guard.shows(site, restored)
        clock += after
        guard.ended()
        return offered
    }

    @Test
    fun theThirdDialogInARowOffersToStopThem() {
        assertEquals(listOf(false, false, true, true), List(4) { dialog() })
    }

    @Test
    fun timeSpentReadingADialogDoesntBreakTheRow() {
        // Each takes 10 seconds to read, but the next comes as soon as it is answered.
        assertEquals(listOf(false, false, true), List(3) { dialog(after = 10_000) })
    }

    @Test
    fun aPauseAfterADialogStartsTheCountAgain() {
        dialog()
        dialog()
        clock += 3_001
        assertFalse(dialog())
    }

    @Test
    fun anotherSiteStartsTheCountAgain() {
        dialog()
        dialog()
        assertFalse(dialog(site = "other.example"))
    }

    @Test
    fun aRestoredPageOffersToStopAtOnce() {
        assertTrue(dialog(restored = true))
    }

    @Test
    fun aStoppedSiteIsRefusedUntilAnotherSitesPageStarts() {
        guard.block("scam.example")
        assertTrue(guard.refuses("scam.example"))
        assertFalse(guard.refuses("other.example"))
        // Reloading the page, or another page of the site, keeps them stopped.
        guard.pageStarted("scam.example")
        assertTrue(guard.refuses("scam.example"))
        guard.pageStarted("other.example")
        assertFalse(guard.refuses("scam.example"))
    }
}
