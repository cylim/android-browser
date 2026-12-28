package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.engine.UpdateNotice
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What About and the bar at start say about an old engine (SPEC, "About"). */
@RunWith(AndroidJUnit4::class)
class EngineAgeUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private var tab: Tab? = null

    /** Text left on the clipboard would offer "Paste and go" in the new Tab, in the bar's place. */
    @org.junit.Before
    fun emptyClipboard() {
        compose.runOnUiThread {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
                .getSystemService(android.content.ClipboardManager::class.java).clearPrimaryClip()
        }
    }

    @After
    fun destroyTab() {
        tab?.let { compose.runOnUiThread { it.destroy() } }
    }

    private val checking = mutableListOf<Boolean>()

    private fun showAbout(notice: UpdateNotice) = compose.setContent {
        JrnyTheme { Column { AboutSection("0.1.0", { opened += it }, notice, checking = false, onChecking = { checking += it }) } }
    }

    @Test
    fun anOldEngineIsToldWithAWayToTheNewestVersion() {
        showAbout(UpdateNotice.EngineOld)
        compose.onNodeWithTag("about-engine-old").assertIsDisplayed().performClick()
        assertEquals(listOf(EngineAge.LATEST_RELEASE), opened)
    }

    @Test
    fun aRecentEngineIsNotMentioned() {
        showAbout(UpdateNotice.None)
        compose.onNodeWithTag("about-engine-old").assertDoesNotExist()
        compose.onNodeWithTag("about-newer-version").assertDoesNotExist()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aNewerVersionIsNamedWithWhetherItHasANewerEngine() {
        val text = InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.newer_version_engine, "0.2.0")
        showAbout(UpdateNotice.Newer("0.2.0", newerEngine = true))
        compose.onNodeWithTag("about-engine-old").assertDoesNotExist()
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithTag("about-newer-version").performClick()
        assertEquals(listOf(EngineAge.LATEST_RELEASE), opened)
    }

    /** Once the check ran and found nothing newer, About says so under the switch, with the day. */
    @Test
    fun aCheckThatFoundNothingNewerSaysSo() {
        val at = java.time.Instant.parse("2026-12-20T10:00:00Z").toEpochMilli()
        compose.setContent { JrnyTheme { Column { AboutSection("0.1.0", { opened += it }, UpdateNotice.None, checking = true, checkedAt = at) } } }
        val day = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))
        val said = InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.checked_no_newer_version, day)
        compose.onNodeWithText(said, substring = true).assertIsDisplayed()
    }

    @Test
    fun theCheckIsOfferedInOneTapBesideTheEngine() {
        showAbout(UpdateNotice.EngineOld)
        compose.onNodeWithTag("setting-check-for-updates").assertIsDisplayed().performClick()
        assertEquals(listOf(true), checking)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun theBarAtStartOpensTheNewestVersionInTheActiveProfile() {
        val page = compose.runOnUiThread { Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-engine-age"))).also { tab = it } }
        var size by mutableStateOf(PHONE_PORTRAIT)
        var due by mutableStateOf<UpdateNotice>(UpdateNotice.EngineOld)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme {
                    BrowserWindow(
                        page,
                        TestTabs.ui(),
                        TestProfiles.ui(),
                        links = LinksUi(
                            openInProfile = { profile, url -> opened += "${profile.id.value} $url" },
                            update = due,
                            dismissUpdate = { due = UpdateNotice.None },
                        ),
                    )
                }
            }
        }
        // The Bottom Bar layout on a phone, the Sidebar layout on a tablet: CI runs this suite on both.
        // A phone smaller than PHONE_PORTRAIT still checks the phone's layout.
        for (layout in listOf(PHONE_PORTRAIT, TABLET_LANDSCAPE).filter(::fitsTheScreen).ifEmpty { listOf(PHONE_PORTRAIT) }) {
            for ((notice, tag) in listOf(UpdateNotice.EngineOld to "engine-old", UpdateNotice.Newer("0.2.0", newerEngine = false) to "newer-version")) {
                size = layout
                due = notice
                opened.clear()
                compose.onNodeWithTag("$tag-prompt").assertIsDisplayed()
                compose.onNodeWithTag("$tag-action").performClick()
                compose.waitUntil(5_000) { compose.onAllNodesWithTag("$tag-prompt").fetchSemanticsNodes().isEmpty() }
                assertEquals(listOf("${TestProfiles.personal.id.value} ${EngineAge.LATEST_RELEASE}"), opened)
            }
        }
    }

    private fun fitsTheScreen(size: DpSize): Boolean {
        val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        return size.width.value <= metrics.widthPixels / metrics.density && size.height.value <= metrics.heightPixels / metrics.density
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
