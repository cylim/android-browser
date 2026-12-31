package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.PageSettings
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Global Privacy Control and tracking parameters (SPEC, "Global Privacy Control", "Tracking
 * parameters"). A tapped link losing them is in LinksUiTest: it needs the page on screen.
 */
@RunWith(AndroidJUnit4::class)
class TrackingSignalsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() = onMain {
        tabs.forEach(Tab::destroy)
        gpc(true)
    }

    @Test
    fun pagesAreToldNotToSellOrShareDataUnlessThePersonTurnsItOffButPrivateTabsAlwaysAre() {
        TestServer(mapOf("/" to "<title>gpc</title>"), loopback = true).use { server ->
            onMain { gpc(true) }
            val tab = open(WebProfile.of(ProfileId("test-gpc")), server.url("/"))
            assertEquals("true", runInPage(tab, "navigator.globalPrivacyControl"))
            assertEquals("the header", listOf("Sec-GPC: 1"), signalsTo(server))

            onMain { gpc(false) }
            val off = open(WebProfile.of(ProfileId("test-gpc")), server.url("/"))
            assertEquals("false", runInPage(off, "navigator.globalPrivacyControl"))
            assertEquals("the header, turned off", emptyList<String>(), signalsTo(server))
            val private = open(WebProfile.privateOf(ProfileId("test-gpc"), 1), server.url("/"))
            assertEquals("true", runInPage(private, "navigator.globalPrivacyControl"))
            assertEquals("the header of a Private Tab", listOf("Sec-GPC: 1"), signalsTo(server))
        }
    }

    /** The Global Privacy Control lines of the last request for the page. */
    private fun signalsTo(server: TestServer) = server.headers.last { it.first == "/" }.second.filter { it.startsWith("Sec-GPC", ignoreCase = true) }

    @Test
    fun aRedirectLosesItsClickIdsButKeepsTheRest() {
        // The server answers only the address without the click id.
        val pages = mapOf("/r" to "redirect:/target?gclid=abc&id=7", "/target?id=7" to "<title>target</title>")
        TestServer(pages, loopback = true).use { server ->
            val tab = open(WebProfile.of(ProfileId("test-strip-redirect")), server.url("/r"))
            assertEquals("target", onMain { tab.title })
            assertEquals(server.url("/target?id=7"), onMain { tab.url })
        }
    }

    @Test
    fun aLoadThePageStartsByItselfLosesItsClickIdsButKeepsTheRest() {
        // The server answers only the address without the click id.
        val pages = mapOf(
            // Something in the engine already drops most click ids, fbclid among them, by a redirect of
            // its own (seen 2026-12-28 with uBlock Origin installed). mkt_tok gets through it.
            "/start" to "<title>start</title><script>setTimeout(() => location = '/target?mkt_tok=abc&id=7', 300)</script>",
            "/target?id=7" to "<title>target</title>",
        )
        TestServer(pages, loopback = true).use { server ->
            val tab = open(WebProfile.of(ProfileId("test-strip-script")), server.url("/start"))
            await("the page's own load") { !tab.isLoading && tab.title == "target" }
            assertEquals(server.url("/target?id=7"), onMain { tab.url })
            assertEquals(0, server.requests.count { it.first.startsWith("/target?mkt_tok") })
        }
    }

    /**
     * A form the page sends by itself to an address with a click id keeps its method and its
     * body: the load isn't restarted without them.
     */
    @Test
    fun aPostFormToAnAddressWithAClickIdKeepsItsBody() {
        val pages = mapOf(
            "/form" to "<title>form</title><form method=post action='/landing?mkt_tok=abc&id=7'><input name=f value=typed></form>" +
                "<script>setTimeout(() => document.forms[0].submit(), 300)</script>",
            "/landing?mkt_tok=abc&id=7" to "<title>landed</title>",
            "/landing?id=7" to "<title>landed</title>",
        )
        TestServer(pages, loopback = true).use { server ->
            val tab = open(WebProfile.of(ProfileId("test-strip-post")), server.url("/form"))
            await("the form's load") { !tab.isLoading && tab.title == "landed" }
            val landing = server.bodies.filter { it.first.startsWith("/landing") }
            assertEquals(listOf("POST" to "f=typed"), landing.map { it.second to it.third })
        }
    }

    /** A load restarted without its click ids still names the page it came from, as the page's referrer policy allows. */
    @Test
    fun aLoadRestartedWithoutItsClickIdsKeepsItsReferrer() {
        val go = "<script>setTimeout(() => location = '/target?mkt_tok=abc&id=7', 300)</script>"
        val pages = mapOf(
            "/start" to "<title>start</title>$go",
            "/quiet" to "<title>quiet</title><meta name=referrer content=no-referrer>$go",
            "/target?id=7" to "<title>target</title>",
        )
        TestServer(pages, loopback = true).use { server ->
            val tab = open(WebProfile.of(ProfileId("test-strip-referrer")), server.url("/start"))
            await("the page's own load") { !tab.isLoading && tab.title == "target" }
            assertEquals(listOf(server.url("/start")), server.referrers.filter { it.first == "/target?id=7" }.map { it.second })

            // A page that sends no referrer still sends none.
            val quiet = open(WebProfile.of(ProfileId("test-strip-referrer")), server.url("/quiet"))
            await("the quiet page's own load") { !quiet.isLoading && quiet.title == "target" }
            assertEquals(listOf(server.url("/start"), ""), server.referrers.filter { it.first == "/target?id=7" }.map { it.second })
        }
    }

    private fun open(profile: WebProfile, url: String): Tab {
        val tab = onMain { Tab(context, profile).also { tabs += it; it.load(url) } }
        await("loaded $url") { !tab.isLoading && tab.title.isNotEmpty() }
        return tab
    }

    private fun gpc(on: Boolean) =
        Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false, globalPrivacyControl = on))
}
