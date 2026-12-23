package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.PageSettings
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.ui.connectionOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * HTTPS-First, and "Only secure connections" with its way past for one site (SPEC, "Secure
 * connections"). The site without https is [TestServer] on 127.0.0.1, reached by a name, [HOST],
 * as a site on the web is. The test for HTTPS-First needs the network.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class SecureConnectionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @Before
    fun nameTheServer() = onMain {
        Engine.runtime(context)
        GeckoPreferenceController.setGeckoPref("network.dns.localDomains", HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        Unit
    }

    @After
    fun cleanUp() = onMain {
        tabs.forEach(Tab::destroy)
        httpsOnly(false)
        GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
        Unit
    }

    @Test
    fun anHttpAddressOpensOverHttpsWhenTheSiteHasIt() {
        val tab = newTab("test-https-first")
        onMain { tab.load("http://example.com/") }
        await("upgraded to https", timeoutMs = 30_000) { !tab.isLoading && tab.url == "https://example.com/" && tab.title.isNotBlank() }
        await("the address field's lock", timeoutMs = 10_000) { connectionOf(tab.url, tab.security) == PageSecurity.Connection.Secure }
    }

    @Test
    fun aSiteWithoutHttpsStillOpensOverHttp() {
        TestServer(mapOf("/page" to "<title>plain http</title>"), loopback = true).use { server ->
            val tab = newTab("test-http-fallback")
            val address = named(server.url("/page"))
            onMain { tab.load(address) }
            await("http page", timeoutMs = 30_000) { !tab.isLoading && tab.url == address && tab.title == "plain http" }
            // The address field marks the fallback as not secure, whatever the try over https reported.
            assertEquals(PageSecurity.Connection.NotSecure, onMain { connectionOf(tab.url, tab.security) })
            assertNotEquals(PageSecurity.Connection.Secure, onMain { tab.security?.connection })
        }
    }

    @Test
    fun onlySecureConnectionsRefusesHttpUntilThePersonContinuesForThatSiteInThatProfile() {
        TestServer(mapOf("/page" to "<title>plain http</title>"), loopback = true).use { server ->
            onMain { httpsOnly(true) }
            val tab = newTab("test-https-only-a")
            val address = named(server.url("/page"))
            assertRefused(tab, address)

            onMain { tab.continueOverHttp() }
            await("opened over http", timeoutMs = 30_000) { !tab.isLoading && tab.url == address && tab.title == "plain http" }

            // Another Profile, and the Profile's Private Tabs, still get the error page.
            assertRefused(newTab("test-https-only-b"), address)
            assertRefused(onMain { Tab(context, WebProfile.privateOf(ProfileId("test-https-only-a"), 1)).also { tabs += it } }, address)
        }
    }

    /**
     * Loads [address] in [tab] and checks that its page doesn't open: the engine tries https,
     * which takes a few seconds against a server that only speaks http, and then gives up.
     */
    private fun assertRefused(tab: Tab, address: String) {
        onMain { tab.load(address) }
        await("loading", timeoutMs = 30_000) { tab.isLoading || tab.title.isNotEmpty() }
        await("refused", timeoutMs = 30_000) { !tab.isLoading }
        Thread.sleep(1_000)
        assertEquals("the page didn't open", "", onMain { tab.title })
    }

    private fun httpsOnly(on: Boolean) =
        Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false, httpsOnly = on))

    /** [url] on the server, with the server's name in place of its address. */
    private fun named(url: String): String = url.replace("127.0.0.1", HOST)

    private fun newTab(profileId: String): Tab = onMain {
        Tab(context, WebProfile.of(ProfileId(profileId))).also { tabs += it }
    }

    private companion object {
        const val HOST = "okapi-http.test"
    }
}
