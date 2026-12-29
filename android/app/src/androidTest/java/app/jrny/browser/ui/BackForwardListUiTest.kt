package app.jrny.browser.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Holding Back lists the Tab's earlier pages, and picking one goes there (SPEC, "Tabs"). */
@RunWith(AndroidJUnit4::class)
class BackForwardListUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private lateinit var server: TestServer

    @Before
    fun loadThreePages() {
        server = TestServer((1..3).associate { "/page$it" to "<title>Page $it</title><p>$it</p>" }, loopback = true)
        compose.runOnUiThread { tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-back-list"))) }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme {
                    val shown = SavedTab(TabId(1), TestProfiles.personal.id, tab.url, "", 0, selected = true)
                    BrowserWindow(tab, TestTabs.ui(all = listOf(shown)), TestProfiles.ui())
                }
            }
        }
        for (page in 1..3) {
            compose.runOnUiThread { tab.load(server.url("/page$page")) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "Page $page" }
        }
        try {
            compose.waitUntil(15_000) { compose.runOnUiThread { tab.historyPages(forward = false).map { it.title } } == listOf("Page 2", "Page 1") }
        } catch (e: Throwable) {
            throw AssertionError("Back lists ${compose.runOnUiThread { tab.historyPages(forward = false) }}, canGoBack=${tab.canGoBack}", e)
        }
    }

    @After
    fun destroy() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun holdingBackListsTheEarlierPagesNearestFirstAndGoesToTheOnePicked() {
        compose.onNodeWithTag("back").performTouchInput { longClick() }
        compose.waitUntil(5_000) { exists("history-list") }
        val rows = compose.onAllNodesWithTag("history-1").fetchSemanticsNodes() + compose.onAllNodesWithTag("history-0").fetchSemanticsNodes()
        assertEquals(2, rows.size)
        // Nearest first: page 2 above page 1.
        val top = { tag: String -> compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top("history-1") < top("history-0"))
        // Each row names its site under the title, so two pages with one title tell apart.
        compose.onNodeWithTag("history-1-site", useUnmergedTree = true).assertTextEquals(android.net.Uri.parse(server.url("/page2")).host!!)
        val host = app.jrny.browser.tab.displayHost(server.url("/page1"))
        compose.onNodeWithTag("history-0").assert(hasText("Page 1") and hasText(host))
        compose.onNodeWithText("Page 1").performClick()
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == server.url("/page1") && tab.title == "Page 1" }
        // Page 2 and 3 are now ahead, for Forward.
        compose.waitUntil(10_000) { compose.runOnUiThread { tab.historyPages(forward = true).map { it.title } } == listOf("Page 2", "Page 3") }
    }

    @Test
    fun aScreenReaderOpensTheListWithItsLongPress() {
        compose.onNodeWithTag("back").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitUntil(5_000) { exists("history-list") }
        compose.onNodeWithText("Page 2").performClick()
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == server.url("/page2") }
    }

    @Test
    fun aTapStillGoesBackOnePage() {
        compose.onNodeWithTag("back").performClick()
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == server.url("/page2") }
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
    }
}
