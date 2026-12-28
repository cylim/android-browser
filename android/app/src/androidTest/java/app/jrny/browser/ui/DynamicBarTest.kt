package app.jrny.browser.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.Settings
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Bottom Bar slides away as the person scrolls a page down and comes back as they scroll up,
 * with the page's fixed footer above it, and a page can't keep it hidden (SPEC, "Bottom Bar").
 * The drags are real touches on the page's view, which the engine scrolls.
 */
@RunWith(AndroidJUnit4::class)
class DynamicBarTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private lateinit var server: TestServer
    private var onTop by mutableStateOf(false)

    @Before
    fun start() {
        server = TestServer(
            mapOf(
                "/long" to LONG,
                // Goes to its end by itself.
                "/end" to "<title>End</title>$LONG_BODY<script>setTimeout(() => scrollTo(0, 1e6), 300)</script>",
                "/other" to "<title>Other</title>$LONG_BODY",
                // Scrolls itself down once loaded, with no touch.
                "/scrolls" to "<title>Scrolls</title>$LONG_BODY<script>setTimeout(() => scrollTo(0, 3000), 300)</script>",
                // Once the bar is gone, it stops the person from scrolling, and draws its own bar.
                "/trap" to "<title>Trap</title>$LONG_BODY<script>addEventListener('touchend', () => setTimeout(() => {" +
                    "document.body.style.overflow = 'hidden';" +
                    "addEventListener('touchmove', e => e.preventDefault(), { passive: false });" +
                    "addEventListener('touchstart', e => e.preventDefault(), { passive: false });" +
                    "}, 100))</script>",
            ),
        )
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-dynamic-bar")))
            // A page from the start, so no empty Tab focuses the address field.
            tab.load(server.url("/long"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "Long" }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(TestTabs.tab(1, "Long", server.url("/long"), selected = true))), TestProfiles.ui(), settings = SettingsUi(Settings(addressBarTop = onTop))) }
            }
        }
    }

    @After
    fun stop() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        if (::server.isInitialized) server.close()
    }

    private fun load(path: String, title: String) {
        compose.runOnUiThread { tab.load(server.url(path)) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
        // Time to draw, and for the engine to know what can scroll.
        Thread.sleep(800)
        compose.waitForIdle()
    }

    private fun view(): PageGeckoView {
        var found: PageGeckoView? = null
        compose.runOnUiThread { found = SessionViews.viewOf(tab.session) as PageGeckoView }
        return found!!
    }

    /** A finger on the page from [from] to [to] of its height, as real touches through the window. */
    private fun drag(from: Float, to: Float) {
        val view = view()
        val at = IntArray(2)
        compose.runOnUiThread { view.getLocationOnScreen(at) }
        val x = at[0] + view.width / 2f
        val y0 = at[1] + view.height * from
        val y1 = at[1] + view.height * to
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y0, 0))
        // Slow at first, so the engine has said what the page does with the touch before it moves far.
        Thread.sleep(150)
        val steps = 20
        for (i in 1..steps) {
            val y = y0 + (y1 - y0) * i / steps
            instrumentation.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y, 0))
            Thread.sleep(16)
        }
        instrumentation.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y1, 0))
        Thread.sleep(500)
        compose.waitForIdle()
    }

    /** A tap on the page, [at] of its height down. */
    private fun tap(at: Float) {
        val view = view()
        val where = IntArray(2)
        compose.runOnUiThread { view.getLocationOnScreen(where) }
        val x = where[0] + view.width / 2f
        val y = where[1] + view.height * at
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, x, y, 0))
        compose.waitForIdle()
    }

    /** How much of the bar shows: 1 all of it, 0 none. */
    private fun barShows(): Float {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("bottom-bar-surface").fetchSemanticsNode()
        val top = bar.positionInRoot.y
        val height = bar.size.height
        return ((root.bottom - top) / height).coerceIn(0f, 1f)
    }

    /** Where the bar's top is, in the page view's pixels. */
    private fun barTopInView(): Int {
        val at = IntArray(2)
        val view = view()
        compose.runOnUiThread { view.getLocationOnScreen(at) }
        return compose.onNodeWithTag("bottom-bar-surface").fetchSemanticsNode().positionOnScreen.y.toInt() - at[1]
    }

    private fun capture(): Bitmap {
        val view = view()
        var shot: Bitmap? = null
        compose.runOnUiThread { view.capturePixels().accept { shot = it } }
        compose.waitUntil(10_000) { shot != null }
        return shot!!
    }

    private fun isGreen(pixel: Int) = Color.green(pixel) > 200 && Color.red(pixel) < 60 && Color.blue(pixel) < 60

    /** The rows of [shot], from the bottom, that the fixed footer covers in the middle. */
    private fun footerRows(shot: Bitmap): IntRange {
        val x = shot.width / 2
        val rows = (0 until shot.height).filter { isGreen(shot.getPixel(x, it)) }
        return if (rows.isEmpty()) IntRange.EMPTY else rows.first()..rows.last()
    }

    /**
     * The fixed footer's rows once [placed] holds for them, or the last rows seen after 3 seconds.
     * The engine draws the page at its new height a moment after the bar moves.
     */
    private fun footerRowsWhen(placed: (IntRange) -> Boolean): IntRange {
        var rows = footerRows(capture())
        val until = SystemClock.uptimeMillis() + 3_000
        while (!placed(rows) && SystemClock.uptimeMillis() < until) {
            Thread.sleep(200)
            rows = footerRows(capture())
        }
        return rows
    }

    @Test
    fun scrollingDownHidesTheBarAndScrollingUpBringsItBackWithTheFixedFooterAboveIt() {
        load("/long", "Long")
        assertTrue(barShows() == 1f)
        val barTop = barTopInView()
        // The footer stands right above the bar.
        val aboveBar = { rows: IntRange -> rows.last in (barTop - 16)..(barTop + 16) }
        val shown = footerRowsWhen(aboveBar)
        assertTrue("footer at $shown, bar from $barTop", shown.last in (barTop - 16)..(barTop + 16))

        drag(0.7f, 0.3f)
        assertTrue("bar shows ${barShows()}", barShows() == 0f)
        // The footer has gone down to the screen's edge with the bar.
        val height = view().height
        val hidden = footerRowsWhen { it.last >= height - 16 }
        assertTrue("footer at $hidden, page ends at $height", hidden.last >= height - 16 && height > barTop)

        drag(0.3f, 0.6f)
        assertTrue("bar shows ${barShows()}", barShows() == 1f)
        val back = footerRowsWhen(aboveBar)
        assertTrue("footer at $back, bar from ${barTopInView()}", back.last in (barTop - 16)..(barTop + 16))
    }

    @Test
    fun theEndOfAPageScrollsClearOfTheBarWhileItShows() {
        // The page goes to its end by itself, which leaves the bar where it is.
        load("/end", "End")
        Thread.sleep(700)
        assertTrue("bar shows ${barShows()}", barShows() == 1f)
        // The page's last part shows above the bar, not under it.
        val shot = capture()
        // The blue end is 300 CSS pixels tall (787 pixels on a phone, 600 on a tablet) and ends at
        // the bar's top. Were the page to end under the bar, this point, 90% of the blue's height
        // above the bar, would be above the blue.
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val y = barTopInView() - (300 * density * 0.9f).toInt()
        val pixel = shot.getPixel(shot.width / 2, y)
        assertTrue("not the blue end at $y: ${Integer.toHexString(pixel)}", Color.blue(pixel) > 200 && Color.red(pixel) < 60)
    }

    @Test
    fun aPageCantHideTheBarOrKeepItHidden() {
        // A page that scrolls itself doesn't move the bar.
        load("/scrolls", "Scrolls")
        Thread.sleep(700)
        assertTrue("bar shows ${barShows()}", barShows() == 1f)

        // A tap along the bottom edge, where the bar belongs, brings it back.
        load("/long", "Long")
        drag(0.7f, 0.3f)
        assertTrue(barShows() == 0f)
        tap(0.97f)
        assertTrue("bar shows ${barShows()}", barShows() == 1f)

        // So does the next page.
        drag(0.7f, 0.3f)
        assertTrue(barShows() == 0f)
        load("/other", "Other")
        assertTrue("bar shows ${barShows()}", barShows() == 1f)

        // A page that stops the person scrolling once the bar is gone can't keep it gone: the next
        // touch the page takes brings it back.
        load("/trap", "Trap")
        drag(0.7f, 0.3f)
        assertTrue(barShows() == 0f)
        Thread.sleep(300)
        drag(0.3f, 0.6f)
        assertTrue("bar shows ${barShows()}", barShows() == 1f)
    }

    /** Where the page view shows from on the screen, moved with the bar at the top: its top plus its translation. */
    private fun pageTopOnScreen(): Int {
        val at = IntArray(2)
        compose.runOnUiThread { view().getLocationOnScreen(at) }
        return at[1]
    }

    /** Where the bar at the top ends on the screen, as far as it shows. */
    private fun topBarEnd(): Float {
        val bar = compose.onNodeWithTag("bottom-bar-surface").fetchSemanticsNode()
        return bar.positionOnScreen.y + bar.size.height
    }

    /**
     * A drag as [drag] does, that checks after each move that the page starts where the bar ends:
     * [barEndAtRest], the bar's end on the screen while it shows whole, less how far it is drawn
     * slid up, as the views stand after each frame.
     */
    private fun dragCheckingThePageFollows(from: Float, to: Float, barEndAtRest: Float): List<String> {
        val view = view()
        val at = IntArray(2)
        compose.runOnUiThread { view.getLocationOnScreen(at) }
        val x = at[0] + view.width / 2f
        val y0 = at[1] + view.height * from
        val y1 = at[1] + view.height * to
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y0, 0))
        Thread.sleep(150)
        val steps = 20
        val gaps = mutableListOf<Float>()
        val seen = mutableListOf<String>()
        for (i in 1..steps) {
            val y = y0 + (y1 - y0) * i / steps
            instrumentation.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y, 0))
            Thread.sleep(16)
            // Compose draws a test's frames only as it waits for idle.
            compose.waitForIdle()
            compose.runOnUiThread {
                val page = IntArray(2).also(view::getLocationOnScreen)[1]
                gaps += page - (barEndAtRest - view.bar!!.drawnPx)
                view.bar!!.run { seen += "page $page drawn $drawnPx overlaid $overlaid moved ${view.translationY}" }
            }
        }
        instrumentation.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y1, 0))
        Thread.sleep(500)
        compose.waitForIdle()
        assertTrue("the page starts this far from the bar's end at each step: $gaps, bar end $barEndAtRest, $seen", gaps.all { kotlin.math.abs(it) <= 1.5f })
        return seen
    }

    /** How much of the bar at the top shows below the status bar: 1 all of it, 0 none. */
    private fun topBarShows(): Float {
        val bar = compose.onNodeWithTag("bottom-bar-surface").fetchSemanticsNode()
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val statusBar = bar.size.height - barSlides()
        return ((bar.positionInRoot.y + bar.size.height - window.top - statusBar) / barSlides()).coerceIn(0f, 1f)
    }

    private fun barSlides(): Float {
        var height = 0
        compose.runOnUiThread { height = view().bar!!.heightPx }
        return height.toFloat()
    }

    @Test
    fun theAddressBarAtTheTopSlidesUpWithThePageAndComesBack() {
        onTop = true
        load("/long", "Long")
        val bar = compose.onNodeWithTag("bottom-bar-surface").fetchSemanticsNode()
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("bar at ${bar.positionInRoot.y}", bar.positionInRoot.y == window.top)
        // The page starts under the bar, not behind it.
        val start = pageTopOnScreen()
        assertTrue("page from $start, bar ends at ${topBarEnd()}", kotlin.math.abs(start - topBarEnd()) <= 1.5f)
        // The fixed footer sits at the page's own end.
        val footer = footerRows(capture())
        assertTrue("footer at $footer, page ends at ${view().height}", footer.last >= view().height - 16)

        // Scrolling down slides it up, and the page follows its end at every step: no jump.
        val barEnd = topBarEnd()
        val slid = dragCheckingThePageFollows(0.7f, 0.3f, barEnd)
        assertTrue("bar shows ${topBarShows()}: $slid", topBarShows() == 0f)
        // The page now starts under the status bar, and its fixed footer stays on the screen.
        val visible = view().height - view().translationY.toInt()
        val hidden = footerRowsWhen { it.last in (visible - 16)..visible }
        assertTrue("footer at $hidden, page shows to $visible", hidden.last in (visible - 16)..visible)

        // Scrolling up brings it back, the page following it again, back where it started.
        dragCheckingThePageFollows(0.3f, 0.6f, barEnd)
        assertTrue("bar shows ${topBarShows()}", topBarShows() == 1f)
        assertTrue("page from ${pageTopOnScreen()}, started at $start", kotlin.math.abs(pageTopOnScreen() - start) <= 1)
        assertTrue("footer at the page's end", footerRowsWhen { it.last >= view().height - 16 }.last >= view().height - 16)
    }

    @Test
    fun aPageCantHideTheBarAtTheTopOrKeepItHidden() {
        onTop = true
        // A page that scrolls itself doesn't move it.
        load("/scrolls", "Scrolls")
        Thread.sleep(700)
        assertTrue("bar shows ${topBarShows()}", topBarShows() == 1f)

        // A tap along the top edge, where the bar belongs, brings it back.
        load("/long", "Long")
        drag(0.7f, 0.3f)
        assertTrue(topBarShows() == 0f)
        tap(0.02f)
        assertTrue("bar shows ${topBarShows()}", topBarShows() == 1f)

        // So does the next page.
        drag(0.7f, 0.3f)
        assertTrue(topBarShows() == 0f)
        load("/other", "Other")
        assertTrue("bar shows ${topBarShows()}", topBarShows() == 1f)

        // A page that stops the person scrolling once the bar is gone can't keep it gone.
        load("/trap", "Trap")
        drag(0.7f, 0.3f)
        assertTrue(topBarShows() == 0f)
        Thread.sleep(300)
        drag(0.3f, 0.6f)
        assertTrue("bar shows ${topBarShows()}", topBarShows() == 1f)

        // Moved to the bottom, the bar shows whole there.
        onTop = false
        compose.waitForIdle()
        assertTrue("bar shows ${barShows()}", barShows() == 1f)
    }

    private companion object {
        const val LONG_BODY = "<meta name='viewport' content='width=device-width'><body style='margin:0'>" +
            "<div style='height:6000px;background:linear-gradient(#ffffff,#cccccc)'></div>" +
            "<div style='height:300px;background:#0000ff'></div>" +
            "<div style='position:fixed;bottom:0;left:0;right:0;height:40px;background:#00ff00'></div>"
        const val LONG = "<title>Long</title>$LONG_BODY"
    }
}
