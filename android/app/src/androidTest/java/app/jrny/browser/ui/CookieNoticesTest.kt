package app.jrny.browser.ui

import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Extensions
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings → "Hide cookie notices" (SPEC, "uBlock Origin, installed by default"): it opens
 * uBlock Origin's page for its cookie notice list, and once the person taps Subscribe there, a
 * page's cookie notice is hidden. It needs the network: uBlock Origin downloads the list.
 */
@RunWith(AndroidJUnit4::class)
class CookieNoticesTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab

    // A OneTrust notice, which EasyList – Cookie Notices hides by its id on every site.
    private val server = TestServer(mapOf("/" to "<title>shop</title><div id=\"onetrust-banner-sdk\">We use cookies</div>"))
    private val ublock = Extensions.DEFAULTS.first()

    @Before
    fun showAPage() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-cookie-notices")))
        }
        compose.setContent { JrnyTheme { BrowserWindow(tab, TestTabs.ui(), TestProfiles.ui()) } }
        compose.waitUntil(60_000) { Extensions.actions.containsKey(ublock.id) }
    }

    @After
    fun closeAll() {
        compose.runOnUiThread {
            Extensions.closePages()
            tab.destroy()
        }
        server.close()
    }

    @Test
    fun subscribingOnUblockOriginsPageHidesCookieNotices() {
        assertEquals("the notice shows before", "\"block\"", noticeDisplay())

        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
        compose.onNodeWithTag("setting-cookie-notices").performScrollTo().performClick()
        compose.waitUntil(15_000) { Extensions.pages.lastOrNull()?.extension?.id == ublock.id }
        compose.onNodeWithTag("panel-ExtensionPage").assertIsDisplayed()
        tapSubscribe()
        compose.runOnUiThread { Extensions.closePages() }

        // uBlock Origin downloads the list, then reads its filters again.
        val deadline = System.currentTimeMillis() + 90_000
        while (noticeDisplay() != "\"none\"") {
            check(System.currentTimeMillis() < deadline) { "the cookie notice still shows" }
            Thread.sleep(2_000)
            compose.runOnUiThread { tab.reload() }
        }
    }

    @Test
    fun theRowIsGoneWhileUblockOriginIsOff() {
        val installed = Extensions.installed.first { it.id == ublock.id }
        compose.runOnUiThread { Extensions.setEnabled(installed, false) }
        try {
            compose.waitUntil(15_000) { Extensions.cookieNoticeBlocker == null }
            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
            compose.onNodeWithTag("setting-clear-data").performScrollTo()
            assertTrue(compose.onAllNodesWithTag("setting-cookie-notices").fetchSemanticsNodes().isEmpty())
        } finally {
            compose.runOnUiThread { Extensions.installed.firstOrNull { it.id == ublock.id }?.let { Extensions.setEnabled(it, true) } }
            compose.waitUntil(15_000) { Extensions.cookieNoticeBlocker != null }
        }
    }

    private fun noticeDisplay(): String? {
        compose.runOnUiThread { if (tab.url != server.url("/")) tab.load(server.url("/")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "shop" }
        return TestPages.runInPage(tab, "getComputedStyle(document.getElementById('onetrust-banner-sdk')).display")
    }

    /**
     * Every button under [node], walking the tree: the engine's page answers no search by text.
     * Android keeps what it read of the page, and a node read before uBlock Origin filled it in
     * has no children or words, so each one is read again. The walk leaves out the list's text
     * (the element with the id "content"): reading its lines for accessibility can block the main
     * thread for good in GeckoView 162.
     */
    private fun buttons(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        node ?: return emptyList()
        node.refresh()
        if (node.viewIdResourceName == "content") return emptyList()
        val own = if (node.className == "android.widget.Button") listOf(node) else emptyList()
        return own + (0 until node.childCount).flatMap { buttons(node.getChild(it)) }
    }

    /** What [node] says: its own text, or else the text of what is inside it. */
    private fun label(node: AccessibilityNodeInfo): String =
        (node.text ?: node.contentDescription)?.toString()?.trim()
            ?: (0 until node.childCount).mapNotNull { node.getChild(it)?.let(::label) }.joinToString(" ").trim()

    /**
     * Taps Subscribe on uBlock Origin's page the way TalkBack would: the engine lists its page's
     * buttons for accessibility. uBlock Origin takes the tap only once it has the list, and then
     * hides its prompt, so the tap is made again until the button is gone. The button is found by
     * its id as well as its word: after a long run the engine can list it with no text at all. Closing the page while
     * the engine still answers for it can block the main thread for good in GeckoView 162.
     */
    private fun tapSubscribe() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = System.currentTimeMillis() + 60_000
        var tapped = false
        while (true) {
            val found = buttons(automation.rootInActiveWindow)
            val subscribe = found.firstOrNull { it.viewIdResourceName == "subscribeButton" || label(it) == "Subscribe" }
            if (subscribe == null && tapped) return
            if (subscribe != null) tapped = subscribe.performAction(AccessibilityNodeInfo.ACTION_CLICK) || tapped
            check(System.currentTimeMillis() < deadline) {
                "uBlock Origin's Subscribe button never showed; buttons: ${found.map { "${it.viewIdResourceName}/${it.text}/${it.contentDescription}/${label(it)}" }}"
            }
            Thread.sleep(500)
        }
    }
}
