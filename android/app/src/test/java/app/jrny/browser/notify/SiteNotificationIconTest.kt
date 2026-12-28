package app.jrny.browser.notify

import app.jrny.browser.site.SiteOrigin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which icon addresses a site's notification may have fetched (SPEC, "Web notifications"). */
class SiteNotificationIconTest {
    private val news = SiteOrigin.of("https://news.example")!!
    private val router = SiteOrigin.of("http://192.168.1.1")!!

    @Test
    fun theSiteItselfOrHttpsOnTheWeb() {
        assertTrue(SiteNotificationIcon.fetchable("https://news.example/icon.png", news))
        assertTrue(SiteNotificationIcon.fetchable("https://cdn.example/icon.png", news))
        // A device on the person's network may show its own icon.
        assertTrue(SiteNotificationIcon.fetchable("http://192.168.1.1/icon.png", router))
    }

    @Test
    fun neitherHttpFromAnotherSiteNorTheLocalNetwork() {
        assertFalse(SiteNotificationIcon.fetchable("http://cdn.example/icon.png", news))
        assertFalse(SiteNotificationIcon.fetchable("https://192.168.1.1/cgi?reboot=1", news))
        assertFalse(SiteNotificationIcon.fetchable("https://[fd00::1]/icon.png", news))
        assertFalse(SiteNotificationIcon.fetchable("https://printer.local/icon.png", news))
        assertFalse(SiteNotificationIcon.fetchable("https://router/icon.png", news))
        assertFalse(SiteNotificationIcon.fetchable("ftp://news.example/icon.png", news))
    }
}
