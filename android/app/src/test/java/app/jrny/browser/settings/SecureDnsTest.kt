package app.jrny.browser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecureDnsTest {
    @Test
    fun `off uses no resolver, and a provider uses its own`() {
        assertNull(SecureDns().address)
        assertEquals("https://dns.quad9.net/dns-query", SecureDns(DnsProvider.Quad9).address)
    }

    @Test
    fun `a custom resolver needs an https address with a host`() {
        assertEquals("https://dns.example/dns-query", SecureDns(DnsProvider.Custom, " https://dns.example/dns-query ").address)
        assertNull(SecureDns(DnsProvider.Custom, "http://dns.example/dns-query").address)
        assertNull(SecureDns(DnsProvider.Custom, "dns.example").address)
        assertNull(SecureDns(DnsProvider.Custom, "https:///dns-query").address)
        assertNull(SecureDns(DnsProvider.Custom, "").address)
    }
}
