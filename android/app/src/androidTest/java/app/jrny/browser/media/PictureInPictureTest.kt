package app.jrny.browser.media

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** In the real window: a fullscreen video that plays floats when the person leaves the app (SPEC, "Fullscreen video"). */
@RunWith(AndroidJUnit4::class)
class PictureInPictureTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private var server: TestServer? = null

    @After
    fun close() {
        server?.close()
    }

    /** Opens [url] as a link from another app does, and returns its Tab once it shows the page. */
    private fun open(url: String): Tab {
        compose.activityRule.scenario.onActivity { it.browser!!.openIncomingLink(url) }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor)
            }
            tab != null
        }
        return tab!!
    }

    private fun floating(): Boolean {
        var floating = false
        compose.activityRule.scenario.onActivity { floating = it.isInPictureInPictureMode }
        return floating
    }

    @Test
    fun aPlayingFullscreenVideoFloatsWhenThePersonLeaves() {
        val pages = TestServer(
            mapOf("/video" to tonePage("<video id=a loop style='width:100%;height:50vh'></video>", onTap = "a.play();a.requestFullscreen()")),
        ).also { server = it }
        val tab = open(pages.url("/video"))
        // The first Tab opens with the keyboard up for an address, over the page.
        Espresso.closeSoftKeyboard()
        TestPages.await("loaded") { tab.title == "song page" && !tab.isLoading }
        TestPages.await("page on screen") { SessionViews.viewOf(tab.session) != null }
        repeat(5) {
            if (!TestPages.onMain { tab.fullscreen != null && tab.media?.playing == true }) {
                TestPages.tapPage(tab)
                runCatching { TestPages.await("fullscreen and playing", 3_000) { tab.fullscreen != null && tab.media?.playing == true } }
            }
        }
        TestPages.await("fullscreen and playing") { tab.fullscreen != null && tab.media?.playing == true }
        // The page view the video left had the focus. Giving it up must not end fullscreen.
        TestPages.settle(compose, 1_000)
        assertTrue("the video left fullscreen by itself", TestPages.onMain { tab.fullscreen != null })

        // The window learns that it may float at its next frame, which the test's clock draws here.
        compose.waitForIdle()
        // Home, as the person presses it.
        // Read to the end, so the key has been sent when the wait starts.
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME")
            .let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { out -> out.readBytes() } }
        runCatching { TestPages.await("floating") { floating() } }.onFailure { timedOut ->
            var state = ""
            compose.activityRule.scenario.onActivity { state = "${it.lifecycle.currentState}, focused ${it.hasWindowFocus()}" }
            throw AssertionError("Not floating after Home: activity $state, playing ${tab.media?.playing}, fullscreen ${tab.fullscreen != null}", timedOut)
        }
        // The video plays on in the floating window.
        Thread.sleep(1_000)
        TestPages.await("still playing") { tab.media?.playing == true }
        compose.runOnUiThread { tab.exitFullscreen() }
    }
}
