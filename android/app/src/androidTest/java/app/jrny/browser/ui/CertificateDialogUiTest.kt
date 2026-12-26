package app.jrny.browser.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.TestCertificate
import app.jrny.browser.stopClockUntilShown
import app.jrny.browser.tab.RefusedCertificate
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The second step past a refused certificate says what is wrong, and its "Continue" waits a moment (SPEC, "Error pages"). */
@RunWith(AndroidJUnit4::class)
class CertificateDialogUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun itSaysWhatIsWrongAndContinueWaitsAMoment() {
        var continued = 0
        val refused = RefusedCertificate("https://192.168.1.1/", "192.168.1.1", 443, TestCertificate.certificate)
        // The clock stops before the dialog shows: setContent's wait for idle would otherwise run
        // the frames that arm Continue. The real-time pause lets the dialog's window take focus,
        // which restarts the wait.
        compose.mainClock.autoAdvance = false
        compose.setContent { JrnyTheme { CertificateDialog(refused, onContinue = { continued++ }, onDismiss = {}) } }
        compose.stopClockUntilShown("certificate-continue")
        Thread.sleep(500)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("certificate-continue").performClick()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0, continued)
        compose.onNodeWithText("192.168.1.1 has a certificate Okapi doesn't trust").assertExists()
        compose.onNodeWithText("The device signed its certificate itself, so no authority vouches for it.").assertExists()
        compose.onNodeWithText("Its certificate doesn't name this address.").assertExists()
        compose.onNodeWithText("Continue to 192.168.1.1").assertExists()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("certificate-continue").performClick()
        assertEquals(1, continued)
    }

    /** A name the engine refused under an issuer it trusts tells only the name (SPEC, "Error pages"). */
    @Test
    fun aPublicSiteRefusedForItsNameAloneIsToldOnlyThat() {
        val refused = RefusedCertificate(
            "https://shop.example.com/", "shop.example.com", 443, TestCertificate.certificate,
            category = app.jrny.browser.engine.CertificateExceptions.ERROR_DOMAIN, canContinue = false,
        )
        compose.setContent { JrnyTheme { CertificateDialog(refused, onContinue = { throw AssertionError("continued") }, onDismiss = {}) } }
        compose.onNodeWithText("shop.example.com has a certificate Okapi doesn't trust").assertExists()
        compose.onNodeWithText("Its certificate doesn't name this address.").assertExists()
        compose.onNodeWithText("The device signed its certificate itself, so no authority vouches for it.").assertDoesNotExist()
        compose.onNodeWithTag("certificate-continue").assertDoesNotExist()
    }

    /** A site on the internet gets the reasons and the engine's error code, and only Close (SPEC, "Error pages"). */
    @Test
    fun aPublicSiteGetsTheReasonsButNoContinue() {
        val refused = RefusedCertificate(
            "https://example.org/", "example.org", 443, TestCertificate.certificate,
            category = app.jrny.browser.engine.CertificateExceptions.ERROR_TRUST, code = "MOZILLA_PKIX_ERROR_SELF_SIGNED_CERT", canContinue = false,
        )
        compose.setContent { JrnyTheme { CertificateDialog(refused, onContinue = { throw AssertionError("continued") }, onDismiss = {}) } }
        compose.onNodeWithText("The device signed its certificate itself, so no authority vouches for it.").assertExists()
        compose.onNodeWithText("Error code: MOZILLA_PKIX_ERROR_SELF_SIGNED_CERT").assertExists()
        compose.onNodeWithTag("certificate-no-way-past").assertExists()
        compose.onNodeWithTag("certificate-continue").assertDoesNotExist()
        compose.onNodeWithText("Close").assertExists()
    }
}
