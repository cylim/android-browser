package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A device path typed into the address field opens nothing and is searched for nowhere, and a bar
 * over the page says so in full (SPEC, "Address field"). Android cuts a toast to two lines.
 */
@RunWith(AndroidJUnit4::class)
class NotWebAddressUiTest {
    @get:Rule
    val compose = createComposeRule()

    private var tab: Tab? = null

    @After
    fun tearDown() {
        tab?.let { compose.runOnUiThread { it.destroy() } }
    }

    @Test
    fun aDevicePathTypedOpensNothingAndTheBarSaysWhy() = typedOpensNothingAndTheBarSaysWhy("file:/sdcard/Download/medical-report.pdf")

    /** A page written out in full, as a shared note may be, holds all of its text: it isn't searched for. */
    @Test
    fun aDataAddressTypedOpensNothingAndTheBarSaysWhy() = typedOpensNothingAndTheBarSaysWhy("data:text/html;base64,PGgxPlNlY3JldCBub3RlPC9oMT4=")

    private fun typedOpensNothingAndTheBarSaysWhy(typed: String) {
        val page = compose.runOnUiThread { Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-not-web"))).also { tab = it } }
        var note by mutableStateOf<PageNote?>(null)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    BrowserWindow(page, TestTabs.ui(), TestProfiles.ui(), links = LinksUi(note = note, showNote = { note = it }, dismissNote = { note = null }))
                }
            }
        }
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement(typed)
        compose.onNodeWithTag("address").performImeAction()
        compose.waitForIdle()
        compose.onNodeWithTag("not-web-address-prompt").assertIsDisplayed()
        compose.onNodeWithText("Okapi opens only web pages. This address wasn't sent to the search engine.").assertIsDisplayed()
        assertEquals(null, compose.runOnUiThread { page.url })
    }
}
