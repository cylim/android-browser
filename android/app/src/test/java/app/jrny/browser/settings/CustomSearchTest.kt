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
        // Its keyword is the first word of its site.
        assertEquals("kagi", kagi.keyword)
        assertEquals("wikipedia", CustomSearch.parse("https://en.wikipedia.org/w/index.php?search=%s")!!.keyword)
    }

    @Test
    fun anEngineOfTheirOwnSuggestsOnlyFromItsOwnSite() {
        val searx = CustomSearch.of("https://searx.example.org/search?q=%s", " sx ", "https://suggest.example.org/autocompleter?q=%s")!!
        assertEquals("sx", searx.keyword)
        assertEquals("https://suggest.example.org/autocompleter?q=%s", searx.suggestTemplate)
        assertNull(CustomSearch.of("https://kagi.com/search?q=%s", "k")!!.suggestTemplate)
        listOf(
            // Suggestions from another site would tell it what is typed.
            CustomSearch.of("https://kagi.com/search?q=%s", "k", "https://tracker.example/s?q=%s"),
            CustomSearch.of("https://kagi.com/search?q=%s", "k", "http://kagi.com/s?q=%s"),
            CustomSearch.of("https://kagi.com/search?q=%s", "k", "https://kagi.com/s"),
            // A keyword is one word, not too long, and never starts with the built-in engines' @.
            CustomSearch.of("https://kagi.com/search?q=%s", ""),
            CustomSearch.of("https://kagi.com/search?q=%s", "two words"),
            CustomSearch.of("https://kagi.com/search?q=%s", "@kagi"),
            CustomSearch.of("https://kagi.com/search?q=%s", "k".repeat(CustomSearch.MAX_KEYWORD + 1)),
        ).forEach { assertNull(it) }
    }

    @Test
    fun storedEnginesComeBackWithoutTwoUnderOneKeywordOrAddress() {
        val kagi = StoredSearch("https://kagi.com/search?q=%s", "k")
        val stored = listOf(
            kagi,
            StoredSearch("https://kagi.com/search?q=%s", "kagi"),
            StoredSearch("https://other.example/?q=%s", "K"),
            StoredSearch("http://bad.example/?q=%s", "b"),
            StoredSearch("https://searx.example.org/?q=%s", "sx", "https://searx.example.org/ac?q=%s"),
        )
        assertEquals(listOf("k", "sx"), StoredSearch.searches(stored, null).map { it.keyword })
        assertEquals(stored.last(), StoredSearch.of(StoredSearch.searches(stored, null).last()))
        // A version that kept one engine of their own stored only its address, as the chosen engine.
        val before = StoredSearch.applyTo(Settings(), "https://kagi.com/search?q=%s", emptyList())
        assertEquals(listOf(CustomSearch.parse("https://kagi.com/search?q=%s")), before.customSearches)
        assertEquals(before.customSearches.single(), before.searchEngine)
        val chosen = StoredSearch.applyTo(Settings(), "https://kagi.com/search?q=%s", stored)
        assertEquals("k", chosen.searchEngine.keyword)
        assertEquals(SearchEngine.Bing, StoredSearch.applyTo(Settings(), "Bing", stored).searchEngine)
        assertEquals(SearchEngine.Google, StoredSearch.applyTo(Settings(), "http://bad.example/?q=%s", stored).searchEngine)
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
