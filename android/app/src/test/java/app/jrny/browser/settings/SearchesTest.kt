package app.jrny.browser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Searching with an engine other than the chosen one, by its keyword or this once (ADR 0015). */
class SearchesTest {
    private val kagi = CustomSearch.of("https://kagi.com/search?q=%s", "k")!!
    private val searches = Searches(SearchEngine.DuckDuckGo, listOf(kagi))

    @Test
    fun aKeywordAndASpaceSearchThatEngine() {
        assertEquals("https://kagi.com/search?q=red+pandas", searches.toAddress("  k red pandas "))
        assertEquals("https://kagi.com/search?q=cats", searches.toAddress("K cats"))
        assertEquals("https://www.bing.com/search?q=cats", searches.toAddress("@bing cats"))
        assertEquals(Searches.Keyworded(kagi, "red pandas"), searches.keyworded("k red pandas"))
        // Without a space after it, or anything to search for, it is no keyword.
        assertEquals("https://duckduckgo.com/?q=kittens", searches.toAddress("kittens"))
        assertEquals("https://duckduckgo.com/?q=k", searches.toAddress("k"))
        assertNull(searches.toAddress("k   "))
        // Addresses go where they go.
        assertEquals("https://example.com", searches.toAddress("https://example.com"))
    }

    @Test
    fun textShapedLikeCredentialsGoesToNoEngine() {
        assertNull(searches.toAddress("k user:secret@example.com"))
        assertNull(searches.toAddress("@bing https://user:secret@example.com"))
        assertNull(searches.searchWith(kagi, "user:secret@example.com"))
        assertNull(searches.searchWith(kagi, "  "))
        assertEquals("https://www.qwant.com/?q=cats+and+dogs", searches.searchWith(SearchEngine.Qwant, " cats and dogs "))
    }

    @Test
    fun everyEngineHasItsOwnKeyword() {
        val keywords = searches.all.map { it.keyword.lowercase() }
        assertEquals(keywords.distinct(), keywords)
        SearchEngine.entries.forEach { assertEquals(it.name, true, it.keyword.startsWith("@")) }
    }
}
