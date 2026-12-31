package app.jrny.browser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomepageTest {
    @Test
    fun `an address typed for the home page opens as the address bar would open it`() {
        assertEquals("http://example.com", Settings.homepage(" example.com "))
        assertEquals("https://intranet/start", Settings.homepage("https://intranet/start"))
        assertEquals("http://nas:8080", Settings.homepage("nas:8080"))
        assertEquals("http://wiki.acme", Settings.homepage("wiki.acme"))
    }

    @Test
    fun `a search, another scheme, a name before the host or an endless address is no home page`() {
        assertNull(Settings.homepage("news today"))
        assertNull(Settings.homepage("intranet"))
        assertNull(Settings.homepage("javascript:alert(1)"))
        assertNull(Settings.homepage("file:///sdcard/start.html"))
        assertNull(Settings.homepage("admin:secret@router.example"))
        assertNull(Settings.homepage("https://admin@router.example/"))
        assertNull(Settings.homepage(""))
        assertNull(Settings.homepage("https://example.com/" + "a".repeat(Settings.MAX_HOMEPAGE)))
        // A web address keeps its @ in the path.
        assertEquals("https://example.com/@me", Settings.homepage("https://example.com/@me"))
    }
}
