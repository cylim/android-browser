package app.jrny.browser.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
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
}
