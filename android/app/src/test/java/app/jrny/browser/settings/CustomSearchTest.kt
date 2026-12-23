package app.jrny.browser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The person's own search engine, given by its address (SPEC, "Browsing features"). */
class CustomSearchTest {

    @Test
    fun anHttpsAddressWithOneQueryPlaceIsTaken() {
        val kagi = CustomSearch.parse("  https://kagi.com/search?q=%s ")!!
        assertEquals("https://kagi.com/search?q=%s", kagi.searchTemplate)
        assertEquals("kagi.com", kagi.label)
        // It is asked for no suggestions.
        assertNull(kagi.suggestTemplate)
        assertEquals("searx.example.org", CustomSearch.parse("https://www.searx.example.org/search?q=%s&language=all")!!.label)
        assertEquals("example.com", CustomSearch.parse("https://example.com/find/%s")!!.label)
    }

    @Test
    fun anythingElseIsRefused() {
        listOf(
            // Not https: the search would travel in the clear.
            "http://kagi.com/search?q=%s",
            "kagi.com/search?q=%s",
            "javascript:alert('%s')",
            // No place for the query, or two.
            "https://kagi.com/search",
            "https://kagi.com/search?q=%s&again=%s",
            // The query in the site's name, credentials, a space, no site.
            "https://%s.example.com/",
            "https://user:secret@kagi.com/search?q=%s",
            "https://kagi.com/search?q=%s two",
            "https:///search?q=%s",
            "",
        ).forEach { assertNull(it, CustomSearch.parse(it)) }
    }

    @Test
    fun aChoiceIsStoredByItsKeyAndReadBack() {
        SearchEngine.entries.forEach { assertEquals(it, SearchChoice.fromKey(it.key)) }
        val kagi = CustomSearch.parse("https://kagi.com/search?q=%s")!!
        assertEquals(kagi, SearchChoice.fromKey(kagi.key))
        // A key this version doesn't know, or an address it wouldn't take: none.
        assertNull(SearchChoice.fromKey("AltaVista"))
        assertNull(SearchChoice.fromKey("http://kagi.com/search?q=%s"))
        assertNull(SearchChoice.fromKey(null))
    }
}
