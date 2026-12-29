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
     * A page that [target], one element filling it, makes fullscreen on a tap: `b` a box, the
     * whole page or `v` a playing video. The page names itself by the answer, and notes each
     * click, focus, blur and fullscreen error, so a failure says what it saw.
     */
    private fun page(target: String) =
        "<title>ready</title><body style='margin:0'>" +
            "<canvas id=c width=160 height=90></canvas>" +
            "<video id=v muted autoplay playsinline style='position:fixed;inset:0;width:100%;height:100%'></video>" +
            "<button id=b style='position:fixed;inset:0;font-size:40px;opacity:.8'>Fullscreen</button>" +
            "<script>function note(what){document.body.dataset.seen=(document.body.dataset.seen||'')+what+' '}" +
            "for (const type of ['blur','focus']) addEventListener(type, e => { if (e.target === window) note(type) });" +
            "document.addEventListener('fullscreenerror', () => note('fullscreenerror'));" +
            "var c=document.getElementById('c');(function draw(){c.getContext('2d').fillRect(0,0,160,90);requestAnimationFrame(draw)})();" +
            "v.srcObject=c.captureStream();" +
            "b.onclick=function(){note('click');var t=$target;if(t===v)b.style.display='none';" +
            "t.requestFullscreen().then(function(){document.title='in'},function(e){note('denied '+e.message);document.title='denied'})}</script>"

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

    /**
     * One tap, as a person gives, makes [target] fullscreen at once: no second tap, no refusal and
     * no blur. Only a tap that never reached the page, which notes no click, is given again.
     */
    private fun oneTapMakesFullscreen(target: String) {
        val tab = shownTab()
        val started = TestServer(mapOf("/fullscreen" to page(target))).also { server = it }
        compose.runOnUiThread { tab.load(started.url("/fullscreen")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "ready" }
        fun seen() = TestPages.runInPage(tab, "document.body.dataset.seen || ''").orEmpty()
        repeat(5) {
            if (!seen().contains("click")) {
                TestPages.settle(compose, 300)
                tapOnScreen(tab)
                runCatching { compose.waitUntil(3_000) { seen().contains("click") } }
            }
        }
        assertEquals("the page never heard the tap", 1, Regex("click").findAll(seen()).count())
        runCatching { compose.waitUntil(3_000) { tab.title != "ready" } }
        val saw = seen()
        assertEquals("the page saw: $saw", "in", tab.title)
        assertFalse("the page saw: $saw", saw.contains("denied") || saw.contains("fullscreenerror"))
        // The page never hears that it lost the focus: a player may pause on blur.
        assertFalse("the page saw: $saw", saw.contains("blur"))
        compose.waitUntil(5_000) { tab.fullscreen != null }
        // It stays fullscreen: the engine doesn't end it once the window has moved the page.
        TestPages.settle(compose, 1_000)
        assertTrue(TestPages.onMain { tab.fullscreen != null })
        assertEquals("true", TestPages.runInPage(tab, "document.fullscreenElement !== null")?.trim('"'))
        // The fullscreen view has the page's focus, so keys still reach the page.
        assertTrue(TestPages.onMain { SessionViews.viewOf(tab.session)?.hasFocus() == true })
        compose.runOnUiThread { tab.exitFullscreen() }
        compose.waitUntil(5_000) { tab.fullscreen == null }
        // Back in its Tab, the page keeps the focus.
        compose.waitUntil(5_000) { TestPages.onMain { SessionViews.viewOf(tab.session)?.hasFocus() == true } }
    }

    @Test
    fun aTapMakesABoxFullscreen() = oneTapMakesFullscreen("b")

    @Test
    fun aTapMakesTheWholePageFullscreen() = oneTapMakesFullscreen("document.documentElement")

    @Test
    fun aTapMakesAVideoFullscreen() = oneTapMakesFullscreen("v")
}
