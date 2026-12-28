package app.jrny.browser.site

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Protected content (DRM) is the site's to ask for and the person's to answer, as in Firefox
 * (SPEC, "Site permissions and Site settings"): the site's ask names it, "Block" refuses it and is
 * kept, so the site's next ask gets no prompt.
 */
@RunWith(AndroidJUnit4::class)
class ProtectedContentTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    /**
     * Asks for a key system as it loads; its title says how that went. The emulator has no
     * Widevine, so the page asks for ClearKey, for which the engine asks the app the same way.
     */
    private val page = "<title>-</title><script>" +
        "navigator.requestMediaKeySystemAccess('org.w3.clearkey', [{initDataTypes: ['keyids'], audioCapabilities: [{contentType: 'audio/mp4; codecs=\\\"mp4a.40.2\\\"'}]}])" +
        ".then(() => document.title = 'granted', e => document.title = 'refused ' + e.name)</script>"
    private val server = TestServer(mapOf("/" to page), loopback = true)
    private val site = "drm${System.nanoTime()}.localhost"
    private val address = server.url("/").replace("127.0.0.1", site)
    private lateinit var browser: BrowserState
    private var opened = 0

    @Before
    fun setUp() {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
    }

    @After
    fun cleanUp() {
        val profile = browser.activeProfile.value!!
        compose.runOnUiThread { SiteOrigin.of(address)?.let { browser.resetSiteSetting(profile, it, SiteSetting.ProtectedContent) } }
        server.close()
    }

    private fun asking() = compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().isNotEmpty()

    private fun open(): Tab {
        val address = this.address + "#" + opened++
        compose.runOnUiThread { browser.openIncomingLink(address) }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.takeIf { it.url == address }?.let(browser::tabFor) }
            tab != null
        }
        return tab!!
    }

    @Test
    fun theSiteAsksAndABlockIsKept() {
        val first = open()
        runCatching { compose.waitUntil(20_000) { asking() } }.onFailure { throw AssertionError("no ask: title=" + onMain { first.title }, it) }
        compose.onNodeWithText("Let $site play protected content (DRM), such as films on a streaming site?").assertExists()
        compose.onNodeWithTag("permission-block").performClick()
        compose.waitUntil(10_000) { onMain { first.title.startsWith("refused") } }

        // Kept: the next ask is refused without a prompt.
        val second = open()
        compose.waitUntil(20_000) { asking() || onMain { second.title.startsWith("refused") } }
        assertEquals(false, asking())
        assertEquals("refused NotSupportedError", onMain { second.title })
    }

    /** Allowed once, the site gets the key system. */
    @Test
    fun allowedTheSitePlaysIt() {
        val tab = open()
        runCatching { compose.waitUntil(20_000) { asking() } }.onFailure { throw AssertionError("no ask: title=" + onMain { tab.title }, it) }
        compose.mainClock.advanceTimeBy(1_000)
        Thread.sleep(1_000)
        compose.onNodeWithTag("permission-allow-once").performClick()
        compose.waitUntil(10_000) { onMain { tab.title != "-" } }
        assertEquals("granted", onMain { tab.title })
    }
}
