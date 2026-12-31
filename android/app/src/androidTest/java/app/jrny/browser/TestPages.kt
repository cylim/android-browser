package app.jrny.browser

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Pages and waits shared by the device tests. Every page is a `data:` URL, so no test needs the network. */
object TestPages {

    /** A `data:` page with [html] as its body. */
    fun page(html: String): String = "data:text/html," + Uri.encode(html)

    /**
     * A page whose title is "[name] <navigation type>": "navigate" on a fresh load, "reload" after
     * a reload and "back_forward" after back or forward, unless the page came back from the
     * back-forward cache as it was. A test can tell a real reload from none.
     */
    fun titled(name: String): String = page(
        "<title>$name</title><p>$name</p>" +
            "<script>document.title='$name '+performance.getEntriesByType('navigation')[0].type</script>",
    )

    /** Runs [block] on the main thread and returns its result. */
    fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** Waits until [condition], checked on the main thread, holds. */
    fun await(what: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!onMain(condition)) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for: $what")
            Thread.sleep(50)
        }
    }

    /**
     * Makes a Profile with [create] and leaves [active] the Active Profile. A new Profile becomes
     * the Active Profile, and the windows of [services] hear of each change a moment later: one
     * that opens in that moment shows the new Profile. So this returns once they heard of both.
     */
    fun createBehind(services: BrowserServices, active: ProfileId, create: suspend () -> Profile): Profile {
        val created = runBlocking { create() }
        await("the windows hear of the new Profile") { services.windows.active.value == created.id }
        runBlocking { services.repositories.profiles.activate(active) }
        await("the windows hear of the Active Profile") { services.windows.active.value == active }
        return created
    }

    /**
     * Taps the button [tag] of a bar or a page's question until [done], as a person taps again when
     * nothing happened. Such a button takes no tap until half a second after it shows and after its
     * window gets the focus (ArmedButton), and on a slow device the focus comes late, so a single
     * tap can go unheard. Each tap gets three seconds to work.
     */
    fun tapUntil(compose: ComposeTestRule, tag: String, timeoutMs: Long = 15_000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            // The button goes once its tap was heard.
            if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithTag(tag).performClick()
            if (runCatching { compose.waitUntil(3_000, done) }.isSuccess) return
            if (System.currentTimeMillis() > deadline) throw AssertionError("Tapping $tag did nothing")
        }
    }

    /**
     * Lets Compose run for [ms] of real time before a test says that something didn't happen.
     * Thread.sleep alone lets no frame through: the test's clock moves only while the test waits
     * for Compose, so a page that only the window would load is never loaded and the check passes
     * without having looked. This waits for Compose every 100 ms, so the window reacts to each
     * change as it comes.
     */
    fun settle(compose: ComposeTestRule, ms: Long) {
        val end = System.currentTimeMillis() + ms
        do {
            compose.waitForIdle()
            Thread.sleep(100)
        } while (System.currentTimeMillis() < end)
        compose.waitForIdle()
    }

    /**
     * Runs [script] in [tab]'s page, in Okapi's content script world, which sees the page's DOM,
     * and returns its result as JSON, or null when there was no page to run it in.
     */
    fun runInPage(tab: Tab, script: String, timeoutMs: Long = 15_000): String? {
        val done = CountDownLatch(1)
        var result: String? = null
        onMain {
            MainScope().launch {
                result = tab.evaluate(script)
                done.countDown()
            }
        }
        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) throw AssertionError("Script didn't finish: $script")
        return result
    }

    /**
     * Taps the middle of [tab]'s page, as a person would: a page may open a window or share only
     * on a tap. The touch goes to the page's view itself, so it lands whatever the window's size.
     *
     * In the first tenth of a second after a page loads, the engine may give the page none of a
     * touch's own events (pointerdown, touchstart, pointerup, touchend) and still turn it into a
     * click a moment later. The page then gets the click without the person's activation, so it
     * may not open a file field, a window or an app. On the emulator it lost 5 of 12 taps sent
     * right after the load and none of 48 sent 100 ms or more after it. So the tap waits until a
     * touch reaches the page, sending touches that are cancelled, which click nothing.
     */
    fun tapPage(tab: Tab) {
        awaitTouches(tab)
        touch(tab, MotionEvent.ACTION_UP)
    }

    /**
     * Puts a finger down in the middle of [tab]'s page and lifts it, through Android's input, so
     * the window does with the tap what it does with a person's, such as moving the focus.
     */
    fun tapOnScreen(tab: Tab) {
        val (x, y) = onMain {
            val view = SessionViews.viewOf(tab.session)!!
            val place = IntArray(2).also(view::getLocationOnScreen)
            place[0] + view.width / 2f to place[1] + view.height / 2f
        }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 60)) {
            val event = MotionEvent.obtain(down, time, action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(automation.injectInputEvent(event, true)) { "Android took no touch" }
            event.recycle()
        }
    }

    /** Sends [tab]'s page a touch down in its middle, and then [end]: up for a tap, cancel for none. */
    private fun touch(tab: Tab, end: Int) = onMain {
        val view = SessionViews.viewOf(tab.session)!!
        val down = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, end to down + 50)) {
            val event = MotionEvent.obtain(down, time, action, view.width / 2f, view.height / 2f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    /**
     * Waits until a touch reaches [tab]'s page as the engine's touchstart, sending cancelled
     * touches. A page without Okapi's content scripts, such as a `data:` page, can't tell, so it
     * is tapped at once. A page that a frame covers gets its touches in the frame, which the
     * probe doesn't hear, so after 2 seconds it is tapped anyway, past the time touches go missing.
     */
    private fun awaitTouches(tab: Tab) {
        val deadline = System.currentTimeMillis() + 2_000
        runInPage(tab, "window.okapiTouched = false; addEventListener('touchstart', () => { window.okapiTouched = true }, { capture: true }); true") ?: return
        while (runInPage(tab, "window.okapiTouched === true") != "true") {
            if (System.currentTimeMillis() > deadline) return
            touch(tab, MotionEvent.ACTION_CANCEL)
            Thread.sleep(50)
        }
    }

    /** Presses each of [keys], key codes of [KeyEvent], on [tab]'s page, as a keyboard would. */
    fun pressKeys(tab: Tab, vararg keys: Int) = onMain {
        val view = SessionViews.viewOf(tab.session)!!
        view.requestFocus()
        for (key in keys) {
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }
}
