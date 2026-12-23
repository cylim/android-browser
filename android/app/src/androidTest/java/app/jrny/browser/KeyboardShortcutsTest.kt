package app.jrny.browser

import android.os.SystemClock
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The browser's Ctrl shortcuts, pressed while the page has the keyboard's focus, and their list for Meta+/. */
@RunWith(AndroidJUnit4::class)
class KeyboardShortcutsTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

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
    private fun press(keyCode: Int, shift: Boolean = false) {
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or (if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0)
        val now = SystemClock.uptimeMillis()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        instrumentation.sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
        compose.waitForIdle()
    }

    /** Loads a page in the selected Tab and gives it the keyboard's focus. */
    private fun focusedPage(title: String) {
        val tab = shownTab()
        compose.runOnUiThread { tab.load(page("<title>$title</title><p>$title")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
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
    fun theShortcutsAreListedForMetaSlash() {
        val groups = mutableListOf<KeyboardShortcutGroup>()
        compose.activityRule.scenario.onActivity { it.onProvideKeyboardShortcuts(groups, null, -1) }
        val listed = groups.flatMap { it.items }.map { it.label.toString() }
        assertEquals(Shortcut.entries.size, listed.size)
        assertTrue(listed.containsAll(listOf("New Tab", "Close Tab", "Next Tab", "Go to the address field")))
    }
}
