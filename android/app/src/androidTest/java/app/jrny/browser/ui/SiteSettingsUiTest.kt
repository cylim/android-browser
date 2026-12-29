package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.site.SiteSettingsEntry
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Settings → Site settings: the Active Profile's sites, and changing or resetting what they may use. */
@RunWith(AndroidJUnit4::class)
class SiteSettingsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val meet = SiteOrigin.of("https://meet.example.com")!!
    private val changes = mutableListOf<Triple<SiteOrigin, SiteSetting, Boolean?>>()
    private var resetAll = 0

    /** The sites the engine says keep data, and the sites cleared. */
    private var withData = mutableListOf<String>()
    private val cleared = mutableListOf<String>()

    private fun show(sites: List<SiteSettingsEntry>, at: SiteOrigin? = null) = compose.setContent {
        JrnyTheme {
            SiteSettingsPanel(
                SiteSettingsUi(
                    sites = sites,
                    set = { origin, setting, enabled -> changes += Triple(origin, setting, enabled) },
                    reset = { origin, setting -> changes += Triple(origin, setting, null) },
                    resetAll = { resetAll++ },
                    sitesWithData = { then -> then(withData.toList()) },
                    clearSiteData = { site, then ->
                        cleared += site
                        withData.remove(site)
                        then(true)
                    },
                ),
                profileName = "Work",
                onBack = {},
                onClose = {},
                at = at,
            )
        }
    }

    @Test
    fun withNoSitesItSaysWhatWillShowHere() {
        show(emptyList())
        compose.onNodeWithTag("site-settings-empty").assertExists()
        compose.onNodeWithTag("reset-all-sites").assertDoesNotExist()
    }

    @Test
    fun aSiteShowsWhatItMayUseAndAChoiceChangesIt() {
        show(listOf(SiteSettingsEntry(meet, mapOf(SiteSetting.Camera to true, SiteSetting.Location to false))))
        compose.onNodeWithText("meet.example.com").assertExists()
        compose.onNodeWithTag("site-setting-meet.example.com-camera").assertExists()
        compose.onNodeWithText("Allowed").assertExists()
        compose.onNodeWithText("Blocked").assertExists()
        compose.onNodeWithTag("site-setting-meet.example.com-microphone").assertDoesNotExist()

        compose.onNodeWithTag("site-setting-meet.example.com-camera").performClick()
        compose.onNodeWithTag("site-setting-block").performClick()
        compose.onNodeWithTag("site-setting-meet.example.com-location").performClick()
        compose.onNodeWithTag("site-setting-reset").performClick()
        assertEquals(listOf(Triple(meet, SiteSetting.Camera, false), Triple(meet, SiteSetting.Location, null)), changes)
    }

    @Test
    fun anUnsetSoundAutoplaySaysWhatSettingsAutoplayGivesIt() {
        compose.setContent {
            JrnyTheme { SiteSettingsForSite(meet, SiteSettingsUi(autoplay = app.jrny.browser.site.Autoplay.AllowAll)) }
        }
        compose.onNodeWithTag("site-setting-meet.example.com-autoplay").assert(hasText("Allowed"))
    }

    @Test
    fun theShownSiteListsEverySettingAndAllowsSoundAutoplay() {
        compose.setContent {
            JrnyTheme {
                SiteSettingsForSite(
                    meet,
                    SiteSettingsUi(
                        sites = listOf(SiteSettingsEntry(meet, mapOf(SiteSetting.Camera to true))),
                        set = { origin, setting, enabled -> changes += Triple(origin, setting, enabled) },
                    ),
                )
            }
        }
        // Set or not, every setting shows, with what the site gets until it is set.
        for (setting in SiteSetting.entries) compose.onNodeWithTag("site-setting-meet.example.com-${setting.key}").assertExists()
        // The microphone, location, notifications, protected content and persistent storage ask until set.
        compose.onAllNodesWithText("Ask").assertCountEquals(5)
        compose.onNodeWithText("Protected content (DRM)").assertExists()
        compose.onNodeWithText("Persistent storage").assertExists()
        compose.onNodeWithText("Sound autoplay").assertExists()
        compose.onNodeWithText("Pop-ups").assertExists()
        // Sound autoplay and pop-ups are blocked until set, and JavaScript allowed.
        compose.onAllNodesWithText("Blocked").assertCountEquals(2)
        compose.onNodeWithTag("site-setting-meet.example.com-camera").assert(hasText("Allowed"))
        compose.onNodeWithTag("site-setting-meet.example.com-javascript").assert(hasText("Allowed"))
        compose.onAllNodesWithText("Allowed").assertCountEquals(2)

        compose.onNodeWithTag("site-setting-meet.example.com-autoplay").performClick()
        compose.onNodeWithTag("site-setting-allow").performClick()
        assertEquals(listOf(Triple(meet, SiteSetting.Autoplay, true)), changes)
    }

    /**
     * Opened from the connection sheet, the shown site comes first with every setting, set or not,
     * so a site with none yet can have its JavaScript blocked (SPEC, "Connection security").
     */
    @Test
    fun openedAtASiteWithNoSettingItListsEverySettingOfThatSiteFirst() {
        val other = SiteOrigin.of("http://127.0.0.1:8731")!!
        show(listOf(SiteSettingsEntry(other, mapOf(SiteSetting.Popups to true))), at = meet)
        compose.onNodeWithText("meet.example.com").assertExists()
        compose.onNodeWithTag("site-setting-meet.example.com-javascript").assert(hasText("Allowed")).performClick()
        compose.onNodeWithTag("site-setting-block").performClick()
        assertEquals(listOf(Triple(meet, SiteSetting.JavaScript, false)), changes)
        // The other sites still follow, below every setting of this one. On a short screen that is
        // further down than the list has composed, so scroll there first.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("site-setting-127.0.0.1-popups"))
        compose.onNodeWithTag("site-setting-127.0.0.1-popups").assertExists()
    }

    @Test
    fun theSitesThatKeepDataShowAndClearAsksFirst() {
        withData = mutableListOf("example.org", "shop.example")
        // With no setting, a site with data still shows, under the empty list's line.
        show(emptyList())
        compose.onNodeWithTag("site-settings-empty").assertExists()
        compose.onNodeWithText("Sites that keep cookies or site data here").assertExists()
        compose.onNodeWithTag("site-data-example.org").assertExists()
        compose.onNodeWithTag("clear-site-data-shop.example").assertContentDescriptionEquals("Clear cookies and site data for shop.example")
            .assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Clear cookies and site data for shop.example?").assertExists()
        assertEquals(emptyList<String>(), cleared)
        compose.onNodeWithTag("confirm-clear-site-data").performClick()
        assertEquals(listOf("shop.example"), cleared)
        // The list is read again, without it.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("site-data-shop.example").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("site-data-example.org").assertExists()
    }

    @Test
    fun resetAllAsksFirst() {
        show(listOf(SiteSettingsEntry(meet, mapOf(SiteSetting.Camera to true))))
        compose.onNodeWithTag("reset-all-sites").performClick()
        compose.onNodeWithText("Reset every site in Work?").assertExists()
        assertEquals(0, resetAll)
        compose.onNodeWithTag("confirm-reset-all-sites").performClick()
        assertEquals(1, resetAll)
    }

    /**
     * The sites with data are those of the Profile shown: switching Profile with the panel open,
     * as the Sidebar's switcher does, lists the new Profile's, never the last one's.
     */
    @Test
    fun theSitesWithDataFollowTheProfileShown() {
        lateinit var tab: app.jrny.browser.tab.Tab
        compose.runOnUiThread {
            tab = app.jrny.browser.tab.Tab(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext,
                app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-site-data")),
            )
        }
        val data = mapOf(TestProfiles.work.id to listOf("bank.example"), TestProfiles.personal.id to listOf("news.example"))
        var active by androidx.compose.runtime.mutableStateOf(TestProfiles.work)
        try {
            compose.setContent {
                JrnyTheme {
                    val shown = active
                    BrowserWindow(
                        tab,
                        TestTabs.ui(),
                        TestProfiles.ui(active = shown),
                        siteSettings = SiteSettingsUi(sitesWithData = { then -> then(data[shown.id]) }),
                    )
                }
            }
            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-settings").performClick()
            compose.onNodeWithTag("setting-site-settings").performScrollTo().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("site-data-bank.example").fetchSemanticsNodes().isNotEmpty() }
            active = TestProfiles.personal
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("site-data-news.example").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag("site-data-bank.example").assertCountEquals(0)
        } finally {
            compose.runOnUiThread { tab.destroy() }
        }
    }
}
