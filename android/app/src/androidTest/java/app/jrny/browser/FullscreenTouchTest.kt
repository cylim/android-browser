package app.jrny.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A person's tap makes a page fullscreen (SPEC, "Fullscreen video"). The tap goes through
 * Android's input, at a place on the screen, as a finger's does: into the window, down Compose's
 * views to the page. A touch handed to the page's view itself skips what the window does with a
 * tap, such as moving the focus, so it can't tell whether the engine still takes the page as the
 * focused one when the page asks.
 */
@RunWith(AndroidJUnit4::class)
class FullscreenTouchTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private var server: TestServer? = null

    @After
    fun closeServer() {
        server?.close()
    }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun shownTab(): Tab {
        compose.waitUntil(10_000) { browser().active.value != null }
        val saved: SavedTab = browser().active.value!!.tabs.single { it.selected }
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    /**
     * A page that one button fills. A tap on it asks for fullscreen, and the page names itself by
     * the answer. It also notes when its window loses or gets the focus, for a failure to tell.
     */
    private val page =
        "<title>ready</title><body style='margin:0'><button id=b style='position:fixed;inset:0;font-size:40px'>Fullscreen</button>" +
            "<script>function note(what){document.body.dataset.seen=(document.body.dataset.seen||'')+what+' '}" +
            "for (const type of ['blur','focus']) addEventListener(type, e => { if (e.target === window) note(type) });" +
            "b.onclick=function(){note('click');b.requestFullscreen().then(function(){document.title='in'},function(e){note(e.message);document.title='denied'})}</script>"

    /** Puts a finger down in the middle of [tab]'s page and lifts it, through Android's input. */
    private fun tapOnScreen(tab: Tab) {
        val (x, y) = TestPages.onMain {
            val view = SessionViews.viewOf(tab.session)!!
            val place = IntArray(2).also(view::getLocationOnScreen)
            place[0] + view.width / 2f to place[1] + view.height / 2f
        }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 60)) {
            val event = MotionEvent.obtain(down, time, action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(automation.injectInputEvent(event, true))
            event.recycle()
        }
    }

    @Test
    fun aTapOnThePageMakesItFullscreen() {
        val tab = shownTab()
        val started = TestServer(mapOf("/fullscreen" to page)).also { server = it }
        compose.runOnUiThread { tab.load(started.url("/fullscreen")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "ready" }
        // A page that has only just loaded may not take touches yet: a person would tap again.
        repeat(5) {
            if (tab.title == "ready") {
                TestPages.settle(compose, 300)
                tapOnScreen(tab)
                runCatching { compose.waitUntil(3_000) { tab.title != "ready" } }
            }
        }
        val seen = TestPages.runInPage(tab, "document.body.dataset.seen || ''").orEmpty()
        assertEquals("the page saw: $seen", "in", tab.title)
        // The page never hears that it lost the focus: a player may pause on blur.
        assertFalse("the page saw: $seen", seen.contains("blur"))
        compose.waitUntil(5_000) { tab.fullscreen != null }
        // The fullscreen view has the page's focus, so keys still reach the page.
        assertTrue(TestPages.onMain { SessionViews.viewOf(tab.session)?.hasFocus() == true })
        compose.runOnUiThread { tab.exitFullscreen() }
        compose.waitUntil(5_000) { tab.fullscreen == null }
        // Back in its Tab, the page keeps the focus.
        compose.waitUntil(5_000) { TestPages.onMain { SessionViews.viewOf(tab.session)?.hasFocus() == true } }
    }
}
