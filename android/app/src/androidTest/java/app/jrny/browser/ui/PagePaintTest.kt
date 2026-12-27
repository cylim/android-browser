package app.jrny.browser.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozilla.geckoview.GeckoSession
import org.junit.runner.RunWith

/**
 * A page that has drawn stays on screen (SPEC, "Browsing features"). GeckoView's TextureView
 * once took every frame for a new surface, and after a page stopped drawing the page area could
 * stay black for seconds. Each page here animates for a moment, then stands still, as a loading
 * page does. The engine must start drawing into a page's view once, not once a frame, and the
 * screen, read the way a person sees it, never loses the page.
 *
 * The screenshot is read in the page's own upper area, under the moving box. A bar over the page,
 * such as the cookie notice offer after three pages, and a keyboard still up from the empty Tab,
 * sit over its lower part and are no loss of the page.
 */
@RunWith(AndroidJUnit4::class)
class PagePaintTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val page = """
        <html><head><title>paint</title><style>
        body { margin: 0; background: #2e7d32; }
        #box { width: 40vw; height: 20vh; background: #fdd835; animation: move 0.3s linear 8; }
        @keyframes move { from { margin-left: 0 } to { margin-left: 50vw } }
        </style></head><body><div id=box></div></body></html>
    """.trimIndent()

    @Test
    fun aPageThatStopsDrawingStaysOnScreen() {
        TestServer((1..ROUNDS).associate { "/p$it" to page } + (1..ROUNDS).associate { "/blank$it" to "<title>blank</title>" }).use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var found: BrowserState? = null
                await("the browser") { scenario.onActivity { found = it.browser }; found?.active?.value != null }
                val browser = found!!
                val gaps = mutableListOf<String>()
                for (round in 1..ROUNDS) {
                    onMain { browser.openLinkInProfile(browser.active.value!!.profile, server.url("/blank$round")) }
                    await("blank $round", 30_000) { browser.active.value?.selected?.url == server.url("/blank$round") && !browser.tabFor(browser.active.value!!.selected).isLoading }
                    val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
                    // Each time the engine starts drawing into a new surface, it says so.
                    var starts = 0
                    onMain {
                        val page = tab.session.contentDelegate!!
                        // A proxy passes every call on, the interface's default methods too.
                        tab.session.contentDelegate = java.lang.reflect.Proxy.newProxyInstance(
                            GeckoSession.ContentDelegate::class.java.classLoader,
                            arrayOf(GeckoSession.ContentDelegate::class.java),
                        ) { _, method, args ->
                            if (method.name == "onFirstComposite") starts++
                            method.invoke(page, *(args ?: emptyArray()))
                        } as GeckoSession.ContentDelegate
                        tab.load(server.url("/p$round"))
                    }
                    try {
                        await("page $round", 30_000) { tab.url == server.url("/p$round") && tab.title == "paint" && !tab.isLoading }
                    } catch (e: AssertionError) {
                        throw AssertionError("page $round: " + onMain { "${tab.url} ${tab.title} ${tab.isLoading}" } + " requests " + server.requests.map { it.first })
                    }
                    val start = SystemClock.elapsedRealtime()
                    var greenSeen = false
                    var lastSeen = ""
                    while (SystemClock.elapsedRealtime() - start < WATCH_MS) {
                        val area = onMain { SessionViews.viewOf(tab.session)?.let { view -> IntArray(2).also(view::getLocationOnScreen).let { Rect(it[0], it[1], it[0] + view.width, it[1] + view.height) } } }
                        val shot = instrumentation.uiAutomation.takeScreenshot() ?: continue
                        val (black, green) = shares(shot, area ?: Rect(0, 0, shot.width, shot.height))
                        val middle = Integer.toHexString(shot.getPixel(shot.width / 2, shot.height / 2))
                        lastSeen = "${shot.width}x${shot.height} black $black green $green middle $middle"
                        shot.recycle()
                        if (green > 50) greenSeen = true
                        // Once the page has drawn, the page area is never black, nor only the backdrop.
                        if (greenSeen && green < 50) gaps += "page $round at ${SystemClock.elapsedRealtime() - start} ms: $black% black, $green% page, middle #$middle"
                        Thread.sleep(150)
                    }
                    if (!greenSeen) gaps += "page $round never showed (last: $lastSeen)"
                    val counted = onMain { starts }
                    if (counted > MAX_STARTS) gaps += "page $round: the engine started drawing $counted times"
                }
                assertEquals("the page area lost its page", emptyList<String>(), gaps)
            }
        }
    }

    /** Percentages of near-black and of the page's green in a band of the page's [area], from a quarter of its height to under a half: below the box, above any bar. */
    private fun shares(shot: Bitmap, area: Rect): Pair<Int, Int> {
        var black = 0
        var green = 0
        var all = 0
        val band = Rect(area.left.coerceAtLeast(0), area.top + area.height() / 4, area.right.coerceAtMost(shot.width), (area.top + area.height() * 9 / 20).coerceAtMost(shot.height))
        for (y in band.top until band.bottom step 16) {
            for (x in band.left until band.right step 16) {
                val c = shot.getPixel(x, y)
                val r = c shr 16 and 0xff
                val g = c shr 8 and 0xff
                val b = c and 0xff
                if (r < 16 && g < 16 && b < 16) black++
                if (r in 30..60 && g in 110..140 && b in 35..65) green++
                all++
            }
        }
        return black * 100 / all to green * 100 / all
    }

    private companion object {
        const val ROUNDS = 3

        /**
         * A new document starts the engine's drawing a few times (6 or 7 here); an animation's
         * frames must not (over 120 here when each frame was a new surface).
         */
        const val MAX_STARTS = 20
        const val WATCH_MS = 4_000L
    }
}
