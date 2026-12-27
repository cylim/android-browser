package app.jrny.browser.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.stopClockUntilShown
import app.jrny.browser.tab.DangerousSite
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The way past a dangerous site says what it is reported for, and "Visit anyway" waits a moment (SPEC, "Error pages"). */
@RunWith(AndroidJUnit4::class)
class DangerDialogUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun itSaysWhatTheSiteIsReportedForAndVisitWaitsAMoment() {
        var visited = 0
        val site = DangerousSite("https://itisatrap.org/firefox/its-a-trap.html", "itisatrap.org", DangerousSite.Danger.Deceptive)
        compose.mainClock.autoAdvance = false
        compose.setContent { JrnyTheme { DangerDialog(site, onVisit = { visited++ }, onDismiss = {}) } }
        compose.stopClockUntilShown("danger-visit")
        Thread.sleep(500)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("danger-visit").performClick()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0, visited)
        compose.onNodeWithText("Visit itisatrap.org anyway?").assertExists()
        compose.onNodeWithText("Safe Browsing reports this site as deceptive. It may pose as a site you trust to get your password, card number or other details.").assertExists()
        compose.onNodeWithText("Okapi opens it this once, in this Tab only, and warns you again the next time.").assertExists()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("danger-visit").performClick()
        assertEquals(1, visited)
    }
}
