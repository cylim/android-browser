package app.jrny.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PageBarTest {
    @Test
    fun noBarTakesThePlaceOfABarWithUndo() {
        for (undo in PageBar.entries.filter { it.undo }) {
            for (other in PageBar.entries.filter { !it.undo }) {
                assertEquals("$undo with $other", undo, PageBar.shown(setOf(undo, other)))
            }
        }
    }

    @Test
    fun aMovedLinksRuleOfferWaitsForTheMovesUndo() {
        assertEquals(PageBar.Undo, PageBar.shown(setOf(PageBar.RuleOffer, PageBar.Undo)))
        assertEquals(PageBar.RuleOffer, PageBar.shown(setOf(PageBar.RuleOffer)))
    }

    @Test
    fun listensControlsShowOverAnOfferThatWaitsForAnAnswer() {
        for (offer in listOf(PageBar.Translation, PageBar.Update, PageBar.CookieOffer)) {
            assertEquals("Listen with $offer", PageBar.Listen, PageBar.shown(setOf(offer, PageBar.Listen)))
        }
        assertEquals(PageBar.FileSaved, PageBar.shown(setOf(PageBar.FileSaved, PageBar.Listen)))
    }

    @Test
    fun withNoBarNoneShows() {
        assertEquals(null, PageBar.shown(emptySet()))
    }
}
