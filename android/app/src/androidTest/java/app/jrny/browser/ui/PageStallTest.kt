package app.jrny.browser.ui

import app.jrny.browser.LeavesTabsAsFound
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Menus, dialogs and a new page size never hold up the main thread while the page draws. The
 * engine resizes its drawing surface synchronously on the main thread, and a popup that took
 * the focus from the address field once resized the page with the keyboard while Android waited
 * for the popup to answer, so Android closed the app ("Pop-Up Window is not responding").
 */
@RunWith(AndroidJUnit4::class)
class PageStallTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val page = """
        <html><head><title>moving</title><style>
        body { margin: 0; background: #2e7d32; }
        #box { width: 30vw; height: 30vw; background: #fdd835; animation: move 0.4s linear infinite alternate; }
        @keyframes move { from { margin-left: 0 } to { margin-left: 60vw } }
        </style><script>onhashchange = function() { alert('x') }</script></head><body><div id=box></div></body></html>
    """.trimIndent()

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun tab(): Tab {
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(browser().active.value!!.selected) }
        return tab!!
    }

    @Test
    fun menusDialogsAndNewSizesDoNotStallTheMainThreadOverAMovingPage() {
        compose.waitUntil(15_000) { browser().active.value != null }
        TestServer(mapOf("/moving" to page)).use { server ->
            val tab = tab()
            compose.runOnUiThread { tab.load(server.url("/moving")) }
            compose.waitUntil(30_000) { !tab.isLoading && tab.title == "moving" }
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            Stalls().use { stalls ->
                repeat(ROUNDS) { round ->
                    stalls.round = round
                    stalls.during("profile menu") { openProfileMenu(); dismiss() }
                    stalls.during("page menu") {
                        compose.onNodeWithTag("page-menu").performClick()
                        compose.waitForIdle()
                        dismiss()
                    }
                    stalls.during("page dialog") {
                        compose.runOnUiThread { tab.load(server.url("/moving") + "#$round") }
                        compose.waitUntil(10_000) { compose.onAllNodesWithTag("page-alert").fetchSemanticsNodes().isNotEmpty() }
                        compose.onNodeWithTag("page-prompt-ok").performClick()
                        compose.waitForIdle()
                    }
                    // The keyboard goes down as the menu takes the focus, and the page grows.
                    stalls.during("profile menu from the address field") {
                        compose.onNodeWithTag("address").performClick()
                        compose.waitForIdle()
                        compose.waitUntil(5_000) { keyboardShows() }
                        SystemClock.sleep(KEYBOARD_MS)
                        openProfileMenu()
                        SystemClock.sleep(KEYBOARD_MS)
                        dismiss()
                        Espresso.closeSoftKeyboard()
                    }
                    if (compose.onAllNodesWithContentDescription("Hide sidebar").fetchSemanticsNodes().isNotEmpty()) {
                        stalls.during("new page size") {
                            compose.onNodeWithContentDescription("Hide sidebar").performClick()
                            compose.waitForIdle()
                            compose.onNodeWithContentDescription("Show sidebar").performClick()
                            compose.waitForIdle()
                        }
                    }
                }
                val longest = stalls.longest()
                Log.i(TAG, "longest main thread stalls, sorted: $longest")
                assertTrue("the main thread stalled in most rounds: $longest", longest.values.all { it[it.size / 2] < USUAL_STALL_MS })
                assertTrue("the main thread stalled: $longest", longest.values.all { it.last() < MAX_STALL_MS })
            }
        }
    }

    private fun keyboardShows(): Boolean {
        var shows = false
        compose.activityRule.scenario.onActivity {
            shows = ViewCompat.getRootWindowInsets(it.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return shows
    }

    /** Opens the Profile list: the Sidebar's switcher, or the Bottom Bar's avatar. */
    private fun openProfileMenu() {
        compose.waitForIdle()
        val switcher = compose.onAllNodesWithTag("profile-switcher").fetchSemanticsNodes()
        compose.onNodeWithTag(if (switcher.isNotEmpty()) "profile-switcher" else "profile-avatar").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("profile-list").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun dismiss() {
        Espresso.pressBack()
        compose.waitForIdle()
    }

    /**
     * Pings the main thread from another thread and keeps, for each step in each round, the
     * longest a ping waited: as long as an input event would have waited there.
     */
    private class Stalls : AutoCloseable {
        private val main = Handler(Looper.getMainLooper())
        private val longest = mutableMapOf<Pair<String, Int>, Long>()

        @Volatile var round = 0

        @Volatile private var step = "start"

        @Volatile private var running = true
        private val pinger = thread(name = "stall-pinger") {
            while (running) {
                val sent = SystemClock.uptimeMillis()
                val answered = CountDownLatch(1)
                main.post { answered.countDown() }
                answered.await(60, TimeUnit.SECONDS)
                val waited = SystemClock.uptimeMillis() - sent
                val now = step to round
                synchronized(longest) { if (waited > (longest[now] ?: -1)) longest[now] = waited }
                SystemClock.sleep(PING_MS)
            }
        }

        fun during(name: String, block: () -> Unit) {
            step = name
            block()
            step = "between"
        }

        /** For each step, the longest wait of each round, the shortest first. */
        fun longest(): Map<String, List<Long>> =
            synchronized(longest) { longest.entries.groupBy({ it.key.first }, { it.value }).mapValues { it.value.sorted() } }

        override fun close() {
            running = false
            pinger.join()
        }
    }

    private companion object {
        const val TAG = "PageStallTest"
        const val ROUNDS = 8
        const val PING_MS = 8L
        const val KEYBOARD_MS = 600L

        /** What a step may take in its middle round: short enough that a person barely notices. */
        const val USUAL_STALL_MS = 1_000L

        /**
         * What a step may take in any round: half of Android's 5 seconds for input. GitHub's
         * two-core tablet, which draws in software, once took 1,012 ms for a menu.
         */
        const val MAX_STALL_MS = 2_500L
    }
}
