package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which http addresses an https visit of the Profile keeps on https (SPEC, "Secure connections"). */
class SecureBeforeTest {
    @Test
    fun aSiteOnTheWebIsTriedAtItsHttpsOrigin() {
        assertEquals("https://news.example", SecureBefore.httpsOriginOf("http://news.example/a?b=c"))
        assertEquals("https://news.example", SecureBefore.httpsOriginOf("HTTP://News.Example:80/"))
        assertEquals("https://news.example:8080", SecureBefore.httpsOriginOf("http://news.example:8080/"))
    }

    @Test
    fun devicesAndOtherAddressesAreNot() {
        assertNull(SecureBefore.httpsOriginOf("https://news.example/"))
        assertNull(SecureBefore.httpsOriginOf("http://192.168.1.1/"))
        assertNull(SecureBefore.httpsOriginOf("http://93.184.215.14/"))
        assertNull(SecureBefore.httpsOriginOf("http://[fd00::1]/"))
        assertNull(SecureBefore.httpsOriginOf("http://printer.local/"))
        assertNull(SecureBefore.httpsOriginOf("http://router/"))
        assertNull(SecureBefore.httpsOriginOf("http://localhost:8080/"))
        assertNull(SecureBefore.httpsOriginOf("http://app.localhost/"))
        assertNull(SecureBefore.httpsOriginOf("data:text/html,x"))
    }

    @Test
    fun aPrivateStoreBelongsToItsProfile() {
        val id = ProfileId("27")
        assertEquals(id, WebProfile.ownerOf(WebProfile.of(id)))
        assertEquals(id, WebProfile.ownerOf(WebProfile.privateOf(id, 3)))
        assertEquals(id, WebProfile.ownerOf(WebProfile.ephemeralOf(id, 12)))
        assertEquals(ProfileId("test-a"), WebProfile.ownerOf(WebProfile.privateOf(ProfileId("test-a"), 1)))
    }
}
