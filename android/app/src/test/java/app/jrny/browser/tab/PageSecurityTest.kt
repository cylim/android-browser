package app.jrny.browser.tab

import app.jrny.browser.tab.PageSecurity.Connection
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozilla.geckoview.GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_BLOCKED
import org.mozilla.geckoview.GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_LOADED
import org.mozilla.geckoview.GeckoSession.ProgressDelegate.SecurityInformation.CONTENT_UNKNOWN

class PageSecurityTest {

    @Test
    fun anHttpsPageWithNothingOverHttpIsSecure() {
        assertEquals(Connection.Secure, PageSecurity.connectionOf(true, CONTENT_UNKNOWN, CONTENT_UNKNOWN))
        // Blocked mixed content never reached the page.
        assertEquals(Connection.Secure, PageSecurity.connectionOf(true, CONTENT_BLOCKED, CONTENT_BLOCKED))
    }

    @Test
    fun anHttpPageIsNotSecure() {
        assertEquals(Connection.NotSecure, PageSecurity.connectionOf(false, CONTENT_UNKNOWN, CONTENT_UNKNOWN))
    }

    @Test
    fun httpImagesInAnHttpsPageMakeItPartlySecure() {
        assertEquals(Connection.PartlySecure, PageSecurity.connectionOf(false, CONTENT_LOADED, CONTENT_UNKNOWN))
        assertEquals(Connection.PartlySecure, PageSecurity.connectionOf(true, CONTENT_LOADED, CONTENT_BLOCKED))
    }

    @Test
    fun anHttpScriptInAnHttpsPageMakesItNotSecure() {
        assertEquals(Connection.NotSecure, PageSecurity.connectionOf(true, CONTENT_LOADED, CONTENT_LOADED))
    }
}
