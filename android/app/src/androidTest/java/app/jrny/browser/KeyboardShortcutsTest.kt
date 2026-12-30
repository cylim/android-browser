package app.jrny.browser

import android.os.SystemClock
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.page
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import app.jrny.browser.ui.focusPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The browser's Ctrl shortcuts, pressed while the page has the keyboard's focus, and their list for Meta+/. */
@RunWith(AndroidJUnit4::class)
class KeyboardShortcutsTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun tabs(): List<SavedTab> {
        compose.waitUntil(10_000) { browser().active.value != null }
        return browser().active.value!!.tabs
    }

    private fun selected(): SavedTab = tabs().single { it.selected }

    private fun shownTab(): Tab {
        val saved = selected()
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    /** Ctrl and [keyCode], with Shift when [shift], pressed and let go on the hardware keyboard. */
    private fun press(keyCode: Int, shift: Boolean = false) =
        pressWith(keyCode, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or (if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0))

    /** [keyCode] with [meta] held, or with nothing held, pressed and let go. */
    private fun pressWith(keyCode: Int, meta: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        instrumentation.sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
        compose.waitForIdle()
    }

    private val alt = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON

    /** Loads a page in the selected Tab and gives it the keyboard's focus. */
    private fun focusedPage(title: String, url: String = page("<title>$title</title><p>$title")) {
        val tab = shownTab()
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
        // A Tab restored from an earlier test can show its saved title before its page view is
        // made, and focusPage does nothing without the view.
        compose.waitUntil(5_000) { SessionViews.viewOf(tab.session) != null }
        compose.runOnUiThread { focusPage(tab) }
        compose.waitUntil(5_000) { SessionViews.viewOf(tab.session)?.hasFocus() == true }
    }

    @Test
    fun ctrlKeysOpenCloseAndSwitchTabsWhileThePageHasTheFocus() {
        focusedPage("first")
        val first = selected().id
        val before = tabs().size

        press(KeyEvent.KEYCODE_T)
        compose.waitUntil(10_000) { tabs().size == before + 1 }
        val added = selected().id
        assertTrue(added != first)
        // A new Tab opens with the keyboard up for an address. Put it away, and give the page the
        // focus again.
        Espresso.closeSoftKeyboard()
        focusedPage("second")

        press(KeyEvent.KEYCODE_TAB, shift = true)
        compose.waitUntil(10_000) { selected().id != added }
        press(KeyEvent.KEYCODE_TAB)
        compose.waitUntil(10_000) { selected().id == added }

        press(KeyEvent.KEYCODE_W)
        compose.waitUntil(10_000) { tabs().size == before && tabs().none { it.id == added } }
    }

    private fun <T> onWindow(ask: (android.view.View) -> T): T {
        var answer: T? = null
        compose.activityRule.scenario.onActivity { answer = ask(it.window.decorView) }
        return answer!!
    }

    /**
     * After a touch no view may have the focus, as once a Tab's page is gone. Android 10 and 12
     * then use up the first Tab, arrow or Page key to give a view the focus.
     */
    @Test
    fun theFirstKeyAfterATouchWorksWhileNothingHasTheFocus() {
        focusedPage("first")
        val first = selected().id
        press(KeyEvent.KEYCODE_T)
        compose.waitUntil(10_000) { selected().id != first }
        Espresso.closeSoftKeyboard()
        repeat(2) {
            val from = selected().id
            // Android 10 goes to touch mode only as a finger comes down. This one lifts without a tap.
            val at = onWindow { android.graphics.PointF(it.width / 2f, it.height / 2f) }
            val now = SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_CANCEL)) {
                InstrumentationRegistry.getInstrumentation().sendPointerSync(android.view.MotionEvent.obtain(now, now, action, at.x, at.y, 0))
            }
            compose.waitUntil(5_000) { onWindow { it.isInTouchMode } }
            assertTrue("a view in the window kept the focus", onWindow { window ->
                window.findFocus()?.clearFocus()
                window.findFocus().let { it == null || it is ShortcutKeys }
            })
            press(KeyEvent.KEYCODE_TAB)
            compose.waitUntil(5_000) { selected().id != from }
        }
    }

    @Test
    fun ctrlLPutsTheFocusInTheAddressField() {
        focusedPage("page")
        press(KeyEvent.KEYCODE_L)
        compose.onNodeWithTag("address").assertIsFocused()
    }

    @Test
    fun reloadAndFindRightAfterTheLastPrivateTabClosesDoNothing() {
        val before = tabs().size
        press(KeyEvent.KEYCODE_N, shift = true)
        compose.waitUntil(10_000) { selected().isPrivate }
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        // Pressed straight after each other, before the closed Tab leaves the Tab list.
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val now = SystemClock.uptimeMillis()
        for (key in listOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_F)) {
            InstrumentationRegistry.getInstrumentation().sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, meta))
            InstrumentationRegistry.getInstrumentation().sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0, meta))
        }
        compose.waitUntil(10_000) { tabs().size == before && tabs().none { it.isPrivate } }
    }

    @Test
    fun altArrowsAndTheMouseForwardButtonGoBackAndForward() {
        focusedPage("one")
        focusedPage("two")
        val tab = shownTab()
        // The right Alt is AltGr, which types, so it doesn't go back.
        pressWith(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON)
        Thread.sleep(1_000)
        assertEquals("two", tab.title)
        pressWith(KeyEvent.KEYCODE_DPAD_LEFT, alt)
        compose.waitUntil(15_000) { tab.title == "one" }
        pressWith(KeyEvent.KEYCODE_DPAD_RIGHT, alt)
        compose.waitUntil(15_000) { tab.title == "two" }
        pressWith(KeyEvent.KEYCODE_DPAD_LEFT, alt)
        compose.waitUntil(15_000) { tab.title == "one" }
        compose.runOnUiThread { focusPage(tab) }
        // The mouse's Forward button, as Android sends it.
        pressWith(KeyEvent.KEYCODE_FORWARD)
        compose.waitUntil(15_000) { tab.title == "two" }
    }

    @Test
    fun ctrlAndADigitGoesToThatTabAndCtrl9ToTheLast() {
        focusedPage("first")
        val first = selected().id
        press(KeyEvent.KEYCODE_T)
        compose.waitUntil(10_000) { selected().id != first }
        press(KeyEvent.KEYCODE_T)
        compose.waitUntil(10_000) { tabs().size >= 3 }
        val last = selected().id
        Espresso.closeSoftKeyboard()
        press(KeyEvent.KEYCODE_1)
        compose.waitUntil(10_000) { selected().id != last }
        val one = selected().id
        press(KeyEvent.KEYCODE_9)
        compose.waitUntil(10_000) { selected().id == last }
        // A place past the list's end goes nowhere.
        press(KeyEvent.KEYCODE_8)
        compose.waitForIdle()
        assertEquals(last, selected().id)
        press(KeyEvent.KEYCODE_1)
        compose.waitUntil(10_000) { selected().id == one }
    }

    /** A mouse wheel's turn of [turn] over the middle of [tab]'s page, with Ctrl held when [ctrl]. */
    private fun wheel(tab: Tab, turn: Float, ctrl: Boolean = true) {
        val place = IntArray(2)
        var size = 0 to 0
        compose.runOnUiThread {
            val view = SessionViews.viewOf(tab.session)!!
            view.getLocationOnScreen(place)
            size = view.width to view.height
        }
        val now = SystemClock.uptimeMillis()
        val pointer = arrayOf(android.view.MotionEvent.PointerProperties().apply { id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_MOUSE })
        val at = arrayOf(
            android.view.MotionEvent.PointerCoords().apply {
                x = place[0] + size.first / 2f
                y = place[1] + size.second / 2f
                setAxisValue(android.view.MotionEvent.AXIS_VSCROLL, turn)
            },
        )
        val meta = if (ctrl) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0
        val event = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_SCROLL, 1, pointer, at, meta, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
        InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true)
        event.recycle()
        compose.waitForIdle()
    }

    @Test
    fun ctrlAndTheMouseWheelZoomTheSiteAndTheWheelAloneDoesNot() {
        TestServer(mapOf("/page" to "<title>wheel</title><p>wheel")).use { server ->
            focusedPage("wheel", server.url("/page"))
            val tab = shownTab()
            wheel(tab, 1f)
            compose.waitUntil(10_000) { tab.zoom == 110 }
            wheel(tab, 1f)
            compose.waitUntil(10_000) { tab.zoom == 125 }
            wheel(tab, -1f)
            compose.waitUntil(10_000) { tab.zoom == 110 }
            // Without Ctrl the wheel scrolls the page and leaves the zoom.
            wheel(tab, 1f, ctrl = false)
            Thread.sleep(500)
            assertEquals(110, tab.zoom)
            wheel(tab, -1f)
            compose.waitUntil(10_000) { tab.zoom == 100 }
        }
    }

    @Test
    fun ctrlZoomsTheSiteBookmarksItAndPrintsIt() {
        TestServer(mapOf("/page" to "<title>zoomed</title><p>zoomed")).use { server ->
            focusedPage("zoomed", server.url("/page"))
            val tab = shownTab()
            press(KeyEvent.KEYCODE_EQUALS)
            compose.waitUntil(10_000) { tab.zoom == 110 }
            // Ctrl and + is Shift and = on this keyboard; the number pad's + too.
            press(KeyEvent.KEYCODE_EQUALS, shift = true)
            compose.waitUntil(10_000) { tab.zoom == 125 }
            press(KeyEvent.KEYCODE_NUMPAD_ADD)
            compose.waitUntil(10_000) { tab.zoom == 150 }
            press(KeyEvent.KEYCODE_MINUS)
            compose.waitUntil(10_000) { tab.zoom == 125 }
            press(KeyEvent.KEYCODE_0)
            compose.waitUntil(10_000) { tab.zoom == 100 }

            press(KeyEvent.KEYCODE_D)
            compose.waitUntil(10_000) { browser().bookmarks.value.any { it.url == server.url("/page") } }

            // Ctrl+P prints the page on screen. Android's print dialog would outlive the test, so
            // the window's printing is a stand-in here.
            val printed = mutableListOf<Tab>()
            compose.runOnUiThread { browser().run(Shortcut.Print, ShortcutRequests(print = { printed += it })) }
            assertEquals(listOf(tab), printed)
        }
    }

    @Test
    fun ctrlHAndCtrlJOpenHistoryAndDownloads() {
        focusedPage("page")
        press(KeyEvent.KEYCODE_H)
        compose.onNodeWithTag("close-panel").assertExists()
        compose.onAllNodesWithText("History").fetchSemanticsNodes().isNotEmpty().let(::assertTrue)
        press(KeyEvent.KEYCODE_J)
        compose.onAllNodesWithText("Downloads").fetchSemanticsNodes().isNotEmpty().let(::assertTrue)
    }

    @Test
    fun escStopsALoadingPageAndOtherwiseReachesThePage() {
        val tab = shownTab()
        // An address no one answers, which loads until the engine gives up.
        compose.runOnUiThread { tab.load("http://10.255.255.1/") }
        compose.waitUntil(10_000) { tab.isLoading }
        pressWith(KeyEvent.KEYCODE_ESCAPE)
        compose.waitUntil(3_000) { !tab.isLoading }

        // Once nothing loads, Esc is left to the page and the address field.
        compose.runOnUiThread { assertFalse(browser().run(Shortcut.Stop, ShortcutRequests())) }

        focusedPage("keys navigate", TestPages.titled("keys"))
        // F5 reloads, as Ctrl+R does.
        pressWith(KeyEvent.KEYCODE_F5)
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "keys reload" }
    }

    @Test
    fun theShortcutsAreListedForMetaSlash() {
        val groups = mutableListOf<KeyboardShortcutGroup>()
        compose.activityRule.scenario.onActivity { it.onProvideKeyboardShortcuts(groups, null, -1) }
        val listed = groups.flatMap { it.items }.map { it.label.toString() }
        assertEquals(Shortcut.entries.size, listed.size)
        assertTrue(listed.containsAll(listOf("New Tab", "Close Tab", "Next Tab", "Go to the address field", "Go to Tab 1", "Go to Tab 8", "Go to the last Tab", "Zoom in", "Forward")))
    }
}
