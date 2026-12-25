package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The offer to hide cookie notices as a bar over a page (SPEC, "uBlock Origin, installed by default"). */
@RunWith(AndroidJUnit4::class)
class CookieOfferBarUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val server = TestServer(mapOf("/page" to "<title>page</title>"))
    private var tab: Tab? = null

    @After
    fun tearDown() {
        tab?.let { compose.runOnUiThread { it.destroy() } }
        server.close()
    }

    @Test
    fun theBarAsksWithTwoEqualAnswersOverAPageAndGoesOnceAnswered() {
        val page = compose.runOnUiThread { Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-cookie-bar"))).also { tab = it } }
        val answers = mutableListOf<Boolean>()
        var due by mutableStateOf(true)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    BrowserWindow(
                        page,
                        TestTabs.ui(),
                        TestProfiles.ui(),
                        links = LinksUi(cookieOffer = if (due) ({ answers += it; due = false }) else null),
                    )
                }
            }
        }
        // The Start Page asks in its own card, so no bar shows over it.
        compose.onNodeWithTag("cookie-offer-prompt").assertDoesNotExist()
        // The empty Tab opened with the keyboard up, in the address field, as it does for a
        // person, so the page loads from there.
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement(server.url("/page"))
        compose.onNodeWithTag("address").performImeAction()
        compose.waitUntil(15_000) { page.title == "page" }

        compose.onNodeWithTag("cookie-offer-prompt").assertIsDisplayed()
        val keep = compose.onNodeWithTag("cookie-bar-keep").assertIsDisplayed().getUnclippedBoundsInRoot()
        val hide = compose.onNodeWithTag("cookie-bar-hide").assertIsDisplayed().getUnclippedBoundsInRoot()
        // The same kind and size, so neither answer is the easier one.
        // Within a pixel, which the layout rounds one way or the other.
        assertEquals((keep.right - keep.left).value, (hide.right - hide.left).value, 1.5f)
        assertEquals((keep.bottom - keep.top).value, (hide.bottom - hide.top).value, 1.5f)
        assertTrue("a 48dp target", (keep.bottom - keep.top).value >= 47.5f)
        compose.onNodeWithTag("cookie-bar-hide").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("cookie-offer-prompt").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf(true), answers)
    }
}
