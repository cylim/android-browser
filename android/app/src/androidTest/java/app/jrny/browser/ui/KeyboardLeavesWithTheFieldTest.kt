package app.jrny.browser.ui

import android.os.SystemClock
import android.view.Choreographer
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The keyboard goes with the address field it came up for. An empty Tab's field asks for the
 * keyboard as it shows; a link that opens a new Tab in that moment replaces the field with a
 * page where nothing takes typing, and the keyboard must not stay over it.
 *
 * The window runs on its own frames here, as for a person: a Compose test rule would hold the
 * frames between its own checks.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardLeavesWithTheFieldTest {

    @get:Rule
    val window = ActivityScenarioRule(MainActivity::class.java)

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { window.scenario }

    private lateinit var activity: MainActivity

    private fun browser(): BrowserState {
        window.scenario.onActivity { activity = it }
        await("the browser") { activity.browser?.active?.value != null }
        return onMain { activity.browser!! }
    }

    /** Whether the keyboard shows. Call it on the main thread, as [await] does. */
    private fun keyboardShows(): Boolean =
        ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    /** Whether a field of the window has the focus and takes typing. Call it on the main thread. */
    private fun fieldTakesTyping(): Boolean = activity.window.decorView.findFocus()?.onCheckIsTextEditor() == true

    @Test
    fun aLinkThatOpensANewTabAsTheKeyboardComesUpTakesTheKeyboardAway() {
        val pages = (0..FRAMES).associate { "/page$it" to "<title>page</title><p>Nothing here takes typing.</p>" }
        TestServer(mapOf("/first" to "<title>first</title>") + pages).use { server ->
            val browser = browser()
            val profile = onMain { browser.active.value!!.profile }
            // Start from a page, with no keyboard, whatever Tab the window opened with.
            onMain { browser.openLinkInProfile(profile, server.url("/first")) }
            await("the first page", 30_000) { browser.active.value?.selected?.url == server.url("/first") }
            val left = mutableListOf<String>()
            // The empty Tab's field takes the focus and asks for the keyboard, which takes a few
            // frames to come. A link opens a new Tab that many frames after the empty Tab, so one
            // of them comes while the keyboard is on its way.
            for (frame in 0..FRAMES) {
                onMain { WindowCompat.getInsetsController(activity.window, activity.window.decorView).hide(WindowInsetsCompat.Type.ime()) }
                await("no keyboard, no field", 5_000) { !keyboardShows() && !fieldTakesTyping() }
                var linked = false
                var focusedAt = -1
                onMain {
                    browser.openTab(profile)
                    val frames = Choreographer.getInstance()
                    var count = 0
                    frames.postFrameCallback(object : Choreographer.FrameCallback {
                        override fun doFrame(frameTimeNanos: Long) {
                            if (focusedAt < 0 && fieldTakesTyping()) focusedAt = count
                            if (focusedAt < 0 || count - focusedAt < frame) {
                                count++
                                return frames.postFrameCallback(this)
                            }
                            browser.openLinkInProfile(profile, server.url("/page$frame"))
                            linked = true
                        }
                    })
                }
                await("the empty Tab's field asked for the keyboard", 10_000) { linked }
                await("the linked page", 30_000) { browser.active.value?.selected?.url == server.url("/page$frame") }
                // The keyboard may come up for a moment; it must be gone and stay gone.
                val until = SystemClock.uptimeMillis() + 2_500
                var shows = false
                while (SystemClock.uptimeMillis() < until) {
                    shows = onMain { keyboardShows() }
                    Thread.sleep(100)
                }
                if (shows) left += "$frame frames after the field took the focus"
            }
            assertTrue("the keyboard stayed over the new Tab's page: $left", left.isEmpty())
        }
    }

    /** A field of the page that a person taps keeps the keyboard it asked for. */
    @Test
    fun aPageFieldKeepsItsKeyboard() {
        val field = "<title>form</title><input style='position:fixed;left:0;top:0;width:100%;height:100%;font-size:32px'>"
        TestServer(mapOf("/first" to "<title>first</title>", "/form" to field)).use { server ->
            val browser = browser()
            val profile = onMain { browser.active.value!!.profile }
            onMain { browser.openLinkInProfile(profile, server.url("/first")) }
            await("the first page", 30_000) { browser.active.value?.selected?.url == server.url("/first") }
            onMain { WindowCompat.getInsetsController(activity.window, activity.window.decorView).hide(WindowInsetsCompat.Type.ime()) }
            await("no keyboard", 5_000) { !keyboardShows() }
            onMain { browser.openLinkInProfile(profile, server.url("/form")) }
            await("the form's Tab", 30_000) { browser.active.value?.selected?.url == server.url("/form") }
            val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
            await("the form", 30_000) { !tab.isLoading && tab.title == "form" }
            TestPages.tapPage(tab)
            await("the keyboard for the page's field", 5_000) { keyboardShows() }
            // The address field puts away a keyboard only its own fields asked for: this one stays.
            Thread.sleep(2_500)
            assertTrue("the page's field lost its keyboard", onMain { keyboardShows() })
        }
    }

    private companion object {
        /** The most frames after the field took the focus that the link comes; 12 is 200 ms at 60 Hz. */
        const val FRAMES = 12
    }
}
