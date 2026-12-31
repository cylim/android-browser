package app.jrny.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession

/**
 * The page on screen has its window's focus while nothing else there wants it (SPEC, "Fullscreen
 * video"). Otherwise the first tap gives it, and a busy page can hear the tap first: the engine
 * then refuses it what only the focused page gets.
 */
@RunWith(AndroidJUnit4::class)
class PageFocusTest {

    @get:Rule
    val compose = patientActivityRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val words = "Okapis live in the rainforest of the Congo, and they eat leaves, fruit and fungi. ".repeat(12)
    private val server = TestServer(
        mapOf(
            "/page" to "<title>page</title><p>Page",
            "/named" to "<title>named</title><script>document.title='loaded '+performance.timeOrigin</script><p>Page",
            "/again" to "<title>again</title><p>Page",
            "/story" to "<title>story</title><article><h1>Okapis</h1><p>$words</p><p>$words</p></article>",
        ),
    )

    @After
    fun closeServer() = server.close()

    private fun shownTab(): Tab {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        compose.waitUntil(10_000) { browser!!.active.value != null }
        val saved: SavedTab = browser!!.active.value!!.tabs.single { it.selected }
        return TestPages.onMain { browser!!.tabFor(saved) }
    }

    private fun load(tab: Tab, name: String) {
        compose.runOnUiThread { tab.load(server.url("/$name")) }
        // The engine may hold the first request until the content blocker's lists are read.
        // A Tab that comes back has its saved title before its page, so the title alone won't do.
        compose.waitUntil(60_000) { !tab.isLoading && tab.title == name && tab.shows(server.url("/$name")) }
    }

    /** Whether [address] has arrived in the Tab, not only its name. */
    private fun Tab.shows(address: String) =
        runCatching { TestPages.runInPage(this, "location.href") }.getOrNull()?.contains(address) == true

    private fun focused(session: GeckoSession) = TestPages.onMain { SessionViews.viewOf(session)?.hasFocus() == true }

    private fun awaitFocus(tab: Tab) = try {
        compose.waitUntil(5_000) { focused(tab.session) }
    } catch (e: Throwable) {
        val view = TestPages.onMain { SessionViews.viewOf(tab.session) }
        throw AssertionError("The page's view $view has no focus: ${TestPages.onMain { view?.rootView?.findFocus() }} has it", e)
    }

    /** Takes the focus from [tab]'s page, as when a link opens a Tab: nothing on the screen has it. */
    private fun unfocus(tab: Tab) = TestPages.onMain { SessionViews.viewOf(tab.session)?.clearFocus() }

    private fun windowFocused(tab: Tab) = TestPages.onMain { SessionViews.viewOf(tab.session)!!.hasWindowFocus() }

    /** Opens Reader view over [tab]'s article, and waits until it has the focus. */
    private fun openReader(tab: Tab) {
        compose.waitUntil(15_000) { tab.readerable }
        compose.runOnUiThread { tab.openReader(ReaderLook("#ffffff", "#000000", "#444444", "#0000ee", sans = false, size = 100)) {} }
        compose.waitUntil(15_000) { tab.reader != null }
        compose.waitUntil(5_000) { focused(tab.reader!!.session) }
    }

    @Test
    fun aPageHasTheFocusBeforeItIsTouched() {
        val tab = shownTab()
        unfocus(tab)
        load(tab, "page")
        awaitFocus(tab)
        compose.waitUntil(5_000) { TestPages.runInPage(tab, "document.hasFocus()") == "true" }
    }

    @Test
    fun aPageThatLoadsLeavesTheAddressFieldItsFocus() {
        val tab = shownTab()
        load(tab, "page")
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("half typed")
        load(tab, "again")
        TestPages.settle(compose, 1_000)
        compose.onNodeWithTag("address").assertIsFocused()
        assertFalse(focused(tab.session))
    }

    /**
     * The same in an empty Tab opened from a page: the page's view left the window with the focus,
     * but the address field has had it since.
     */
    @Test
    fun aPageThatComesIntoAnEmptyTabLeavesAHalfTypedAddress() {
        val first = shownTab()
        load(first, "page")
        awaitFocus(first)
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        compose.runOnUiThread { browser!!.openTab(browser!!.active.value!!.profile) }
        compose.waitUntil(10_000) { shownTab() !== first }
        val empty = shownTab()
        compose.onNodeWithTag("address").performTextReplacement("half typed")
        load(empty, "again")
        TestPages.settle(compose, 1_000)
        compose.onNodeWithTag("address").assertIsFocused()
        assertFalse(focused(empty.session))
    }

    @Test
    fun aPageHasTheFocusAgainOnceFindInPageCloses() {
        val tab = shownTab()
        load(tab, "page")
        awaitFocus(tab)
        compose.runOnUiThread { tab.findInPage.open() }
        compose.waitUntil(5_000) { !focused(tab.session) }
        compose.onNodeWithTag("find-field").assertIsFocused()
        compose.runOnUiThread { tab.findInPage.close() }
        awaitFocus(tab)
    }

    /** Keys must scroll the article, not the page hidden under it. */
    @Test
    fun readerViewTakesTheFocusFromThePageUnderIt() {
        val tab = shownTab()
        load(tab, "story")
        awaitFocus(tab)
        openReader(tab)
        compose.runOnUiThread { tab.closeReader() }
        awaitFocus(tab)
    }

