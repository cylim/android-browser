package app.jrny.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only a device on the person's own network or device gets a way past a refused certificate (SPEC, "Error pages"). */
class CertificateExceptionsTest {
    @Test
    fun privateLoopbackAndLinkLocalAddressesAndLocalNamesAreLocal() {
        listOf(
            "192.168.1.1", "10.0.0.138", "172.16.0.1", "172.31.255.254", "127.0.0.1", "169.254.10.2",
            "[fd12:3456::1]", "fe80::1", "::1", "nas", "router.local", "fritz.box.lan", "printer.home.arpa", "nas.internal", "NAS.LOCAL.",
        ).forEach { assertTrue(it, CertificateExceptions.local(it)) }
    }

    @Test
    fun publicAddressesAndNamesArent() {
        listOf(
            "8.8.8.8", "172.32.0.1", "192.169.1.1", "100.64.0.1", "1.1.1.1", "[2001:db8::1]", "example.com", "bank.example",
            "router.asus.com", "local.example.com", "192.168.1.1.example.com", "", "xn--nas.com", "nas_box", "999.1.1.1",
        ).forEach { assertFalse(it, CertificateExceptions.local(it)) }
    }
}
