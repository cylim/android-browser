package app.jrny.browser.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.ClosedTab
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** "Paste and go" offers what was copied, and reads it only when tapped (SPEC, "Browsing features"). */
@RunWith(AndroidJUnit4::class)
class PasteAndGoUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tab: Tab

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        compose.runOnUiThread { context.getSystemService(ClipboardManager::class.java).clearPrimaryClip() }
    }

    /** A new, empty Tab, private or not, with [clip] on the clipboard. */
    private fun show(private: Boolean, clip: ClipData, size: DpSize = DpSize(411.dp, 891.dp), links: LinksUi = LinksUi()) {
        compose.runOnUiThread {
            val id = ProfileId("test-paste-and-go")
            tab = Tab(context, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id))
        }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme {
                    val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, null, "", 0, selected = true, isPrivate = private)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui(), links = links)
                }
            }
        }
        // The window has the focus now, which Android asks of an app that writes the clipboard.
        compose.runOnUiThread { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }
        compose.waitForIdle()
    }

    @Test
    fun aCopiedLinkIsOfferedWhileNothingIsTypedAndOpensWhenTapped() {
        show(private = false, ClipData.newPlainText("link", "https://example.com/copied"))
        compose.onNodeWithTag("address").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("paste-and-go") }
        // Typing gives the place to suggestions; clearing the field brings it back.
        compose.onNodeWithTag("address").performTextReplacement("x")
        compose.waitUntil(5_000) { !compose.onAllNodesWithTagExists("paste-and-go") }
        compose.onNodeWithTag("address").performTextReplacement("")
        compose.onNodeWithTag("paste-and-go").assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { tab.url == "https://example.com/copied" }
    }

    /** A copied link comes from somewhere else, so it goes without its click ids, as a shared one does. */
    @Test
    fun aCopiedLinkGoesWithoutItsClickIds() {
        show(private = false, ClipData.newPlainText("link", "https://example.com/p?id=4&gclid=XYZ"))
        compose.onNodeWithTag("address").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("paste-and-go") }
        compose.onNodeWithTag("paste-and-go").performClick()
        compose.waitUntil(15_000) { tab.url.orEmpty().startsWith("https://example.com/p") }
        assertEquals("https://example.com/p?id=4", tab.url)
    }

    @Test
    fun aCopiedLinkOpensWithoutItsTrackingParameters() {
        app.jrny.browser.TestServer(mapOf("/p?id=3" to "<title>clean</title>")).use { server ->
            show(private = false, ClipData.newPlainText("link", server.url("/p?id=3&fbclid=9")))
            compose.onNodeWithTag("address").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("paste-and-go") }
            compose.onNodeWithTag("paste-and-go").performClick()
            compose.waitUntil(15_000) { server.requests.any { it.first == "/p?id=3" } }
            // The site never heard of the ids.
            assertEquals(emptyList<String>(), server.requests.map { it.first }.filter { "fbclid" in it })
        }
    }

    @Test
    fun inTheSidebarTheOfferSitsAboveTheTabsAndLeavesThemInPlace() {
        // On a phone the keyboard squeezes a forced tablet-sized window's Tab list to nothing.
        val metrics = context.resources.displayMetrics
        assumeTrue(metrics.widthPixels / metrics.density >= 1280 && metrics.heightPixels / metrics.density >= 800)
        show(private = false, ClipData.newPlainText("link", "https://example.com/copied"), size = DpSize(1280.dp, 800.dp))
        compose.onNodeWithTag("sidebar").assertExists()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("paste-and-go") }
        compose.onNodeWithText("Tabs").assertIsDisplayed()
        val offer = compose.onNodeWithTag("paste-and-go").fetchSemanticsNode().boundsInRoot
        val tabs = compose.onNodeWithText("Tabs").fetchSemanticsNode().boundsInRoot
        assertTrue("the offer ends above the Tabs label", offer.bottom <= tabs.top)
        // Once something is typed, the offer goes.
        compose.onNodeWithTag("address").performTextReplacement("x")
        compose.waitUntil(5_000) { !compose.onAllNodesWithTagExists("paste-and-go") }
    }

    @Test
    fun theUndoForAClosedTabShowsAboveTheOffer() {
        // A phone-sized window forced onto a screen held sideways doesn't shrink for the keyboard,
        // which covers half that screen: Android pans the window up to keep the field in view, and
        // the prompt leaves the screen. So it runs on a screen held upright.
        val metrics = context.resources.displayMetrics
        assumeTrue(metrics.heightPixels > metrics.widthPixels)
        val closed = ClosedTab(1, TestProfiles.personal.id, TabId(2), "https://example.com/closed", "Closed page")
        show(private = false, ClipData.newPlainText("link", "https://example.com/copied"), links = LinksUi(justClosed = listOf(closed)))
        compose.onNodeWithTag("address").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("paste-and-go") }
        val prompt = compose.onNodeWithTag("tab-closed-prompt").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val offer = compose.onNodeWithTag("paste-and-go").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the prompt $prompt ends above the offer $offer", prompt.bottom <= offer.top)
    }

    @Test
    fun aCopiedPasswordIsNotOffered() {
        val clip = ClipData.newPlainText("password", "hunter2").apply {
            description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        show(private = false, clip)
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("paste-and-go").assertDoesNotExist()
    }

    @Test
    fun aPrivateTabOffersNothingFromTheClipboard() {
        show(private = true, ClipData.newPlainText("link", "https://example.com/copied"))
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("paste-and-go").assertDoesNotExist()
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagExists(tag: String) =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
