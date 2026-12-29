package app.jrny.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A mouse's middle click, or Ctrl+click, on a page's link opens it in a new Tab behind the shown
 * one, in the same Profile, and a Private Tab's link in a Private Tab (SPEC, "Mouse and keyboard").
 * A page can't open one by sending the click itself.
 */
@RunWith(AndroidJUnit4::class)
class MouseLinksTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val servers = mutableListOf<TestServer>()

    @After
    fun closeServers() = servers.forEach(TestServer::close)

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

    /**
     * A page whose whole body is a link to /target. It writes on its body what clicks reach it,
     * so a failure says whether the engine gave the page the click at all.
     */
    private fun linkPage(script: String = "") = serve(
        mapOf(
            "/links" to "<title>links</title><body style='margin:0'><a id=a href='/target' style='position:fixed;inset:0'>target</a>" +
                "<script>for (const type of ['click','auxclick']) addEventListener(type, e => { document.body.dataset.seen = (document.body.dataset.seen || '') + type + e.button + (e.ctrlKey ? 'c' : '') + ' ' });$script</script>",
            "/target" to "<title>target</title>",
        ),
    )

    private fun serve(pages: Map<String, String>) = TestServer(pages).also { servers += it }

    private fun load(tab: Tab, url: String, title: String) {
        // The shown Tab may still be reloading the last test's page, whose server is closed. That
        // load's error page can land after this one starts and take its place: a person who saw
        // it would load the page again.
        repeat(2) {
            compose.runOnUiThread { tab.load(url) }
            compose.waitUntil(15_000) { !tab.isLoading && (tab.title == title || tab.loadError != null) }
            if (tab.title == title) return
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
    }

    /** Presses and releases [button] of a mouse over the middle of [tab]'s page, with [meta] keys held. */
    private fun click(tab: Tab, button: Int, meta: Int = 0) = TestPages.onMain {
        val view = SessionViews.viewOf(tab.session)!!
        val down = SystemClock.uptimeMillis()
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = view.width / 2f; y = view.height / 2f; pressure = 1f })
        fun send(action: Int, time: Long, buttons: Int) {
            val event = MotionEvent.obtain(down, time, action, 1, properties, coords, meta, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, down, button)
        send(MotionEvent.ACTION_UP, down + 80, 0)
    }

    private fun seen(tab: Tab): String? = TestPages.runInPage(tab, "document.body.dataset.seen || ''")

    /** Clicks [tab]'s link with [button] and [meta] until a new Tab opens, and gives it. */
    private fun openBehind(tab: Tab, button: Int, meta: Int = 0): SavedTab {
        val before = tabs().map { it.id }.toSet()
        // A page that has only just loaded may not take input yet: a person would click again.
        repeat(5) {
            if (tabs().all { it.id in before }) {
                compose.waitForIdle()
                click(tab, button, meta)
                runCatching { compose.waitUntil(3_000) { tabs().any { it.id !in before } } }
            }
        }
        val opened = tabs().firstOrNull { it.id !in before }
        assertTrue("no new Tab; the page saw: ${seen(tab)}", opened != null)
        return opened!!
    }

    private fun assertOpenedBehind(server: TestServer, opener: SavedTab, openerTab: Tab, opened: SavedTab) {
        assertEquals(server.url("/target"), opened.url)
        assertEquals(opener.profileId, opened.profileId)
        assertEquals(opener.isPrivate, opened.isPrivate)
        // The shown Tab stays, on its own page.
        assertEquals(opener.id, selected().id)
        assertEquals("links", openerTab.title)
        assertEquals(server.url("/links"), openerTab.url)
    }

    @Test
    fun aMiddleClickOnALinkOpensItInANewTabBehind() {
        val server = linkPage()
        val opener = selected()
        val tab = shownTab()
        load(tab, server.url("/links"), "links")
        val opened = openBehind(tab, MotionEvent.BUTTON_TERTIARY)
        assertOpenedBehind(server, opener, tab, opened)
        compose.runOnUiThread { browser().closeTab(opened.id) }
    }

    @Test
    fun aCtrlClickOnALinkOpensItInANewTabBehind() {
        val server = linkPage()
        val opener = selected()
        val tab = shownTab()
        load(tab, server.url("/links"), "links")
        val opened = openBehind(tab, MotionEvent.BUTTON_PRIMARY, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        assertOpenedBehind(server, opener, tab, opened)
        compose.runOnUiThread { browser().closeTab(opened.id) }
    }

    /** A link inside a frame, as a web mail app shows a message, opens behind as well. */
    @Test
    fun aMiddleClickOnALinkInAFrameOpensItInANewTabBehind() {
        val server = serve(
            mapOf(
                "/framed" to "<title>framed</title><body style='margin:0'><iframe src='/links' style='position:fixed;inset:0;border:0;width:100%;height:100%'></iframe>",
                "/links" to "<title>links</title><body style='margin:0'><a href='/target' style='position:fixed;inset:0'>target</a>",
                "/target" to "<title>target</title>",
            ),
        )
        val opener = selected()
        val tab = shownTab()
        load(tab, server.url("/framed"), "framed")
        val opened = openBehind(tab, MotionEvent.BUTTON_TERTIARY)
        assertEquals(server.url("/target"), opened.url)
        assertEquals(opener.profileId, opened.profileId)
        assertEquals(opener.id, selected().id)
        assertEquals(server.url("/framed"), tab.url)
        compose.runOnUiThread { browser().closeTab(opened.id) }
    }

    @Test
    fun aPrivateTabsLinkOpensInAPrivateTabBehind() {
        val server = linkPage()
        compose.waitUntil(10_000) { browser().active.value != null }
        compose.runOnUiThread { browser().openPrivateTab(browser().active.value!!.profile) }
        compose.waitUntil(10_000) { selected().isPrivate }
        val opener = selected()
        val tab = shownTab()
        load(tab, server.url("/links"), "links")
        val opened = openBehind(tab, MotionEvent.BUTTON_TERTIARY)
        assertTrue(opened.isPrivate)
        assertOpenedBehind(server, opener, tab, opened)
        compose.runOnUiThread {
            browser().closeTab(opened.id)
            browser().closeTab(opener.id)
        }
    }

    @Test
    fun aPageCantOpenATabBySendingTheClickItself() {
        val server = linkPage(
            "onload = () => setTimeout(() => { for (let i = 0; i < 3; i++) {" +
                "a.dispatchEvent(new MouseEvent('auxclick', { button: 1, bubbles: true, cancelable: true }));" +
                "} document.title = 'sent' }, 300)",
        )
        val tab = shownTab()
        val before = tabs().size
        load(tab, server.url("/links"), "sent")
        Thread.sleep(2_000)
        assertTrue("the page's own clicks reached it: ${seen(tab)}", seen(tab).orEmpty().contains("auxclick1"))
        assertEquals(before, tabs().size)
        assertEquals("sent", tab.title)
    }
}
