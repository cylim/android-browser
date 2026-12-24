package app.jrny.browser.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** The address typed for a bookmark is read as the address field reads it (SPEC, "Pinned Tabs"). */
class BookmarkAddressTest {

    @Test
    fun webAddressesAreTakenAndAnythingElseIsNot() {
        assertEquals("https://example.com/a", BookmarkAddress.parse("https://example.com/a"))
        assertEquals("http://example.com/new", BookmarkAddress.parse("  example.com/new "))
        assertEquals(null, BookmarkAddress.parse("two words"))
        assertEquals(null, BookmarkAddress.parse(""))
        assertEquals(null, BookmarkAddress.parse("ftp://example.com/"))
        assertEquals(null, BookmarkAddress.parse("javascript:alert(1)"))
        assertEquals(null, BookmarkAddress.parse("https://user:secret@example.com/"))
        assertEquals(null, BookmarkAddress.parse("user:secret@example.com"))
    }
}
