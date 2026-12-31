package app.jrny.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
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
    val compose = patientActivityRule<MainActivity>()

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
     * click, focus, blur and fullscreen error, so a failure says what it saw. A click that no
     * touch came with is noted as "untouched" and asks for nothing: a tap that comes as the page
     * first draws can reach it only as a click the engine makes, with none of the touch's own
     * events (see [TestPages.tapPage]), and the engine gives fullscreen to no such click.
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
            "var touched=false;addEventListener('touchstart',function(){touched=true},true);" +
            "b.onclick=function(){if(!touched&&!navigator.userActivation.isActive)return note('untouched');note('click');var t=$target;if(t===v)b.style.display='none';" +
            "t.requestFullscreen().then(function(){document.title='in'},function(e){note('denied '+e.message);document.title='denied'})}</script>"

    /**
     * One tap, as a person gives, makes [target] fullscreen at once: no second tap, no refusal and
     * no blur. Only a tap whose touch never reached the page, which notes no click, is given again.
     */
    private fun oneTapMakesFullscreen(target: String) {
        val tab = shownTab()
        val started = TestServer(mapOf("/fullscreen" to page(target))).also { server = it }
        compose.runOnUiThread { tab.load(started.url("/fullscreen")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "ready" }
        oneTapMakesFullscreen(tab)
    }

    private fun oneTapMakesFullscreen(tab: Tab) {
        fun seen() = TestPages.runInPage(tab, "document.body.dataset.seen || ''").orEmpty()
        repeat(5) {
            if (!seen().contains("click")) {
                TestPages.settle(compose, 300)
                TestPages.tapOnScreen(tab)
                runCatching { compose.waitUntil(3_000) { seen().contains("click") } }
            }
        }
        assertEquals("the page never heard the tap, it saw: ${seen()}", 1, Regex("click").findAll(seen()).count())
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

    /**
     * Going back to a Tab gives its page the focus too, though it doesn't load again, and one tap
     * makes it fullscreen. The page itself hears of the focus only with the first touch: the
     * engine makes a session the active one on a touch or a key, and the app has no say in it.
     */
    @Test
    fun aTabSomeoneGoesBackToHasTheFocus() {
        shownTab()
        val started = TestServer(mapOf("/fullscreen" to page("b"), "/other" to "<title>other</title><p>Page")).also { server = it }
        val profile = browser().active.value!!.profile
        fun open(path: String, title: String): Tab {
            compose.runOnUiThread { browser().openLinkInProfile(profile, started.url(path)) }
            compose.waitUntil(15_000) { shownTab().let { !it.isLoading && it.title == title } }
            return shownTab()
        }
        val first = open("/fullscreen", "ready")
        TestPages.runInPage(first, "document.body.dataset.kept = 'yes'")
        open("/other", "other")
        val back = browser().active.value!!.tabs.single { it.url == started.url("/fullscreen") }
        compose.runOnUiThread { browser().selectTab(profile, back.id) }
        compose.waitUntil(5_000) { TestPages.onMain { SessionViews.viewOf(first.session)?.hasFocus() == true } }
        assertEquals("the page loaded again", "yes", TestPages.runInPage(first, "document.body.dataset.kept")?.trim('"'))
        // It heard a blur as its Tab was left. What counts is what it hears from here.
        TestPages.runInPage(first, "document.body.dataset.seen = ''; true")
        oneTapMakesFullscreen(first)
        // Its page drew long ago, so the very first tap must have been a touch.
        val saw = TestPages.runInPage(first, "document.body.dataset.seen")
        assertFalse("the page saw: $saw", saw.orEmpty().contains("untouched"))
    }

    @Test
    fun aTapMakesABoxFullscreen() = oneTapMakesFullscreen("b")

    @Test
    fun aTapMakesTheWholePageFullscreen() = oneTapMakesFullscreen("document.documentElement")

    @Test
    fun aTapMakesAVideoFullscreen() = oneTapMakesFullscreen("v")
}
