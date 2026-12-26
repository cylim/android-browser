package app.jrny.browser.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A panel and the Tab Overview follow a back swipe, and close only when it is let go (SPEC, "Layout"). */
@RunWith(AndroidJUnit4::class)
class PredictiveBackUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var tab: Tab

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-predictive-back")))
            // With a page, so the address field doesn't take the focus by itself.
            tab.load(titled("start"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "start navigate" }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(), TestProfiles.ui()) }
            }
        }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.width

    private fun event(progress: Float) = BackEventCompat(0f, 400f, progress, BackEventCompat.EDGE_LEFT)

    /** Waits for [done]. If it never comes, the failure gives the width before the swipe and the extension pages open. */
    private fun waitFor(what: String, full: Float, done: () -> Boolean) {
        runCatching { compose.waitUntil(5_000, done) }.onFailure {
            // Another back handler that is on would take the swipe, such as the one for an extension's page.
            val pages = compose.runOnUiThread { app.jrny.browser.engine.Extensions.pages.map { page -> page.extension.id } }
            throw AssertionError("$what: width $full before, extension pages open: $pages", it)
        }
    }

    /** Swipes back halfway on [tag], checks that it shrank, then gives up or lets go. */
    private fun swipeBack(tag: String, letGo: Boolean) {
        val full = width(tag)
        val back = compose.activity.onBackPressedDispatcher
        compose.runOnUiThread {
            back.dispatchOnBackStarted(event(0f))
            back.dispatchOnBackProgressed(event(0.5f))
        }
        // The handler collects the swipe in a coroutine of its own, which can run a frame later.
        waitFor("$tag shrinks while swiped", full) { width(tag) < full * 0.97f }
        compose.runOnUiThread { if (letGo) back.onBackPressed() else back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        if (!letGo) waitFor("$tag grows back", full) { kotlin.math.abs(width(tag) - full) <= 0.5f }
    }

    @Test
    fun aPanelFollowsTheSwipeAndClosesWhenLetGo() {
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()

        swipeBack("panel-Settings", letGo = false)
        compose.onNodeWithTag("panel-Settings").assertExists()

        swipeBack("panel-Settings", letGo = true)
        compose.onNodeWithTag("panel-Settings").assertDoesNotExist()
    }

    @Test
    fun theTabOverviewFollowsTheSwipeAndClosesWhenLetGo() {
        compose.onNodeWithTag("tab-count").performClick()

        swipeBack("tab-overview", letGo = false)
        compose.onNodeWithTag("tab-overview").assertExists()

        swipeBack("tab-overview", letGo = true)
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()
    }
}
