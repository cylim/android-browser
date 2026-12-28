package app.jrny.browser.site

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.JrnyApplication
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.androidAllows
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Always allow" is kept only once Android allows the app too (SPEC, "Site permissions and Site
 * settings"). When Android refuses, the site is refused, the dialog says where to allow it, and the
 * site asks again next time instead of being refused by Android at once on every visit.
 */
@RunWith(AndroidJUnit4::class)
class AndroidRefusalTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val page = "<title>-</title><script>navigator.mediaDevices.getUserMedia({video: true})" +
        ".then(s => { s.getTracks().forEach(t => t.stop()); document.title = 'granted' }, e => document.title = 'refused ' + e.name)</script>"
    private val server = TestServer(mapOf("/" to page), loopback = true)
    private val site = "refused${System.nanoTime()}.localhost"
    private val address = server.url("/").replace("127.0.0.1", site)
    private val origin = SiteOrigin.of(address)!!
    private lateinit var browser: BrowserState
    private var opened = 0
    private val allows = androidAllows

    @Before
    fun setUp() {
        // The app has the camera (the test APK is installed with every permission); Android's
        // answer is made a refusal here, as a test can't take the permission back without Android
        // ending the app.
        androidAllows = { _, _ -> false }
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
    }

    @After
    fun cleanUp() {
        androidAllows = allows
        val profile = browser.activeProfile.value!!
        compose.runOnUiThread { browser.resetSiteSetting(profile, origin, SiteSetting.Camera) }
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

    private fun kept(): Boolean? = runBlocking {
        (compose.activity.application as JrnyApplication).repositories.siteSettings.get(browser.activeProfile.value!!.id, origin, SiteSetting.Camera)
    }

    @Test
    fun alwaysAllowIsNotKeptWhenAndroidRefuses() {
        val first = open()
        runCatching { compose.waitUntil(20_000) { asking() } }.onFailure { throw AssertionError("no ask: title=" + onMain { first.title }, it) }
        compose.mainClock.advanceTimeBy(1_000)
        Thread.sleep(1_000)
        compose.onNodeWithTag("permission-always").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("android-refused-dialog").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { onMain { first.title != "-" } }
        assertEquals("refused NotAllowedError", onMain { first.title })
        assertEquals(null, kept())
        compose.onNodeWithText("OK").performClick()

        // The site asks again, so the person can try once Android allows it.
        val second = open()
        runCatching { compose.waitUntil(20_000) { asking() } }.onFailure { throw AssertionError("no ask again: title=" + onMain { second.title }, it) }
    }
}
