package app.jrny.browser.tab

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestCertificate
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.CertificateExceptions
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.InsecureSites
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

    /** Loads [address] in [tab] and waits for its error page: no page, no request served. */
    private fun assertRefused(tab: Tab, address: String) {
        onMain { tab.load(address) }
        runCatching { await("refused", timeoutMs = 30_000) { tab.loadError != null && !tab.isLoading } }.onFailure {
            throw AssertionError("not refused: title=${onMain { tab.title }} loading=${onMain { tab.isLoading }} url=${onMain { tab.url }} requests=${server.requests.size}", it)
        }
        assertEquals(ErrorPages.Kind.Insecure, onMain { tab.loadError })
        assertEquals("", onMain { tab.title })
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

    @Test
    fun aPublicSiteOrOneWithHstsGetsNoWayPast() {
        val tab = newTab(WebProfile.of(ProfileId("test-cert-public")))
        for (host in listOf(PUBLIC, HSTS)) {
            assertRefused(tab, server.url("/").replace("127.0.0.1", host))
            onMain { tab.showCertificateDetails() }
            Thread.sleep(1_000)
            assertNull(onMain { tab.certificateAsk })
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
