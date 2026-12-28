package app.jrny.browser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenSearchTest {
    private fun description(urls: String, root: String = "OpenSearchDescription") =
        """<?xml version="1.0" encoding="UTF-8"?>
        <$root xmlns="http://a9.com/-/spec/opensearch/1.1/" xmlns:moz="http://www.mozilla.org/2006/browser/search/">
          <ShortName>Wiki</ShortName>
          $urls
        </$root>""".toByteArray()

    private fun parse(urls: String, page: String = "https://en.wiki.org/wiki/Okapi", described: String = "https://en.wiki.org/opensearch.xml") =
        OpenSearch.parse(description(urls), described, page)

    @Test
    fun aWikisDescriptionGivesItsSearchAndSuggestionsAddresses() {
        val engine = parse(
            """<Url type="text/html" method="get" template="https://en.wiki.org/w/index.php?title=Special:Search&amp;search={searchTerms}"/>
               <Url type="application/x-suggestions+json" template="https://en.wiki.org/w/api.php?action=opensearch&amp;search={searchTerms}&amp;namespace=0"/>""",
        )!!
        assertEquals("https://en.wiki.org/w/index.php?title=Special:Search&search=%s", engine.searchTemplate)
        assertEquals("https://en.wiki.org/w/api.php?action=opensearch&search=%s&namespace=0", engine.suggestTemplate)
        assertEquals("wiki", engine.keyword)
    }

    /** The keyword comes from the engine's own name when that is one word, else from its site. */
    @Test
    fun theKeywordIsTheEnginesOwnNameWhenThatIsOneWord() {
        assertEquals("walk", OpenSearch.keywordOf("Walk Search"))
        assertEquals("wiki", OpenSearch.keywordOf(" Wiki\u200E "))
        assertNull(OpenSearch.keywordOf("Search the Walk site"))
        assertNull(OpenSearch.keywordOf("@walk"))
        assertNull(OpenSearch.keywordOf(""))
        val engine = OpenSearch.parse(
            description("""<Url type="text/html" template="https://127.0.0.1/s?q={searchTerms}"/>""").let { String(it).replace("<ShortName>Wiki</ShortName>", "<ShortName>Walk Search</ShortName>").toByteArray() },
            described = "https://127.0.0.1/opensearch.xml",
            page = "https://127.0.0.1/",
        )!!
        assertEquals("walk", engine.keyword)
    }

    @Test
    fun aRelativeTemplateWithParamsAndOptionalValuesBecomesOneAddress() {
        val engine = parse(
            """<Url type="text/html" template="/search?q={searchTerms}&amp;page={startPage?}&amp;enc={inputEncoding}">
                 <Param name="source" value="okapi"/>
               </Url>""",
        )!!
        assertEquals("https://en.wiki.org/search?q=%s&page=&enc=UTF-8&source=okapi", engine.searchTemplate)
        assertNull(engine.suggestTemplate)
    }

    @Test
    fun suggestionsFromAnotherSiteAreLeftOut() {
        val engine = parse(
            """<Url type="text/html" template="https://en.wiki.org/s?q={searchTerms}"/>
               <Url type="application/x-suggestions+json" template="https://suggest.elsewhere.example/s?q={searchTerms}"/>""",
        )!!
        assertNull(engine.suggestTemplate)
    }

    @Test
    fun whatOkapiCannotSearchWithIsRefused() {
        // Another site than the page's.
        assertNull(parse("""<Url type="text/html" template="https://evil.example/s?q={searchTerms}"/>"""))
        // http, POST, no query, an unknown required value, no html address.
        assertNull(parse("""<Url type="text/html" template="http://en.wiki.org/s?q={searchTerms}"/>""", described = "http://en.wiki.org/o.xml"))
        assertNull(parse("""<Url type="text/html" method="POST" template="https://en.wiki.org/s?q={searchTerms}"/>"""))
        assertNull(parse("""<Url type="text/html" template="https://en.wiki.org/s"/>"""))
        assertNull(parse("""<Url type="text/html" template="https://en.wiki.org/s?q={searchTerms}&amp;geo={geo:box}"/>"""))
        assertNull(parse("""<Url type="application/x-suggestions+json" template="https://en.wiki.org/s?q={searchTerms}"/>"""))
        // Not a description.
        assertNull(OpenSearch.parse(description("""<Url type="text/html" template="https://en.wiki.org/s?q={searchTerms}"/>""", root = "Feed"), "https://en.wiki.org/o.xml", "https://en.wiki.org/"))
        assertNull(OpenSearch.parse("not xml".toByteArray(), "https://en.wiki.org/o.xml", "https://en.wiki.org/"))
    }

    @Test
    fun aDocumentTypeIsNeverRead() {
        val xml = """<?xml version="1.0"?>
            <!DOCTYPE OpenSearchDescription [<!ENTITY x SYSTEM "file:///etc/hosts">]>
            <OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/"><Url type="text/html" template="https://en.wiki.org/s?q={searchTerms}&amp;x=&x;"/></OpenSearchDescription>"""
        assertNull(OpenSearch.parse(xml.toByteArray(), "https://en.wiki.org/o.xml", "https://en.wiki.org/"))
    }

    @Test
    fun aDescriptionOverItsLimitIsNotRead() {
        val big = description("""<Url type="text/html" template="https://en.wiki.org/s?q={searchTerms}"/>""" + " ".repeat(OpenSearch.MAX_BYTES))
        assertNull(OpenSearch.parse(big, "https://en.wiki.org/o.xml", "https://en.wiki.org/"))
    }

    @Test
    fun aSiteHasItsEngineOnceOneSearchesOnAnyOfItsHosts() {
        val search = SiteSearch("example.com", { "Example" }, { null })
        assertEquals(false, search.addedTo(listOfNotNull(CustomSearch.of("https://other.org/?q=%s", "other"))))
        assertEquals(true, search.addedTo(listOfNotNull(CustomSearch.of("https://search.example.com/?q=%s", "ex"))))
    }

    @Test
    fun theNameAPageGivesItsEngineShowsOnOneLineWithoutTurningTheTextAroundIt() {
        assertEquals("Walk Search", OpenSearch.cleanName("  Walk\n\tSearch "))
        // Right-to-left overrides and other invisible marks go.
        assertEquals("Google", OpenSearch.cleanName("\u202EGoo\u200Bgle\u202C"))
        assertEquals("", OpenSearch.cleanName(" "))
        val long = OpenSearch.cleanName("x".repeat(100))
        assertEquals(OpenSearch.MAX_NAME, long.length)
        assertTrue(long.endsWith("…"))
    }
}