    /** A menu has the window's focus as Reader view closes, as when "Home page" is picked in it. */
    @Test
    fun aPageHasTheFocusAgainWhenReaderViewClosesUnderAMenu() {
        val tab = shownTab()
        load(tab, "story")
        openReader(tab)
        compose.onNodeWithTag("page-menu").performClick()
        compose.waitUntil(5_000) { !windowFocused(tab) }
        compose.runOnUiThread { tab.closeReader() }
        TestPages.settle(compose, 500)
        pressBack()
        compose.waitUntil(5_000) { windowFocused(tab) }
        awaitFocus(tab)
    }

    /**
     * Does [what] and waits until the page has loaded anew. The Tab keeps its title until then,
     * so the page names itself anew each time.
     */
    private fun awaitNewLoad(tab: Tab, what: () -> Unit) {
        val before = tab.title
        what()
        compose.waitUntil(15_000) { !tab.crashed && !tab.isLoading && tab.title.startsWith("loaded ") && tab.title != before }
    }

    private fun endPageProcess(tab: Tab) {
        val dying = tab.session
        compose.runOnUiThread { dying.load(GeckoSession.Loader().uri("about:crashcontent").flags(GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE)) }
        compose.waitUntil(15_000) { tab.session !== dying }
    }

    /**
     * A page with the focus that crashed. The first end of its process counts as Android's, and
     * the page loads again by itself, with the focus; one right after it counts as a crash.
     */
    private fun crashedPage(): Tab {
        val tab = shownTab()
        awaitNewLoad(tab) { compose.runOnUiThread { tab.load(server.url("/named")) } }
        awaitFocus(tab)
        awaitNewLoad(tab) { endPageProcess(tab) }
        awaitFocus(tab)
        endPageProcess(tab)
        compose.waitUntil(5_000) { tab.crashed }
        TestPages.settle(compose, 500)
        return tab
    }

    /** Android hands the focus of the page that is gone to the address field, which nobody touched. */
    @Test
    fun aPageThatCrashedHasTheFocusAgainOnceReloaded() {
        val tab = crashedPage()
        assertFalse(focused(tab.session))
        compose.onNodeWithTag("address").assertIsNotFocused()
        awaitNewLoad(tab) { compose.onNodeWithText("Reload").performClick() }
        awaitFocus(tab)
    }

    /**
     * The same after the Tab was empty for a moment while its page kept the focus: the page is
     * still the one that had it when its process ends.
     */
    @Test
    fun aPageWhoseProcessEndedHasTheFocusAgainThoughItsTabWasEmpty() {
        val tab = shownTab()
        load(tab, "page")
        awaitFocus(tab)
        compose.runOnUiThread { tab.load("about:blank") }
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == "about:blank" }
        TestPages.settle(compose, 500)
        awaitNewLoad(tab) { compose.runOnUiThread { tab.load(server.url("/named")) } }
        awaitFocus(tab)
        awaitNewLoad(tab) { endPageProcess(tab) }
        awaitFocus(tab)
    }

    /** An address someone starts to type over the "This page stopped working." screen stays theirs. */
    @Test
    fun aPageThatCrashedLeavesTheAddressFieldItsFocus() {
        val tab = crashedPage()
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("half typed")
        TestPages.settle(compose, 500)
        compose.onNodeWithTag("address").assertIsFocused()
        awaitNewLoad(tab) { compose.runOnUiThread { tab.reload() } }
        TestPages.settle(compose, 1_000)
        compose.onNodeWithTag("address").assertIsFocused()
        assertFalse(focused(tab.session))
    }

    /** `about:blank` has the Start Page over it, and keys must not go to the empty page under that. */
    @Test
    fun aPageUnderTheStartPageLeavesTheFocus() {
        val tab = shownTab()
        load(tab, "page")
        awaitFocus(tab)
        compose.onNodeWithTag("address").performClick()
        compose.runOnUiThread { tab.load("about:blank") }
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == "about:blank" }
        TestPages.settle(compose, 500)
        holdWithTheWindow(tab)
        TestPages.settle(compose, 1_000)
        assertFalse(focused(tab.session))
    }

    /** Gives the focus to the window's own view, which has it while nothing on the screen wants it. */
    private fun holdWithTheWindow(tab: Tab) = TestPages.onMain {
        val keys = generateSequence(SessionViews.viewOf(tab.session)!!.parent) { it.parent }.first { it is ShortcutKeys } as ShortcutKeys
        keys.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        assertTrue(keys.requestFocus())
        keys.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        assertTrue("${keys.rootView.findFocus()} has the focus", keys.rootView.findFocus() === keys)
    }

    /**
     * After a key, the focus moves by keys. A page keeps each arrow and Tab key it gets, so it
     * waits for the person to move there, or to touch it.
     */
    @Test
    fun aPageLeavesTheFocusToSomeoneWhoUsesKeys() {
        val tab = shownTab()
        load(tab, "page")
        awaitFocus(tab)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            automation.injectInputEvent(KeyEvent(now, now, action, KeyEvent.KEYCODE_TAB, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD), true)
        }
        compose.waitUntil(5_000) { TestPages.onMain { !SessionViews.viewOf(tab.session)!!.isInTouchMode } }
        // Without touch, a view that gives up the focus makes Android give it to the next one.
        holdWithTheWindow(tab)
        load(tab, "again")
        TestPages.settle(compose, 1_000)
        assertFalse(focused(tab.session))
        TestPages.tapOnScreen(tab)
        awaitFocus(tab)
    }
}
