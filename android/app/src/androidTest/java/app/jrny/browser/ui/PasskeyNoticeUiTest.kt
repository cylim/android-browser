package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.ui.theme.JrnyTheme
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The bar under a sign-in that offers a passkey names the site, says why and what works instead (SPEC, "Passkeys"). */
@RunWith(AndroidJUnit4::class)
class PasskeyNoticeUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun itNamesTheSiteSaysWhatWorksAndGoesWhenDismissed() {
        var dismissed = 0
        compose.setContent { JrnyTheme { PasskeyNoticePrompt(SiteOrigin.of("https://github.com/login")!!, onDismiss = { dismissed++ }) } }
        compose.onNodeWithText(
            "github.com offers a passkey, which Okapi can't use yet. Sign in with your password or another way the site offers, or use another browser for the passkey.",
        ).assertExists()
        compose.onNodeWithTag("passkey-notice-dismiss").performClick()
        assertEquals(1, dismissed)
    }

    /** At twice the text size in a narrow window it takes three lines until tapped, and the whole text after. */
    @Test
    fun atALargeTextSizeItTakesThreeLinesUntilTapped() {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.FontScale(2f) then DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 640.dp)),
            ) { JrnyTheme { PasskeyNoticePrompt(SiteOrigin.of("https://github.com/login")!!, onDismiss = {}) } }
        }
        val short = compose.onNodeWithTag("passkey-notice-text").fetchSemanticsNode().size.height
        compose.onNodeWithTag("passkey-notice-text").performClick()
        compose.waitForIdle()
        val long = compose.onNodeWithTag("passkey-notice-text").fetchSemanticsNode().size.height
        assertTrue("three lines grew to all: $short to $long", long > short * 3 / 2)
    }
}
