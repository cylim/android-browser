package app.jrny.browser.tab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which addresses Android 17 keeps from an app without its local network permission (SPEC, "Data protection"). */
class LocalNetworkTest {
    @Test
    fun privateAddressesAndLocalNamesAreOnTheLocalNetwork() {
        for (host in listOf("10.0.2.2", "172.16.0.1", "172.31.255.254", "192.168.1.1", "169.254.10.20", "[fd12::1]", "fe80::1", "printer.local", "nas.lan", "router.home.arpa", "router")) {
            assertTrue(host, LocalNetwork.isLocal(host))
        }
    }

    @Test
    fun publicAddressesAndThisDeviceAreNot() {
        for (host in listOf("example.com", "8.8.8.8", "172.32.0.1", "192.169.0.1", "11.0.0.1", "127.0.0.1", "localhost", "app.localhost", "[2001:db8::1]", "10.0.0", "1.2.3.400", "", null)) {
            assertFalse(host.toString(), LocalNetwork.isLocal(host))
        }
    }
}
