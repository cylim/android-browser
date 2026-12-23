package app.jrny.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
 * A page's new windows (SPEC, "New windows"), in the real app: a `target=_blank` link or
 * `window.open` opens a Tab of the same Profile right after its opener, and `window.close()` or
 * Back shows the opener again.
 */
@RunWith(AndroidJUnit4::class)
class NewWindowTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val servers = mutableListOf<TestServer>()

    @After
    fun closeServers() = servers.forEach(TestServer::close)

    private fun serve(pages: Map<String, String>) = TestServer(pages).also { servers += it }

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

    /** The selected Tab, live. */
    private fun shownTab(): Tab {
        val saved = selected()
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    private fun load(url: String, title: String): Tab {
        val tab = shownTab()
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
        return tab
    }

    /** Taps the middle of [tab]'s page, as a person would: a page may open a window only on a tap. */
    private fun tapPage(tab: Tab) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = SessionViews.viewOf(tab.session)!!
            val down = SystemClock.uptimeMillis()
            for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 50)) {
                val event = MotionEvent.obtain(down, time, action, view.width / 2f, view.height / 2f, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                view.dispatchTouchEvent(event)
                event.recycle()
            }
        }
    }

    /** Taps [opener]'s page until another Tab is selected, its window, and returns that one. */
    private fun openWindowFrom(opener: Tab, openerId: SavedTab): SavedTab {
        // A page that has only just loaded may not take touches yet: a person would tap again.
        repeat(5) {
            if (selected().id == openerId.id) {
                tapPage(opener)
                runCatching { compose.waitUntil(3_000) { selected().id != openerId.id } }
            }
        }
        compose.waitUntil(10_000) { selected().id != openerId.id }
        return selected()
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** A page titled [title] whose whole body is [element], a link or a button to tap. */
    private fun fullPage(title: String, element: String) =
        "<title>$title</title><body style='margin:0'>$element</body>"

    @Test
    fun aLinkToANewWindowOpensATabRightAfterItsOpenerWithHistoryAndBackReturns() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a target=_blank href='/child' style='position:fixed;inset:0'>open</a>"),
                "/child" to "<title>child</title>",
            ),
        )
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val before = tabs().size
        val child = openWindowFrom(opener, openerTab)

        assertEquals(before + 1, tabs().size)
        assertEquals(tabs().indexOfFirst { it.id == openerTab.id } + 1, tabs().indexOfFirst { it.id == child.id })
        assertEquals(openerTab.profileId, child.profileId)
        assertFalse(child.isPrivate)
        val window = shownTab()
        compose.waitUntil(15_000) { !window.isLoading && window.title == "child" && window.url == server.url("/child") }
        // It is a Tab like any other: the page goes into the history, and the Tab is saved.
        compose.waitUntil(10_000) { browser().visits.value.any { it.url == server.url("/child") } }
        compose.waitUntil(10_000) { selected().url == server.url("/child") }
        assertTrue(browser().isLive(openerTab.id))

        // Back past its first page closes it, shows the opener again, and leaves no closed Tab to reopen.
        back()
        compose.waitUntil(10_000) { tabs().none { it.id == child.id } && selected().id == openerTab.id }
        assertTrue(browser().recentlyClosed.value?.second.orEmpty().none { it.url == server.url("/child") })
    }

    @Test
    fun aSignInWindowReachesItsOpenerAndClosingItselfShowsTheOpenerAgain() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<button style='position:fixed;inset:0;width:100%;height:100%' onclick=\"window.open('/signin')\">sign in</button>"),
                "/signin" to "<title>sign in</title><script>setTimeout(function(){window.opener.document.title='signed in';window.close()},1000)</script>",
            ),
        )
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val child = openWindowFrom(opener, openerTab)
        compose.waitUntil(15_000) { tabs().none { it.id == child.id } }
        compose.waitUntil(10_000) { selected().id == openerTab.id }
        compose.waitUntil(10_000) { opener.title == "signed in" }
    }

    @Test
    fun aWindowFromAPrivateTabIsAPrivateTab() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a target=_blank href='/child' style='position:fixed;inset:0'>open</a>"),
                "/child" to "<title>child</title>",
            ),
        )
        val profile = browser().active.value!!.profile
        compose.runOnUiThread { browser().openPrivateTab(profile) }
        compose.waitUntil(10_000) { selected().isPrivate }
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val child = openWindowFrom(opener, openerTab)
        assertTrue(child.isPrivate)
        assertEquals(tabs().indexOfFirst { it.id == openerTab.id } + 1, tabs().indexOfFirst { it.id == child.id })
        val window = shownTab()
        compose.waitUntil(15_000) { window.title == "child" }
        assertTrue(window.profile.isPrivate)
        compose.runOnUiThread {
            browser().closeTab(child.id)
            browser().closeTab(openerTab.id)
        }
    }

    @Test
    fun aPopupWithoutATapStaysBlocked() {
        val server = serve(
            mapOf("/opener" to "<title>loading</title><script>onload=function(){document.title=window.open('/child')?'opened':'blocked'}</script>"),
        )
        val before = tabs().size
        load(server.url("/opener"), "blocked")
        Thread.sleep(1_000)
        assertEquals(before, tabs().size)
    }

    @Test
    fun anOpenerStaysLiveWhileItsWindowIs() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a target=_blank href='/child' style='position:fixed;inset:0'>open</a>"),
                "/child" to "<title>child</title>",
            ),
        )
        val profile = browser().active.value!!.profile
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val child = openWindowFrom(opener, openerTab)
        fun openOther(): app.jrny.browser.tab.TabId {
            val last = selected().id
            compose.runOnUiThread { browser().openTab(profile) }
            compose.waitUntil(10_000) { selected().id != last }
            return selected().id
        }
        // Three other Tabs, then the window again: the opener is the least recently shown.
        val others = List(3) { openOther() }
        compose.runOnUiThread { browser().selectTab(profile, child.id) }
        compose.waitUntil(10_000) { selected().id == child.id }
        // A sixth live Tab: the oldest that isn't an opener unloads instead.
        val sixth = openOther()
        compose.waitUntil(10_000) { browser().isLive(sixth) && browser().liveTabCount <= 5 }
        assertTrue(browser().isLive(openerTab.id))
        assertTrue(browser().isLive(child.id))
        assertFalse(browser().isLive(others.first()))
        // The Tabs this test opened close again.
        (others + sixth + child.id).forEach { id -> compose.runOnUiThread { browser().closeTab(id) } }
    }
}
