package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Finding open Tabs by what is typed (SPEC, "Tab search"). */
class TabSearchTest {

    private fun tab(id: Long, url: String?, title: String = "") = SavedTab(TabId(id), ProfileId("1"), url, title, scrollY = 0, selected = false)

    private val invoice = tab(1, "https://billing.example.com/invoices/42", "Invoice 42")
    private val github = tab(2, "https://github.com/okapi", "Okapi on GitHub")
    private val mail = tab(3, "https://mail.example.com/", "Inbox (3)")
    private val empty = tab(4, null)
    private val all = listOf(invoice, github, mail, empty)

    @Test
    fun tabsAreFoundByTitleAndSiteBestMatchFirst() {
        assertEquals(listOf(invoice), TabSearch.find("invoice", all))
        // The site that starts with the text first, then a word of a title, then text inside one.
        val digital = tab(5, "https://example.org/", "Digital")
        assertEquals(listOf(github, digital), TabSearch.find("git", listOf(digital, github)))
        val settings = tab(6, "https://example.net/", "Mail settings")
        assertEquals(listOf(mail, settings), TabSearch.find("mail", listOf(settings, invoice, mail)))
        // Alike, in the list's order.
        assertEquals(listOf(invoice, mail), TabSearch.find("example", listOf(invoice, mail)))
        // A Tab without a page has nothing to find, and blank text finds nothing.
        assertEquals(emptyList<SavedTab>(), TabSearch.find("new", all))
        assertEquals(emptyList<SavedTab>(), TabSearch.find("  ", all))
    }

    @Test
    fun theListKeepsItsOrderAndBlankTextKeepsEveryTab() {
        assertEquals(listOf(invoice, mail), TabSearch.filter("example", all))
        assertEquals(all, TabSearch.filter(" ", all))
        assertEquals(emptyList<SavedTab>(), TabSearch.filter("nothing like it", all))
    }
}
