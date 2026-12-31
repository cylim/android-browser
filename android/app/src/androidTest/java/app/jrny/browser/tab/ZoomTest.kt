package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A site's zoom (SPEC, "Zoom") is the engine's full zoom, which the built-in extension sets for
 * each page as it starts. A page sees it in `devicePixelRatio`, which full zoom scales, and
 * reports it in its title.
 */
@RunWith(AndroidJUnit4::class)
class ZoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val page = "<meta name=\"viewport\" content=\"width=device-width\"><title>-</title>" +
        "<script>setInterval(() => { document.title = 'ratio ' + devicePixelRatio.toFixed(3) }, 200)</script><p>Okapi</p>"
    private val zoomed = TestServer(mapOf("/" to page))
    private val other = TestServer(mapOf("/" to page))
    private val zoomedSite = SiteOrigin.of(zoomed.url("/"))!!
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() {
        onMain { tabs.forEach(Tab::destroy) }
        zoomed.close()
        other.close()
    }

    private fun tab(profile: WebProfile = WebProfile.of(ProfileId("test-zoom-${System.nanoTime()}")), zoomFor: (SiteOrigin) -> Int? = { null }): Tab =
        onMain { Tab(context, profile, zoomFor = zoomFor).also(tabs::add) }

    /** The page's `devicePixelRatio`, once it has said it. */
    private fun ratio(tab: Tab): Double {
        await("the page says its ratio", timeoutMs = 20_000) { tab.title.startsWith("ratio ") }
        Thread.sleep(600)
        return onMain { tab.title }.removePrefix("ratio ").toDouble()
    }

    /** Waits for the page's ratio to be [expected], within the 10% that the engine's rounding to whole app units takes. */
    private fun awaitRatio(tab: Tab, expected: Double) =
        await("ratio $expected", timeoutMs = 10_000) { tab.title.removePrefix("ratio ").toDoubleOrNull()?.let { Math.abs(it / expected - 1) < 0.1 } == true }

    @Test
    fun aSitesZoomScalesItsPagesAndLeavesOtherSitesAlone() {
        val plain = tab()
        onMain { plain.load(zoomed.url("/")) }
        val normal = ratio(plain)

        val tab = tab { if (it == zoomedSite) 200 else null }
        onMain { tab.load(zoomed.url("/")) }
        awaitRatio(tab, normal * 2)
        assertEquals(200, onMain { tab.zoom })

        // The engine keeps the zoom from page to page: another site's page gets its own again.
        onMain { tab.load(other.url("/")) }
        await("the other site's page") { tab.url == other.url("/") && !tab.isLoading }
        awaitRatio(tab, normal)
        assertEquals(100, onMain { tab.zoom })
    }

    @Test
    fun aPrivateTabsChoiceReachesTheShownPageAtOnceAndOnlyThatTab() {
        val id = ProfileId("test-zoom-${System.nanoTime()}")
        val tab = tab(WebProfile.privateOf(id, 1))
        onMain { tab.load(zoomed.url("/")) }
        val normal = ratio(tab)
        onMain { tab.setZoom(zoomedSite, 150) }
        awaitRatio(tab, normal * 1.5)
        assertEquals(150, onMain { tab.zoom })

        val another = tab(WebProfile.privateOf(id, 1))
        onMain { another.load(zoomed.url("/")) }
        awaitRatio(another, normal)
    }
}
