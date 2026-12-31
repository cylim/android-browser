package app.jrny.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionPermissionsTest {

    @Test
    fun anyPatternForEveryPageMeansAllSites() {
        for (pattern in listOf("<all_urls>", "*://*/*", "http://*/*", "https://*/*")) {
            val asked = ExtensionPermissions.of(emptyArray(), arrayOf(pattern, "https://example.com/*"), emptyArray())
            assertTrue(pattern, asked.allSites)
            assertEquals("no sites listed beside all of them", emptyList<String>(), asked.sites)
        }
    }

    @Test
    fun aPathOnEverySiteIsStillEverySite() {
        val asked = ExtensionPermissions.of(emptyArray(), arrayOf("https://*/api/*"), emptyArray())
        assertTrue(asked.allSites)
        assertEquals(emptyList<String>(), asked.sites)
    }

    @Test
    fun sitesAreNamedOnceWithoutSchemeWildcardOrPath() {
        val asked = ExtensionPermissions.of(
            emptyArray(),
            arrayOf("*://*.example.com/*", "https://example.com/login", "https://news.example.org:8443/*", "http://news.example.org/*", "file://*/*"),
            emptyArray(),
        )
        assertFalse(asked.allSites)
        assertEquals(listOf(ExtensionSite("example.com", subdomains = true), ExtensionSite("news.example.org", subdomains = false)), asked.sites)
    }

    @Test
    fun everySiteUnderANameARegistryHandsOutIsEverySite() {
        for (pattern in listOf("*://*.com/*", "https://*.co.uk/*", "*://*.github.io/*")) {
            val asked = ExtensionPermissions.of(emptyArray(), arrayOf("https://example.org/*", pattern), emptyArray())
            assertTrue(pattern, asked.allSites)
            assertEquals(emptyList<ExtensionSite>(), asked.sites)
        }
        // A site called com, without its subdomains, is one site.
        assertFalse(ExtensionPermissions.of(emptyArray(), arrayOf("https://com/*"), emptyArray()).allSites)
    }

    @Test
    fun aPatternThatIsntForWebPagesNamesNoSite() {
        assertNull(ExtensionPermissions.siteOf("file://*/*"))
        assertNull(ExtensionPermissions.siteOf("moz-extension://*/*"))
        assertNull(ExtensionPermissions.siteOf("https://*/*"))
        assertNull(ExtensionPermissions.siteOf("https://*./*"))
    }

    @Test
    fun sendingNothingListsNothing() {
        val asked = ExtensionPermissions.of(arrayOf("tabs", "tabs", "storage"), emptyArray(), arrayOf("none"))
        assertEquals(listOf("tabs", "storage"), asked.permissions)
        assertEquals(emptyList<String>(), asked.dataCollection)
    }

    @Test
    fun `a websocket pattern names its site, or every site`() {
        assertTrue(ExtensionPermissions.of(emptyArray(), arrayOf("wss://*/*"), emptyArray()).allSites)
        assertTrue(ExtensionPermissions.of(emptyArray(), arrayOf("ws://*/*"), emptyArray()).allSites)
        val one = ExtensionPermissions.of(emptyArray(), arrayOf("ws://chat.example.com/*", "wss://*.example.org/socket"), emptyArray())
        assertEquals(false, one.allSites)
        assertEquals(listOf(ExtensionSite("chat.example.com", subdomains = false), ExtensionSite("example.org", subdomains = true)), one.sites)
        // A scheme that names no web site still names none.
        assertEquals(emptyList<ExtensionSite>(), ExtensionPermissions.of(emptyArray(), arrayOf("file:///*", "moz-extension://x/*"), emptyArray()).sites)
    }
}
