package app.jrny.browser.tab

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.DeviceAuthority
import app.jrny.browser.TestCertificate
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.CertificateExceptions
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.InsecureSites
import app.jrny.browser.engine.PageSettings
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.ui.connectionOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController
import java.util.concurrent.atomic.AtomicReference

/**
 * A site whose certificate the engine can't trust doesn't open, and only a device of the
 * person's own gets a way past it, in two steps, for one Profile's store until the app ends
 * (SPEC, "Error pages"). The site is [TestServer] over TLS on 127.0.0.1, with a certificate it
 * signs itself, as a router's or a NAS's is.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class CertificatesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()
    private val server = TestServer(mapOf("/" to "<title>router</title>"), loopback = true, tls = true)

    @Before
    fun nameTheServer() = onMain {
        Engine.runtime(context)
        // A public name, and one under .dev, which every browser keeps to HTTPS only (HSTS preload).
        GeckoPreferenceController.setGeckoPref("network.dns.localDomains", "$PUBLIC,$HSTS", GeckoPreferenceController.PREF_BRANCH_USER)
        Unit
    }

    @After
    fun cleanUp() {
        onMain {
            tabs.forEach(Tab::destroy)
            GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
        }
        server.close()
    }

    private fun newTab(profile: WebProfile): Tab = onMain { Tab(context, profile).also { tabs += it } }

    /**
     * Loads [address] in [tab] and waits for its error page: no page, no request served. [tab]
     * shows no error page yet: a Tab shows a new address at once, and its error page of the
     * address before stays until the load starts, so this check would pass on that one.
     */
    private fun assertRefused(tab: Tab, address: String) {
        onMain { tab.load(address) }
        runCatching { await("refused", timeoutMs = 30_000) { tab.url == address && tab.loadError != null && !tab.isLoading } }.onFailure {
            throw AssertionError("not refused: title=${onMain { tab.title }} loading=${onMain { tab.isLoading }} url=${onMain { tab.url }} requests=${server.requests.size}", it)
        }
        assertEquals(ErrorPages.Kind.Insecure, onMain { tab.loadError })
        assertEquals("", onMain { tab.title })
    }

    /**
     * A device of your own that also asks for a certificate that identifies the person still
     * shows its certificate's details, and once let through, the page loads when the person picks
     * none, as on a device with no certificate installed, where Android's chooser closes at once.
     */
    @Test
    fun aDeviceThatAsksForAClientCertificateShowsDetailsAndLoadsWithoutOne() {
        TestServer(mapOf("/" to "<title>router</title>"), loopback = true, tls = true, clientAuth = true).use { asking ->
            val tab = newTab(WebProfile.of(ProfileId("test-cert-client")))
            onMain { tab.load(asking.url("/")) }
            await("refused", timeoutMs = 30_000) { tab.loadError != null && !tab.isLoading }
            onMain { tab.showCertificateDetails() }
            await("details", timeoutMs = 20_000) { tab.certificateAsk != null }
            onMain { tab.acceptCertificate() }
            await("the site asks for a certificate", timeoutMs = 30_000) { tab.clientCertificate != null }
            onMain {
                tab.clientCertificate!!.choose(null)
                tab.closeClientCertificate()
            }
            await("opened without one", timeoutMs = 30_000) { !tab.isLoading && tab.title == "router" }

            // The engine keeps that answer for the site: a new connection asks the person nothing.
            onMain { tab.load(asking.url("/again")) }
            await("loaded again", timeoutMs = 30_000) { !tab.isLoading && tab.url == asking.url("/again") }
            assertNull(onMain { tab.clientCertificate })

            // Clearing the store forgets it, so the site's next ask goes to the person again.
            val profile = WebProfile.of(ProfileId("test-cert-client"))
            onMain { Engine.clearContext(context, profile.name) }
            Thread.sleep(2_000)
            val port = asking.url("/").substringAfterLast(':').trimEnd('/').toInt()
            val allowed = AtomicReference<Boolean>()
            onMain { CertificateExceptions.allow(profile, "127.0.0.1", port, TestCertificate.certificate) { allowed.set(it) } }
            await("let through again") { allowed.get() != null }
            onMain { tab.load(asking.url("/after-clear")) }
            await("the site asks again", timeoutMs = 30_000) { tab.clientCertificate != null }
            onMain {
                tab.clientCertificate!!.choose(null)
                tab.closeClientCertificate()
            }
        }
    }

    /**
     * "Trust certificates installed on this device" hands the engine the authorities installed in
     * Android's settings: a site one of them vouches for is refused while the setting is off, as it
     * is at first, and loads as secure once it is on (SPEC, "Connection security"). Needs
     * the test authority of [DeviceAuthority] given and installed, as android/device-authority-test.sh does.
     */
    @Test
    fun aSiteAnAuthorityOnTheDeviceVouchesForLoadsOnlyWithTheSetting() {
        DeviceAuthority.assumeInstalled()
        assertFalse(app.jrny.browser.settings.Settings().trustDeviceCertificates)
        val vouched = TestServer(mapOf("/" to "<title>vouched</title>"), loopback = true, tls = true, sockets = DeviceAuthority::serverSockets)
        fun trust(on: Boolean) = onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false, deviceCertificates = on)) }
        try {
            trust(false)
            assertFalse(onMain { Engine.runtime(context).settings.enterpriseRootsEnabled })
            val refused = newTab(WebProfile.of(ProfileId("test-cert-device-off")))
            onMain { refused.load(vouched.url("/")) }
            await("refused", timeoutMs = 30_000) { refused.loadError != null && !refused.isLoading }
            assertEquals(ErrorPages.Kind.Insecure, onMain { refused.loadError })
            assertTrue(vouched.requests.isEmpty())

            trust(true)
            assertTrue(onMain { Engine.runtime(context).settings.enterpriseRootsEnabled })
            // The engine gathers the device's authorities on its own thread once the setting is on.
            val tab = newTab(WebProfile.of(ProfileId("test-cert-device-on")))
            for (attempt in 1..10) {
                onMain { tab.load(vouched.url("/")) }
                runCatching { await("tried", timeoutMs = 30_000) { !tab.isLoading && (tab.loadError != null || tab.title == "vouched") } }.onFailure {
                    throw AssertionError("attempt $attempt: title=${onMain { tab.title }} loading=${onMain { tab.isLoading }} error=${onMain { tab.loadError }} url=${onMain { tab.url }} requests=${vouched.requests}", it)
                }
                if (onMain { tab.title } == "vouched") break
                Thread.sleep(1_000)
            }
            assertEquals("vouched", onMain { tab.title })
            assertNull(onMain { tab.loadError })
            // The engine tells the connection's security on its own, after the page's title at times.
            await("security known") { tab.security != null }
            assertEquals(PageSecurity.Connection.Secure, onMain { connectionOf(tab.url, tab.security) })
            assertEquals(DeviceAuthority.site, onMain { tab.security?.certificate })
        } finally {
            trust(false)
            vouched.close()
        }
    }

    @Test
    fun anUntrustedCertificateIsRefusedAndAuthoritiesOnTheDeviceArentTrusted() {
        assertFalse(onMain { Engine.runtime(context).settings.enterpriseRootsEnabled })
        val tab = newTab(WebProfile.of(ProfileId("test-cert-refused")))
        assertRefused(tab, server.url("/"))
        // The handshake failed: the server never got a request.
        assertTrue(server.requests.isEmpty())
        assertEquals(null, onMain { tab.certificateAsk })
    }

    /**
     * A public site, and one with HSTS, show what is wrong with the certificate and the engine's
     * error code, as Firefox's error page does, but no way past: Continue lets nothing through.
     */
    @Test
    fun aPublicSiteOrOneWithHstsGetsNoWayPast() {
        for (host in listOf(PUBLIC, HSTS)) {
            // A Tab of its own for each site, as assertRefused needs.
            val tab = newTab(WebProfile.of(ProfileId("test-cert-public")))
            assertRefused(tab, server.url("/").replace("127.0.0.1", host))
            onMain { tab.showCertificateDetails() }
            await("details for $host", timeoutMs = 20_000) { tab.certificateAsk != null }
            val asked = onMain { tab.certificateAsk!! }
            assertFalse("$host got a way past", asked.canContinue)
            assertTrue("$host: ${asked.problems}", CertificateExceptions.Problem.SelfSigned in asked.problems)
            assertTrue("$host: no error code", asked.code.isNotEmpty())
            onMain { tab.acceptCertificate() }
            Thread.sleep(1_000)
            assertEquals(ErrorPages.Kind.Insecure, onMain { tab.loadError })
        }
        // The engine refuses an exception for a host with HSTS, even when asked.
        val answer = AtomicReference<Boolean>()
        val port = server.url("/").substringAfterLast(':').trimEnd('/').toInt()
        val encoded = Base64.encodeToString(TestCertificate.certificate.encoded, Base64.NO_WRAP)
        onMain { InsecureSites.allowCertificate(HSTS, port, WebProfile.of(ProfileId("test-cert-public")), encoded) { answer.set(it) } }
        await("engine answered") { answer.get() != null }
        assertFalse(answer.get())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aDeviceOfYourOwnOpensAfterDetailsAndContinueInThatProfileOnlyAndIsNeverSecure() {
        val profile = WebProfile.of(ProfileId("test-cert-own"))
        val tab = newTab(profile)
        val address = server.url("/")
        assertRefused(tab, address)
        // Reload asks for the page again in place of its error page, so Back still has nowhere to go.
        onMain { tab.reload() }
        Thread.sleep(2_000)
        await("refused again", timeoutMs = 30_000) { tab.loadError != null && !tab.isLoading }
        assertFalse(onMain { tab.canGoBack })

        // The first step shows what is wrong; nothing goes through before the second.
        onMain { tab.showCertificateDetails() }
        await("details") { tab.certificateAsk != null }
        val ask = onMain { tab.certificateAsk }!!
        assertEquals(TestCertificate.certificate, ask.certificate)
        assertEquals("127.0.0.1", ask.host)
        assertTrue(CertificateExceptions.Problem.SelfSigned in ask.problems)
        assertTrue(ask.problems.any { it is CertificateExceptions.Problem.WrongSite })
        assertTrue(server.requests.isEmpty())

        onMain { tab.acceptCertificate() }
        await("opened", timeoutMs = 30_000) { !tab.isLoading && tab.title == "router" }
        await("marked") { tab.security != null }
        assertTrue(onMain { tab.security!!.exception })
        assertEquals(PageSecurity.Connection.NotSecure, onMain { connectionOf(tab.url, tab.security) })
        // The page took the error page's place: Back doesn't lead to the error page again.
        assertFalse(onMain { tab.canGoBack })

        // Another Profile, and the Profile's own Private Tabs, still get the error page, and
        // send the device nothing: the engine would let its certificate through everywhere.
        // Requests for the device's page: its icon may still come in for the Tab that opened it.
        fun served() = server.requests.count { it.first == "/" }
        val served = served()
        val otherTab = newTab(WebProfile.of(ProfileId("test-cert-other")))
        assertRefused(otherTab, address)
        val privateTab = newTab(WebProfile.privateOf(ProfileId("test-cert-own"), 1))
        assertRefused(privateTab, address)
        assertEquals(served, served())
        // Each gets its own way past, in two steps, and reading the certificate for the details
        // sends the device nothing either, though the engine would now let the handshake through.
        onMain { privateTab.showCertificateDetails() }
        await("private details") { privateTab.certificateAsk != null }
        onMain { otherTab.showCertificateDetails() }
        await("other Profile's details") { otherTab.certificateAsk != null }
        assertEquals(TestCertificate.certificate, onMain { otherTab.certificateAsk!!.certificate })
        Thread.sleep(500)
        assertEquals("requests: ${server.requests}", served, served())
    }

    /**
     * The exceptions given end when the built-in extension stops, a Private Tab's too, which the
     * engine keeps apart: the guard that keeps them to their Profile stops with it.
     */
    @Test
    fun theExceptionsEndWhenTheBuiltInExtensionStops() {
        val run = System.nanoTime()
        val address = server.url("/")
        val tab = newTab(WebProfile.of(ProfileId("test-cert-stop-$run")))
        val privateTab = newTab(WebProfile.privateOf(ProfileId("test-cert-stop-$run"), 1))
        for (it in listOf(tab, privateTab)) {
            assertRefused(it, address)
            onMain { it.showCertificateDetails() }
            await("details") { it.certificateAsk != null }
            onMain { it.acceptCertificate() }
            await("opened", timeoutMs = 30_000) { !it.isLoading && it.title == "router" }
        }
        val controller = onMain { Engine.runtime(context).webExtensionController }
        val bridge = java.util.concurrent.LinkedBlockingQueue<org.mozilla.geckoview.WebExtension>()
        onMain { controller.list().accept({ all -> all.orEmpty().firstOrNull { it.id == app.jrny.browser.engine.PageBridge.ID }?.let(bridge::add) }, {}) }
        val extension = bridge.poll(10, java.util.concurrent.TimeUnit.SECONDS)!!
        val stopped = java.util.concurrent.LinkedBlockingQueue<org.mozilla.geckoview.WebExtension>()
        onMain { controller.disable(extension, org.mozilla.geckoview.WebExtensionController.EnableSource.APP).accept({ stopped.add(it!!) }, {}) }
        val disabled = stopped.poll(15, java.util.concurrent.TimeUnit.SECONDS)!!
        try {
            // Neither exception holds any more. With no guard watching, a picture from the device
            // on a normal page and on a Private Tab's page of another Profile meets the engine's
            // refusal, so the device sees neither request.
            fun picture(name: String) = "<title>$name</title><img src='${server.url("/$name.png")}' onload='document.title=\"loaded\"' onerror='document.title=\"failed\"'>"
            TestServer(mapOf("/stop-other" to picture("stop-other"), "/stop-private" to picture("stop-private"))).use { pages ->
                for ((store, name) in listOf(WebProfile.of(ProfileId("test-cert-stop-other-$run")) to "stop-other", WebProfile.privateOf(ProfileId("test-cert-stop-other-$run"), 1) to "stop-private")) {
                    val page = newTab(store)
                    onMain { page.load(pages.url("/$name")) }
                    await("$name page done", timeoutMs = 30_000) { !page.isLoading && (page.title == "loaded" || page.title == "failed") }
                }
                Thread.sleep(1_000)
                assertTrue("a request reached the device: ${server.requests}", server.requests.none { it.first == "/stop-other.png" || it.first == "/stop-private.png" })
            }
        } finally {
            val started = java.util.concurrent.LinkedBlockingQueue<Any>()
            onMain { controller.enable(disabled, org.mozilla.geckoview.WebExtensionController.EnableSource.APP).accept({ started.add(Unit) }, { started.add(Unit) }) }
            started.poll(15, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    /**
     * A picture from the excepted device, on a page of the Profile that let it through, loads; on
     * a page of another Profile or of a Private Tab, the request never goes out.
     */
    @Test
    fun anotherProfilesPageCantLoadFromTheExceptedDevice() {
        val profile = WebProfile.of(ProfileId("test-cert-pictures"))
        val tab = newTab(profile)
        val address = server.url("/")
        assertRefused(tab, address)
        onMain { tab.showCertificateDetails() }
        await("details") { tab.certificateAsk != null }
        onMain { tab.acceptCertificate() }
        await("opened", timeoutMs = 30_000) { !tab.isLoading && tab.title == "router" }

        fun picture(name: String) = "<title>$name</title><img src='${server.url("/$name.png")}' onload='document.title=\"loaded\"' onerror='document.title=\"failed\"'>"
        TestServer(mapOf("/own" to picture("own"), "/other" to picture("other"), "/private" to picture("private"))).use { pages ->
            fun show(store: WebProfile, name: String): String {
                val page = newTab(store)
                onMain { page.load(pages.url("/$name")) }
                await("$name page done", timeoutMs = 30_000) { !page.isLoading && (page.title == "loaded" || page.title == "failed") }
                return onMain { page.title }.orEmpty()
            }
            show(WebProfile.of(ProfileId("test-cert-pictures-other")), "other")
            show(WebProfile.privateOf(ProfileId("test-cert-pictures"), 1), "private")
            assertTrue("no request from elsewhere: ${server.requests}", server.requests.none { it.first == "/other.png" || it.first == "/private.png" })
            // The Profile's own page asks for it. The server answers with no picture.
            show(profile, "own")
            await("own picture asked for") { server.requests.any { it.first == "/own.png" } }
        }
    }

    private companion object {
        const val PUBLIC = "router.okapi-test.com"
        const val HSTS = "nas.dev"
    }
}
