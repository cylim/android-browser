package app.jrny.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContactLinksTest {
    @Test
    fun anEmailLinkGivesItsAddressWithoutSchemeOrFields() {
        assertEquals(ContactLink.Email("ada@example.com"), ContactLink.of("mailto:ada@example.com"))
        assertEquals(ContactLink.Email("ada@example.com"), ContactLink.of("MAILTO:ada@example.com?subject=Hi&body=there"))
        assertEquals(ContactLink.Email("ada lovelace@example.com"), ContactLink.of("mailto:ada%20lovelace@example.com"))
        assertEquals(ContactLink.Email("a@x.org,b@y.org"), ContactLink.of("mailto:a@x.org,b@y.org"))
    }

    @Test
    fun aPhoneLinkGivesItsNumber() {
        assertEquals(ContactLink.Phone("+1-555-0100"), ContactLink.of("tel:+1-555-0100"))
        assertEquals(ContactLink.Phone("+44 20 7946 0000"), ContactLink.of("tel:+44%2020%207946%200000"))
        assertEquals(ContactLink.Phone("+1-555-0100"), ContactLink.of("tel:+1-555-0100;ext=22"))
    }

    @Test
    fun otherLinksAndEmptyOnesAreNone() {
        assertNull(ContactLink.of("https://example.com/mailto:x"))
        assertNull(ContactLink.of("mailto:"))
        assertNull(ContactLink.of("mailto:?subject=x"))
        assertNull(ContactLink.of("sms:+15550100"))
        assertEquals(ContactLink.Email("50%off@example.com"), ContactLink.of("mailto:50%off@example.com"))
    }
}
