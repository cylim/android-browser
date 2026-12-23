package app.jrny.browser.notify

import app.jrny.browser.profile.ProfileId
import app.jrny.browser.site.SiteOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationSourceTest {
    /** How the engine names a session context in an origin: `gvctx` and the id's bytes in hex. */
    private fun context(id: String) = "gvctx" + id.toByteArray().joinToString("") { "%02x".format(it) }

    @Test
    fun aProfilesNotificationNamesItsProfileAndSite() {
        // As GeckoView 162 gave it on the emulator, for the Profile with id 1.
        val origin = "http://spike808636560791.localhost:37521^geckoViewUserContextId=gvctx6a726e792d70726f66696c652d31"
        val source = NotificationSource.of(origin)
        assertEquals(ProfileId("1"), source?.profile)
        assertEquals(SiteOrigin.of("http://spike808636560791.localhost:37521"), source?.site)
        assertEquals(ProfileId("27"), NotificationSource.of("https://mail.example^geckoViewUserContextId=${context("jrny-profile-27")}")?.profile)
    }

    @Test
    fun nothingElseNamesAProfile() {
        // A Private Tab's store, the engine's own default store, and private browsing.
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=${context("jrny-private-1-1")}"))
        assertNull(NotificationSource.of("https://a.example"))
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=${context("jrny-profile-1")}&privateBrowsingId=1"))
        // Malformed: odd or wrong hex, another prefix, another id, another scheme.
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=gvctx6a7"))
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=gvctxzz"))
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=${context("jrny-profile-1").removePrefix("gvctx")}"))
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=${context("jrny-profile-1x")}"))
        assertNull(NotificationSource.of("https://a.example^geckoViewUserContextId=${context("jrny-profile-")}"))
        assertNull(NotificationSource.of("moz-extension://abc^geckoViewUserContextId=${context("jrny-profile-1")}"))
        assertNull(NotificationSource.of(null))
    }
}
