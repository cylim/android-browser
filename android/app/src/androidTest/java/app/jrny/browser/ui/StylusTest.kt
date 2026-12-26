package app.jrny.browser.ui

import app.jrny.browser.LeavesTabsAsFound
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A stylus works as a finger does (SPEC, "Mouse"): a pen's tap on the address field starts
 * typing an address there, and one on a page's field gives that field the focus. Android sends a
 * pen's touches with TOOL_TYPE_STYLUS, which Compose and the engine each handle themselves.
 */
@RunWith(AndroidJUnit4::class)
class StylusTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val server = TestServer(mapOf("/form" to "<title>form</title><input id=q style='position:fixed;top:0;left:0;width:100%;height:100%'><script>addEventListener('pointerdown',function(e){document.documentElement.dataset.pointer=e.pointerType},true)</script>"))

    @After
    fun tearDown() = server.close()

    /** A pen's tap at ([x], [y]) in [view], as Android sends it from a stylus. */
    private fun penTap(view: View, x: Float, y: Float) = onMain {
        val down = SystemClock.uptimeMillis()
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 80)) {
            val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 0.6f; size = 0.01f })
            val event = MotionEvent.obtain(down, time, action, 1, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private fun openForm(): Tab {
        val url = server.url("/form")
        compose.activityRule.scenario.onActivity { it.browser!!.openIncomingLink(url) }
        var shown: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                shown = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor)
            }
            shown != null
        }
        await("form loaded") { shown!!.title == "form" && !shown!!.isLoading }
        return shown!!
    }

    @Test
    fun aPenTapOnAPagesFieldFocusesIt() {
        val tab = openForm()
        compose.waitForIdle()
        val view = onMain { SessionViews.viewOf(tab.session)!! }
        // The first touches after a load can go missing (TestPages.tapPage); a few taps are allowed.
        repeat(5) {
            if (TestPages.runInPage(tab, "document.activeElement && document.activeElement.id") != "\"q\"") {
                penTap(view, view.width / 2f, view.height / 2f)
                Thread.sleep(700)
            }
        }
        assertEquals("\"q\"", TestPages.runInPage(tab, "document.activeElement.id"))
        // The engine passes the pen on as one: the page's pointer events say "pen".
        assertEquals("\"pen\"", TestPages.runInPage(tab, "document.documentElement.dataset.pointer"))
    }

    @Test
    fun aPenTapOnTheAddressFieldStartsTypingThere() {
        openForm()
        compose.waitForIdle()
        val field = compose.onNodeWithTag("address").fetchSemanticsNode()
        val root = onMain { compose.activity.window.decorView }
        val center = field.boundsInWindow.center
        penTap(root, center.x, center.y)
        compose.waitUntil(5_000) {
            compose.onNodeWithTag("address").fetchSemanticsNode().config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Focused) { null } == true
        }
    }
}
