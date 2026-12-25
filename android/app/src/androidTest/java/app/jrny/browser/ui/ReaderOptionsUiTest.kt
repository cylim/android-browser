package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.ReaderBackground
import app.jrny.browser.settings.ReaderFont
import app.jrny.browser.settings.ReaderStyle
import app.jrny.browser.settings.Settings
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Reader view's options (SPEC, "Reader view"): font, text size and background, shown at once and kept in Settings. */
@RunWith(AndroidJUnit4::class)
class ReaderOptionsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val words = "Okapis live in the rainforest of the Congo, and they eat leaves, fruit and fungi. ".repeat(12)
    private val server = TestServer(mapOf("/story" to "<title>Okapis</title><article><h1>Okapis</h1><p>$words</p><p>$words</p></article>"))
    private lateinit var tab: Tab
    private var settings by mutableStateOf(Settings())

    @After
    fun cleanUp() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    @Test
    fun eachChoiceShowsInTheArticleAtOnceAndSettingsKeepIt() {
        compose.runOnUiThread { tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-reader-options"))) }
        compose.runOnUiThread { tab.load(server.url("/story")) }
        compose.waitUntil(20_000) { tab.readerable }
        // A Tab with a page, so the address field isn't asking for one.
        compose.setContent {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(all = listOf(TestTabs.one), selected = TestTabs.one),
                    TestProfiles.ui(),
                    settings = SettingsUi(settings, update = { change -> settings = change(settings) }),
                )
            }
        }
        compose.onNodeWithTag("reader-view").performClick()
        compose.waitUntil(10_000) { tab.reader != null }
        val first = tab.reader!!.look

        // The options are in the page menu, so the address field keeps its room for the site.
        compose.onNodeWithTag("reader-options").assertDoesNotExist()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-reader-options").performClick()
        compose.onNodeWithTag("reader-font-Serif").assertIsSelected()
        compose.onNodeWithTag("reader-font-Sans").performClick()
        compose.onNodeWithTag("reader-larger").performClick()
        compose.onNodeWithTag("reader-size").assertTextEquals("110%")
        compose.onNodeWithTag("reader-background-Sepia").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(ReaderStyle(ReaderFont.Sans, 110, ReaderBackground.Sepia), settings.reader)
        val now = tab.reader!!.look
        assertNotEquals(first, now)
        assertEquals(ReaderLook("#f4ecd8", "#4b3a28", "#6e5c48", "#8a4b08", sans = true, size = 110), now)
        compose.onNodeWithTag("reader-options-done").performClick()
        compose.onNodeWithTag("reader-options-dialog").assertDoesNotExist()
    }
}
