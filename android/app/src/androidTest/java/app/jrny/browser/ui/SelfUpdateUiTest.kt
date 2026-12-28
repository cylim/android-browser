package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.R
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.engine.UpdateNotice
import app.jrny.browser.update.UpdateFailure
import app.jrny.browser.update.UpdateState
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What About and the offer say and do for Okapi's installer of its own new versions (ADR 0020). */
@RunWith(AndroidJUnit4::class)
class SelfUpdateUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val did = mutableListOf<String>()

    private fun ui(state: UpdateState, allowed: Boolean = true, managedBy: String? = null) = SelfUpdateUi(
        state = state,
        managedBy = managedBy,
        canDownload = true,
        size = 105_045_705,
        download = { did += "download" },
        cancel = { did += "cancel" },
        install = { did += "install" },
        mayInstallApps = { allowed },
    )

    private fun about(ui: SelfUpdateUi?, notice: UpdateNotice = UpdateNotice.None, installing: Boolean = false, checkedAt: Long? = null) = compose.setContent {
        JrnyTheme {
            Column {
                AboutSection("0.1.0", { did += "open $it" }, notice, checking = true, checkedAt = checkedAt, selfUpdate = ui, installing = installing, onInstalling = { did += "installing $it" })
            }
        }
    }

    @Test
    fun aNewerVersionDownloadsOnATapWithItsSize() {
        about(ui(UpdateState.Idle), UpdateNotice.Newer("0.2.0", newerEngine = true))
        // Where Okapi downloads it, the row leads to no web page.
        compose.onNodeWithTag("about-newer-version").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.newer_version_engine, "0.2.0")).assertIsDisplayed()
        compose.onNodeWithTag("about-update-download-action").performClick()
        assertEquals(listOf("download"), did)
    }

    @Test
    fun aDownloadShowsItsProgressAndCanBeStopped() {
        about(ui(UpdateState.Downloading("0.2.0", 50_000_000, 105_045_705)))
        compose.onNodeWithTag("about-update-downloading").assertIsDisplayed()
        compose.onNodeWithTag("about-update-downloading-action").performClick()
        assertEquals(listOf("cancel"), did)
    }

    @Test
    fun whatAndroidAsksIsSaidBeforeItsOwnScreen() {
        about(ui(UpdateState.Ready("0.2.0"), allowed = false))
        compose.onNodeWithText(context.getString(R.string.update_ready, "0.2.0")).assertIsDisplayed()
        compose.onNodeWithTag("about-update-ready-action").performClick()
        // Not allowed yet: Okapi says what comes, and nothing is installed until the person goes on.
        compose.onNodeWithTag("update-permission-dialog").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.update_permission_text)).assertIsDisplayed()
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithTag("update-permission-continue").performClick()
        assertEquals(listOf("install"), did)
    }

    @Test
    fun aVersionReadyToInstallIsNotCalledTheNewest() {
        about(ui(UpdateState.Ready("0.2.0")), UpdateNotice.Ready("0.2.0"), checkedAt = 1_798_000_000_000)
        compose.onNodeWithText(context.getString(R.string.update_ready, "0.2.0")).assertIsDisplayed()
        // The words after the date, in whatever language the device has.
        val newest = context.getString(R.string.checked_no_newer_version, "\u0000").substringAfter("\u0000")
        compose.onNodeWithText(newest, substring = true).assertDoesNotExist()
    }

    @Test
    fun onceAllowedInstallGoesStraightToAndroid() {
        about(ui(UpdateState.Ready("0.2.0"), allowed = true))
        compose.onNodeWithTag("about-update-ready-action").performClick()
        compose.onNodeWithTag("update-permission-dialog").assertDoesNotExist()
        assertEquals(listOf("install"), did)
    }

    @Test
    fun eachEndIsSaidAndLeadsOn() {
        var state: UpdateState by androidx.compose.runtime.mutableStateOf(UpdateState.Failed("0.2.0", UpdateFailure.Network))
        compose.setContent { JrnyTheme { Column { AboutSection("0.1.0", { did += "open $it" }, checking = true, selfUpdate = ui(state)) } } }
        compose.onNodeWithText(context.getString(R.string.update_failed_network, "0.2.0")).assertIsDisplayed()
        compose.onNodeWithTag("about-update-failed-action").performClick()
        assertEquals(listOf("download"), did)
        // A file that failed Okapi's checks leads to GitHub, not to another download.
        state = UpdateState.Failed("0.2.0", UpdateFailure.NotInstallable)
        compose.onNodeWithText(context.getString(R.string.update_failed_check, "0.2.0")).assertIsDisplayed()
        compose.onNodeWithTag("about-update-failed-action").performClick()
        assertEquals(listOf("download", "open ${EngineAge.LATEST_RELEASE}"), did)
        state = UpdateState.Failed("0.2.0", UpdateFailure.Declined)
        compose.onNodeWithText(context.getString(R.string.update_failed_declined, "0.2.0")).assertIsDisplayed()
        state = UpdateState.Failed("0.2.0", UpdateFailure.NoRoom, needed = 260_000_000)
        compose.onNodeWithTag("about-update-failed").assertIsDisplayed()
        state = UpdateState.Confirming("0.2.0")
        compose.onNodeWithText(context.getString(R.string.update_confirming, "0.2.0")).assertIsDisplayed()
    }

    @Test
    fun aSettingsSearchShowsTheRowOnlyWithAbout() {
        var query by androidx.compose.runtime.mutableStateOf("camera")
        compose.setContent {
            JrnyTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalSettingsFilter provides SettingsFilter(query)) {
                    Column { AboutSection("0.1.0", { did += "open $it" }, UpdateNotice.Ready("0.2.0"), checking = true, selfUpdate = ui(UpdateState.Ready("0.2.0"))) }
                }
            }
        }
        compose.onNodeWithTag("about-update-ready").assertDoesNotExist()
        query = context.getString(R.string.install_updates)
        compose.onNodeWithTag("about-update-ready").assertIsDisplayed()
        query = ""
        compose.onNodeWithTag("about-update-ready").assertIsDisplayed()
    }

    @Test
    fun installingIsOffUntilTurnedOn() {
        about(ui(UpdateState.Idle))
        compose.onNodeWithTag("setting-install-updates").assertIsOff().performClick()
        assertEquals(listOf("installing true"), did)
    }

    @Test
    fun aCopyAStoreUpdatesSaysSo() {
        about(ui(UpdateState.Idle, managedBy = "F-Droid"))
        compose.onNodeWithTag("setting-install-updates").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.install_updates_managed, "F-Droid")).assertIsDisplayed()
    }

    @Test
    fun theGooglePlayBuildHasNoInstaller() {
        about(null, UpdateNotice.Newer("0.2.0", newerEngine = false))
        compose.onNodeWithTag("setting-install-updates").assertDoesNotExist()
        compose.onNodeWithTag("about-newer-version").assertIsDisplayed().performClick()
        assertEquals(listOf("open ${EngineAge.LATEST_RELEASE}"), did)
    }

    @Test
    fun theOfferHasAThirdAnswerThatInstallsToo() {
        val answers = mutableListOf<String>()
        compose.setContent { JrnyTheme { OfferPrompt(OneTimeOffer.UpdatesAndInstall, { answers += "$it" }, more = { answers += "install" }) } }
        compose.onNodeWithText(context.getString(R.string.update_offer_install_text)).assertIsDisplayed()
        compose.onNodeWithTag("update-bar-no").assertIsDisplayed()
        compose.onNodeWithTag("update-bar-yes").assertIsDisplayed()
        compose.onNodeWithTag("update-bar-install").assertIsDisplayed().performClick()
        assertEquals(listOf("install"), answers)
    }
}
