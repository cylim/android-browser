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

            onMain { gpc(false) }
            val off = open(WebProfile.of(ProfileId("test-gpc")), server.url("/"))
            assertEquals("false", runInPage(off, "navigator.globalPrivacyControl"))
            val private = open(WebProfile.privateOf(ProfileId("test-gpc"), 1), server.url("/"))
            assertEquals("true", runInPage(private, "navigator.globalPrivacyControl"))
        }
    }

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

    private fun open(profile: WebProfile, url: String): Tab {
        val tab = onMain { Tab(context, profile).also { tabs += it; it.load(url) } }
        await("loaded $url") { !tab.isLoading && tab.title.isNotEmpty() }
        return tab
    }

    private fun gpc(on: Boolean) =
        Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false, globalPrivacyControl = on))
}
