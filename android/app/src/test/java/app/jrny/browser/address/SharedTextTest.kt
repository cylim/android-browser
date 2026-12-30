package app.jrny.browser.address

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedTextTest {

    @Test
    fun theOneAddressInAMessageOpens() {
        assertEquals(SharedText.Link("https://youtu.be/abc"), SharedText.of("Watch this: https://youtu.be/abc."))
        assertEquals(SharedText.Link("https://example.com/a?b=1"), SharedText.of("  https://example.com/a?b=1\n"))
        assertEquals(SharedText.Link("http://example.com"), SharedText.of("example.com"))
    }

    @Test
    fun otherTextIsSearchedForOnOneLine() {
        assertEquals(SharedText.Search("okapi browser"), SharedText.of("okapi\n  browser"))
        // Two addresses: which one was meant isn't known.
        assertEquals(SharedText.Search("https://a.example and https://b.example"), SharedText.of("https://a.example and https://b.example"))
        assertEquals(SharedText.MAX_SEARCH, (SharedText.of("x".repeat(5_000)) as SharedText.Search).text.length)
    }

    @Test
    fun nothingAndSchemesThatArentTheWebOpenNothing() {
        assertEquals(null, SharedText.of("   "))
        assertEquals(null, SharedText.of(null))
        // Never loaded. Text is searched for, but a file's, a page's in full or a script's address is neither loaded nor searched for.
        assertEquals(null, SharedText.of("javascript:alert(1)"))
        assertEquals(null, SharedText.of("data:text/html;base64,PGgxPlNlY3JldCBub3RlPC9oMT4="))
        assertEquals(SharedText.Search("data: what is it"), SharedText.of("data: what is it"))
        // Links inside a script or a page don't make it a message: neither the link opens nor the text is searched for.
        assertEquals(null, SharedText.of("javascript:location='https://evil.example/x'"))
        assertEquals(null, SharedText.of("javascript:(function(){var s=document.createElement('script');s.src='https://a.example/x.js';location='https://b.example/'})()"))
        assertEquals(null, SharedText.of("data:text/html,<a href=https://a.example>a</a>"))
        assertEquals(null, SharedText.of("data:text/html,<a href=https://a.example>a</a> <a href=https://b.example>b</a> secret"))
        assertEquals(null, SharedText.of("file:///sdcard/notes.txt?from=https://a.example"))
        assertEquals(null, SharedText.of("file:///data/data/app.jrny.browser/databases/jrny.db"))
        assertEquals(null, SharedText.of("content://media/external/file/12"))
    }
}
