package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import app.jrny.browser.TestPages
import app.jrny.browser.patientComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.page
import app.jrny.browser.TestPages.titled
import app.jrny.browser.TestServer
import app.jrny.browser.hasEditableText
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.TestPages.runInPage
import org.mozilla.geckoview.GeckoSession
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The browser window at forced window sizes, so every layout is checked on any device. The same
 * tests also run on a phone and a tablet (see CONTRIBUTING.md).
 *
 * Tests that touch the page load it before showing the window. An empty Tab focuses the address
 * field, and on a phone the on-screen keyboard would then squeeze a forced tablet-sized window's
 * page down to nothing.
 */
@RunWith(AndroidJUnit4::class)
class BrowserLayoutUiTest {

    @get:Rule
    val compose = patientComposeRule()

    private lateinit var tab: Tab
    private val profiles = TestProfiles.ui()
    private var windowSize by mutableStateOf(TABLET_LANDSCAPE)

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-layout")))
        }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(size: DpSize) {
        windowSize = size
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(windowSize)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(), profiles) }
            }
        }
    }

    private fun fitsTheScreen(size: DpSize): Boolean {
        val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        return size.width.value <= metrics.widthPixels / metrics.density &&
            size.height.value <= metrics.heightPixels / metrics.density
    }

    private fun loadAndWait(url: String, title: String) {
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == url && tab.title == title }
    }

    @Test
    fun landscapeTabletGetsTheSidebarWithTabsAndProfile() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("sidebar").assertExists()
        compose.onNodeWithTag("bottom-bar-layout").assertDoesNotExist()
        compose.onNodeWithText("Tabs").assertExists()
        compose.onNodeWithTag("profile-switcher").assertExists()
    }

    @Test
    fun theSidebarCollapsesToTheRailAndExpandsAgain() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithContentDescription("Hide sidebar").performClick()
        compose.onNodeWithTag("sidebar-rail").assertExists()
        compose.onNodeWithTag("sidebar").assertDoesNotExist()

        compose.onNodeWithContentDescription("Show sidebar").performClick()
        compose.onNodeWithTag("sidebar").assertExists()
    }

    @Test
    fun phonesAndPortraitTabletsGetTheBottomBarWithTheProfileAvatar() {
        listOf(PHONE_PORTRAIT, TABLET_PORTRAIT).forEach { size ->
            windowSize = size
            if (size == PHONE_PORTRAIT) show(size)
            compose.waitForIdle()
            compose.onNodeWithTag("bottom-bar-layout").assertExists()
            compose.onNodeWithTag("sidebar-layout").assertDoesNotExist()
            compose.onNodeWithTag("profile-avatar").assertExists()
        }
    }

    @Test
    fun resizingSwitchesLayoutsLiveAndKeepsTheTabsPage() {
        val one = titled("one")
        loadAndWait(one, "one navigate")
        val session = tab.session
        show(TABLET_LANDSCAPE)

        for (size in listOf(PHONE_PORTRAIT, TABLET_LANDSCAPE, TABLET_PORTRAIT, PHONE_LANDSCAPE)) {
            windowSize = size
            compose.waitForIdle()
            val expected = if (BrowserLayout.forWindowWidth(size.width.value) == BrowserLayout.Sidebar) {
                "sidebar-layout"
            } else {
                "bottom-bar-layout"
            }
            compose.onNodeWithTag(expected).assertExists()
            // The same session moved into the new layout, with the page still loaded.
            assertSame(session, tab.session)
            compose.waitUntil(5_000) { SessionViews.viewOf(session)?.isAttachedToWindow == true }
            assertEquals(one, tab.url)
            assertEquals("one navigate", tab.title)
        }
    }

    @Test
    fun aPageWhoseProcessDiesAgainRightAfterComingBackShowsAMessageAndReloadBringsItBack() {
        val one = titled("one")
        loadAndWait(one, "one navigate")
        show(TABLET_LANDSCAPE)

        // Gecko's own address for crashing the page's content process. Without a crash report
        // the engine takes it for Android ending the process (TabTest), so the shown page first
        // comes back by itself, and only a second end within 30 seconds counts as a crash.
        fun crash(): GeckoSession {
            val dying = tab.session
            compose.runOnUiThread {
                dying.load(GeckoSession.Loader().uri("about:crashcontent").flags(GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE))
            }
            compose.waitUntil(15_000) { tab.session !== dying }
            return dying
        }
        val first = crash()
        // The page view takes the new session on the next frame, and the test's clock doesn't
        // move by itself while a page draws.
        compose.mainClock.advanceTimeByFrame()
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" && tab.session !== first }
        assertFalse(tab.crashed)

        val second = crash()
        compose.waitUntil(5_000) { tab.crashed }
        compose.onNodeWithText("This page stopped working.").assertIsDisplayed()
        // A way on besides Reload, in the Sidebar too.
        compose.onNodeWithTag("page-crashed-close").assertIsDisplayed()
        // The new session is already in the window, behind the message.
        compose.waitUntil(5_000) { tab.session !== second && SessionViews.viewOf(tab.session)?.isAttachedToWindow == true }
        // It doesn't take the focus there: it would keep the keys that lead to Reload.
        TestPages.settle(compose, 500)
        assertFalse(TestPages.onMain { SessionViews.viewOf(tab.session)!!.hasFocus() })

        compose.onNodeWithText("Reload").performClick()
        compose.waitUntil(15_000) { !tab.crashed && !tab.isLoading && tab.title == "one navigate" }
        compose.onNodeWithText("This page stopped working.").assertDoesNotExist()
    }

    @Test
    fun goLoadsTheAddressShowsItAndHandsFocusToThePage() {
        // A .invalid host never resolves, so this needs no network: the address is what matters.
        val address = "https://jrny-test.invalid/"
        // Start with a page, so the empty-Tab focus (and keyboard) doesn't get in the way.
        loadAndWait(titled("one"), "one navigate")
        for (size in listOf(PHONE_PORTRAIT, TABLET_LANDSCAPE)) {
            if (size == PHONE_PORTRAIT) show(size) else windowSize = size
            compose.waitForIdle()
            compose.onNodeWithTag("address").performClick()
            compose.onNodeWithTag("address").performTextReplacement(address)
            compose.onNodeWithTag("address").performImeAction()

            compose.waitUntil(5_000) { tab.url == address }
            // The page takes focus once the on-screen keyboard has gone. Checked only where the
            // forced window fits the real screen: squeezing a 1280dp window onto a phone breaks
            // focus for embedded Android views (it works on a real tablet).
            if (fitsTheScreen(size)) compose.waitUntil(5_000) { SessionViews.viewOf(tab.session)?.hasFocus() == true }
            compose.onNodeWithTag("address").assertIsNotFocused()
            compose.onNodeWithTag("address").assert(
                hasEditableText(address),
            )
        }
    }

    @Test
    fun tappingTheAddressSelectsAllOfItSoTypingReplacesIt() {
        val one = titled("one")
        loadAndWait(one, "one navigate")
        show(PHONE_PORTRAIT)

        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(0, one.length)),
        )
        compose.onNodeWithTag("address").performTextInput("x")
        compose.onNodeWithTag("address").assert(
            hasEditableText("x"),
        )
    }

    /** Every character of [text] is laid out and visible: no ellipsis, nothing cut off. */
    @Test
    fun theSidebarStartsAsThePersonLastLeftIt() {
        var kept: Boolean? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(sidebarCollapsed = true, setSidebarCollapsed = { kept = it }), profiles) }
            }
        }
        // Collapsed when Okapi last ran, it opens as the Rail.
        compose.onNodeWithTag("sidebar-rail").assertExists()
        compose.onNodeWithContentDescription("Show sidebar").performClick()
        compose.onNodeWithTag("sidebar").assertExists()
        assertEquals(false, kept)
        compose.onNodeWithContentDescription("Hide sidebar").performClick()
        assertEquals(true, kept)
    }

    @Test
    fun aHalfTypedAddressSurvivesTheCollapsedRail() {
        loadAndWait(titled("one"), "one navigate")
        show(TABLET_LANDSCAPE)
        compose.onNodeWithContentDescription("Hide sidebar").performClick()
        compose.onNodeWithTag("sidebar-rail").assertExists()

        windowSize = PHONE_PORTRAIT
        compose.waitForIdle()
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("half typed")

        // Back to the wide window: the Sidebar opens instead of the Rail, with the draft in its field.
        windowSize = TABLET_LANDSCAPE
        compose.waitForIdle()
        compose.onNodeWithTag("sidebar").assertExists()
        compose.onNodeWithTag("address").assert(
            hasEditableText("half typed"),
        )
        compose.onNodeWithTag("address").assertIsFocused()
    }

    @Test
    fun aHalfTypedAddressSurvivesALayoutSwitch() {
        loadAndWait(titled("one"), "one navigate")
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("half typed")

        for (size in listOf(TABLET_LANDSCAPE, PHONE_PORTRAIT)) {
            windowSize = size
            compose.waitForIdle()
            compose.onNodeWithTag("address").assert(
                hasEditableText("half typed"),
            )
            compose.onNodeWithTag("address").assertIsFocused()
        }
    }

    @Test
    fun theSidebarsListEndsAboveTheKeyboardAndTheAddressFieldKeepsItsPlace() {
        // Only where a tablet-sized window is the real size, and so is the keyboard's place in it.
        assumeTrue(fitsTheScreen(TABLET_LANDSCAPE))
        loadAndWait(titled("one"), "one navigate")
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        val window = (compose.onNodeWithTag("sidebar").fetchSemanticsNode().root as ViewRootForTest).view.rootView
        fun keyboard() = ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        // Not every test device shows a keyboard. Where one shows, give it time to come up.
        runCatching { compose.waitUntil(3_000) { keyboard() > 0 } }
        assumeTrue("no on-screen keyboard on this device", keyboard() > 0)

        val fieldTop = compose.onNodeWithTag("address").fetchSemanticsNode().boundsInWindow.top
        fun listEndsAt() = compose.onNodeWithTag("tab-list").fetchSemanticsNode().boundsInWindow.bottom
        runCatching { compose.waitUntil(5_000) { listEndsAt() <= window.height - keyboard() } }
        assertTrue("the list ends at ${listEndsAt()}, the keyboard starts at ${window.height - keyboard()}", listEndsAt() <= window.height - keyboard())
        // It ends at the keyboard, not somewhere above it: it gave up no more room than it had to.
        val slack = 4 * window.resources.displayMetrics.density
        assertTrue(
            "the list ends at ${listEndsAt()}, well above the keyboard at ${window.height - keyboard()}",
            listEndsAt() >= window.height - keyboard() - slack,
        )
        // Only the list gave way. The field is where it was.
        assertEquals(fieldTop, compose.onNodeWithTag("address").fetchSemanticsNode().boundsInWindow.top)
    }

    @Test
    fun theHintStaysOnOneLineInAPhonesNarrowField() {
        // An empty Tab shows the hint. A hint that wraps makes the field, and the bar, taller.
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("address").assertHeightIsEqualTo(56.dp)
        windowSize = PHONE_SMALL
        compose.onNodeWithTag("address").assertHeightIsEqualTo(56.dp)
    }

    @Test
    fun aRestoredTabScrollsBackToWhereItWas() {
        TestServer(mapOf("/tall" to "<title>tall</title><div style='height:20000px'>top</div>")).use { server ->
            show(PHONE_PORTRAIT)
            val tall = server.url("/tall")
            compose.runOnUiThread {
                tab.restore(tall, "", 1500)
                // Saved while it's still loading, the Tab keeps the position it's going back to.
                assertEquals(1500, tab.scrollY)
            }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "tall" }
            // The page itself, not the position the Tab is still waiting to apply.
            compose.waitUntil(15_000) { runInPage(tab, "window.scrollY") == "1500" }
            compose.waitUntil(5_000) { tab.scrollY == 1500 }
        }
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val PHONE_SMALL = DpSize(360.dp, 740.dp)
        val PHONE_LANDSCAPE = DpSize(891.dp, 411.dp)
        val TABLET_PORTRAIT = DpSize(800.dp, 1280.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
