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

    /** The button named [text] under [node], walking the tree: the engine's page answers no search by text. */
    private fun button(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        node ?: return null
        if (node.className == "android.widget.Button" && node.text?.toString() == text) return node
        return (0 until node.childCount).firstNotNullOfOrNull { button(node.getChild(it), text) }
    }

    /** Taps Subscribe on uBlock Origin's page the way TalkBack would: the engine lists its page's buttons for accessibility. */
    private fun tapSubscribe() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = System.currentTimeMillis() + 30_000
        while (true) {
            val subscribe = button(automation.rootInActiveWindow, "Subscribe")
            if (subscribe != null && subscribe.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            check(System.currentTimeMillis() < deadline) { "uBlock Origin's Subscribe button never showed" }
            Thread.sleep(500)
        }
    }
}
