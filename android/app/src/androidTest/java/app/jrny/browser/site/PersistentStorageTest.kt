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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A site that asks to keep its data on the device (`navigator.storage.persist()`) is asked about,
 * as Firefox asks, per Profile and site; the answer is kept in Site settings, a Private Tab is
 * refused without a question, and Settings can refuse it to every site (SPEC, "Site permissions
 * and Site settings").
 */
@RunWith(AndroidJUnit4::class)
class PersistentStorageTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    /** Asks as it loads; its title says what the engine answered. */
    private val page = "<title>-</title><script>navigator.storage.persist().then(kept => document.title = 'kept ' + kept, e => document.title = 'failed ' + e.name)</script>"
    private val server = TestServer(mapOf("/" to page), loopback = true)
    private val site = "keep${System.nanoTime()}.localhost"
    private val address = server.url("/").replace("127.0.0.1", site)
    private val origin = SiteOrigin.of(address)!!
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
        onMain { browser.updateSettings { it.copy(blockedPermissions = emptySet()) } }
        compose.runOnUiThread { browser.resetSiteSetting(profile, origin, SiteSetting.PersistentStorage) }
        server.close()
    }

    private fun asking() = compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().isNotEmpty()

    private fun open(private: Boolean = false): Tab {
        val address = this.address + "#" + opened++
        compose.runOnUiThread {
            if (private) browser.openInPrivateTab(browser.activeProfile.value!!, address) else browser.openIncomingLink(address)
        }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.takeIf { it.url == address }?.let(browser::tabFor) }
            tab != null
        }
        return tab!!
    }

    /** The page's answer, once it came without a question. */
    private fun answerWithoutAsking(tab: Tab): String {
        compose.waitUntil(20_000) { asking() || onMain { tab.title.contains(' ') } }
        assertEquals("asked", false, asking())
        return onMain { tab.title }
    }

    private fun kept(): Boolean? = runBlocking {
        (compose.activity.application as JrnyApplication).repositories.siteSettings.get(browser.activeProfile.value!!.id, origin, SiteSetting.PersistentStorage)
    }

    @Test
    fun theSiteAsksAndTheAnswerIsKeptInSiteSettings() {
        val first = open()
        runCatching { compose.waitUntil(20_000) { asking() } }.onFailure { throw AssertionError("no ask: title=" + onMain { first.title }, it) }
        // The question is the title, a line of its own, and what keeping means is under it.
        compose.onNodeWithText("Let $site keep its data on this device?").assertExists()
        compose.onNodeWithText("Okapi then doesn't remove it when space runs low. Clearing the site's data still does.", substring = true).assertExists()
        // Kept for good by nature, so there is no "Allow once".
        compose.onNodeWithTag("permission-allow-once").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_000)
        Thread.sleep(1_000)
        compose.onNodeWithTag("permission-block").performClick()
        compose.waitUntil(10_000) { onMain { first.title != "-" } }
        assertEquals("kept false", onMain { first.title })
        assertEquals(false, kept())
        // Kept: the next ask is refused without a prompt.
        assertEquals("kept false", answerWithoutAsking(open()))

        // Allowed in Site settings, the site gets it without a question.
        compose.runOnUiThread { browser.setSiteSetting(browser.activeProfile.value!!, origin, SiteSetting.PersistentStorage, true) }
        await("kept") { kept() == true }
        assertEquals("kept true", answerWithoutAsking(open()))
    }

    @Test
    fun aPrivateTabIsRefusedWithoutAQuestion() {
        assertEquals("kept false", answerWithoutAsking(open(private = true)))
    }

    @Test
    fun refusedToEverySiteItIsRefusedWithoutAQuestion() {
        onMain { browser.updateSettings { it.copy(blockedPermissions = setOf(SiteSetting.PersistentStorage)) } }
        assertEquals("kept false", answerWithoutAsking(open()))
    }
}
