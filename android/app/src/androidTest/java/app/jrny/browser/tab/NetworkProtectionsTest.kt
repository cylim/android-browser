package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * The engine's defaults Okapi relies on, so that an engine update or a preference added later
 * can't undo them unseen (SPEC, "Data protection"): WebRTC hides the device's addresses, a page
 * can't reach the person's own network, and another site gets only a page's origin as referrer.
 * Pages are served on 127.0.0.1 under names, [SITE] and [OTHER], as sites on the web are.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class NetworkProtectionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val servers = mutableListOf<TestServer>()
    private lateinit var tab: Tab

    @Before
    fun nameTheServers() = onMain {
        Engine.runtime(context)
        GeckoPreferenceController.setGeckoPref("network.dns.localDomains", "$SITE,$OTHER", GeckoPreferenceController.PREF_BRANCH_USER)
        tab = Tab(context, WebProfile.of(ProfileId("test-network-protections-${System.nanoTime()}")))
    }

    @After
    fun cleanUp() {
        onMain {
            tab.destroy()
            GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
            GeckoPreferenceController.clearGeckoUserPref(PUBLIC_OVERRIDE)
        }
        servers.forEach(TestServer::close)
    }

    @Test
    fun webRtcGivesPagesNoAddressOfTheDevice() {
        val page = server(
            "/" to "<title>waiting</title><script>" +
                "const found = []; const pc = new RTCPeerConnection({ iceServers: [] });" +
                "pc.createDataChannel('x');" +
                "pc.onicecandidate = e => { if (e.candidate) { if (e.candidate.candidate) found.push(e.candidate.candidate.split(' ')[4]) }" +
                " else document.title = 'found ' + found.join(',') };" +
                "pc.createOffer().then(o => pc.setLocalDescription(o));" +
                "</script>",
        )
        onMain { tab.load(named(page.url("/"), SITE)) }
        await("candidates gathered", timeoutMs = 20_000) { tab.title.startsWith("found ") }
        val addresses = onMain { tab.title }.removePrefix("found ").split(',').filter(String::isNotEmpty)
        assertTrue("no host candidate at all", addresses.isNotEmpty())
        assertTrue("a page saw an address: $addresses", addresses.all { it.endsWith(".local") })
    }

    @Test
    fun aPageOnTheWebCantReachThePersonsOwnNetwork() {
        val device = server("/data" to "script:'reached'")
        val page = server(
            "/" to "<title>waiting</title><script>" +
                "fetch('${device.url("/data")}', { mode: 'no-cors' }).then(() => document.title = 'reached', () => document.title = 'refused')" +
                "</script>",
        )
        // The page's server counts as a site on the web; the other is on the device, as a router would be on the network.
        onMain { GeckoPreferenceController.setGeckoPref(PUBLIC_OVERRIDE, page.url("").removePrefix("http://"), GeckoPreferenceController.PREF_BRANCH_USER) }
        onMain { tab.load(page.url("/")) }
        await("fetch answered", timeoutMs = 20_000) { tab.title == "reached" || tab.title == "refused" }
        assertEquals("refused", onMain { tab.title })
        assertTrue(device.requests.none { it.first == "/data" })
    }

    @Test
    fun anotherSiteGetsOnlyThePagesOriginAsReferrer() {
        val other = server("/pixel.gif" to "script:")
        val page = server("/article?id=secret" to "<title>article</title><img src=\"${named(other.url("/pixel.gif"), OTHER)}\">")
        val address = named(page.url("/article?id=secret"), SITE)
        onMain { tab.load(address) }
        await("image asked for", timeoutMs = 20_000) { other.referrers.any { it.first == "/pixel.gif" } }
        assertEquals(address.substringBefore("/article") + "/", other.referrers.first { it.first == "/pixel.gif" }.second)
    }

    private fun server(vararg pages: Pair<String, String>) = TestServer(mapOf(*pages), loopback = true).also { servers += it }

    private fun named(url: String, name: String) = url.replace("127.0.0.1", name)

    private companion object {
        const val SITE = "okapi-site.test"
        const val OTHER = "okapi-other.test"
        const val PUBLIC_OVERRIDE = "network.lna.address_space.public.override"
    }
}
