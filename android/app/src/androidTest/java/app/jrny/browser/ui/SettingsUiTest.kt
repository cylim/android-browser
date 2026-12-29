package app.jrny.browser.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.hasEditableText
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.SecureDns
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.settings.ThemeChoice
import app.jrny.browser.tab.Tab
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.ui.theme.JrnyTheme
import app.jrny.browser.ui.theme.accentSurfaces
import app.jrny.browser.ui.theme.ProfileTheme
import org.junit.After
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import app.jrny.browser.settings.CustomSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextEquals
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.semantics.LiveRegionMode
import org.junit.runner.RunWith

/** The Settings panel, the search engine and theme it sets, and what the address field offers while typing. */
@RunWith(AndroidJUnit4::class)
class SettingsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private var settings by mutableStateOf(Settings())

    /** What Settings is told of Google's Safe Browsing lists. */
    private var listsStale = false
    private var oldTabs = 0
    private val asked = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val forgotten = mutableListOf<String>()
    private var distributors = emptyList<app.jrny.browser.push.Distributor>()
    private val pushed = mutableListOf<Pair<String?, Set<ProfileId>>>()
    private var syncConfig by mutableStateOf<app.jrny.browser.sync.SyncConfig?>(null)
    private var syncStatus by mutableStateOf(app.jrny.browser.sync.SyncStatus())
    private val syncAsked = mutableListOf<String>()
    private var syncDevices by mutableStateOf<List<app.jrny.browser.sync.SyncDevice>>(emptyList())
    private var syncOffers by mutableStateOf<List<app.jrny.browser.sync.SyncOffer>>(emptyList())
    private var offered = listOf(
        Suggestion("Kotlin docs", "https://kotlinlang.org/docs/", Suggestion.Kind.Bookmark),
        Suggestion("kotlin coroutines", null, Suggestion.Kind.Search),
    )

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-settings-ui")))
            // With a page, so the address field doesn't take focus and open the keyboard by itself.
            tab.load(titled("start"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "start navigate" }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(size: DpSize, pendingDeletions: Int = 0) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme(settings.theme) {
                BrowserWindow(
                    tab,
                    TestTabs.ui(),
                    TestProfiles.ui(),
                    settings = SettingsUi(
                        settings,
                        update = { change -> settings = change(settings) },
                        pendingDeletions,
                        version = "1.2.3",
                        pushDistributors = { distributors },
                        countOldTabs = { oldTabs },
                        safeBrowsingStale = { listsStale },
                        profiles = listOf(TestProfiles.personal, TestProfiles.work),
                        setPush = { distributor, profiles ->
                            pushed += distributor to profiles
                            settings = settings.copy(pushDistributor = distributor)
                        },
                        sync = SyncUi(
                            syncStatus,
                            syncConfig,
                            syncNow = { syncAsked += "now" },
                            devices = syncDevices,
                            remove = { device ->
                                syncAsked += "remove ${device.id}"
                                syncDevices = syncDevices - device
                            },
                            setSites = { syncAsked += "sites $it" },
                            setRules = { syncAsked += "rules $it" },
                            offers = syncOffers,
                            addOffers = {
                                syncAsked += "add"
                                syncOffers = emptyList()
                            },
                            declineOffers = { syncAsked += "decline" },
                            stop = {
                                syncAsked += "stop"
                                syncConfig = null
                                syncStatus = app.jrny.browser.sync.SyncStatus()
                            },
                        ),
                    ),
                    links = LinksUi(openInProfile = { _, url -> opened += url }),
                    suggest = { text, _ ->
                        asked += text
                        offered
                    },
                    forgetPage = { forgotten += it },
                )
            }
        }
    }

    private fun openSettings() {
        compose.onNodeWithTag("page-menu").performClick()
        // With the keyboard up the menu is short, and Settings is further down it.
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
        compose.onNodeWithTag("panel-Settings").assertExists()
    }

    @Test
    fun theSearchShowsOnlyTheRowsWhoseTitleOrExplanationHasEveryWord() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-secure-dns").assertExists()
        compose.onNodeWithTag("settings-search").performTextReplacement("dns")
        compose.onNodeWithTag("setting-secure-dns").assertIsDisplayed()
        compose.onNodeWithTag("setting-autoplay").assertDoesNotExist()
        // While searching, a section's heading stands above the rows found in it, and only then.
        val heading = compose.onNodeWithText("Safety").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag("setting-secure-dns").fetchSemanticsNode().boundsInRoot
        assertTrue("the heading is above its row", heading.bottom <= row.top)
        compose.onNodeWithText("Theme").assertDoesNotExist()
        // A section's title finds each of its rows.
        compose.onNodeWithTag("settings-search").performTextReplacement("safety")
        compose.onNodeWithTag("setting-safe-browsing").assertIsDisplayed()
        compose.onNodeWithTag("setting-https-only").assertExists()
        compose.onNodeWithTag("setting-autoplay").assertDoesNotExist()
        // Words of the explanation count too, in any order and case.
        compose.onNodeWithTag("settings-search").performTextReplacement("RESOLVER looks")
        compose.onNodeWithTag("setting-secure-dns").assertIsDisplayed()
        compose.onNodeWithTag("settings-search").performTextReplacement("dark")
        // "Dark" is one of the app's themes: the heading says so.
        compose.onNodeWithText("Theme").assertIsDisplayed()
        compose.assertSpokenInOrder("Theme", "Light", "Dark")
        compose.onNodeWithTag("theme-Dark").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { settings.theme == app.jrny.browser.settings.ThemeChoice.Dark }
        compose.onNodeWithTag("setting-darken-pages").assertExists()
        compose.onNodeWithTag("settings-no-match").assertDoesNotExist()
        // An engine's name finds the engine rows, and the device theme its row.
        compose.onNodeWithTag("settings-search").performTextReplacement("startpage")
        compose.onNodeWithTag("engine-Startpage").assertIsDisplayed()
        // A permission's name finds the row that refuses it to every site, though the row says only that sites ask.
        compose.onNodeWithTag("settings-search").performTextReplacement("camera")
        compose.onNodeWithTag("setting-site-permissions").assertIsDisplayed()
        compose.onNodeWithTag("settings-no-match").assertDoesNotExist()
        compose.onNodeWithTag("settings-search").performTextReplacement("same as the device")
        compose.onNodeWithTag("theme-System").assertIsDisplayed()
        compose.onNodeWithTag("settings-search").performTextReplacement("zzqx")
        compose.onNodeWithTag("settings-no-match").assertTextEquals("No setting matches")
        // TalkBack says that nothing matches as the rows go.
        compose.onNodeWithTag("settings-no-match").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        // Every row follows the search, the version's too.
        compose.onNodeWithTag("about-version").assertDoesNotExist()
        compose.onNodeWithTag("settings-search-clear").performClick()
        compose.onNodeWithTag("settings-no-match").assertDoesNotExist()
        compose.onNodeWithTag("setting-autoplay").assertExists()
        compose.onNodeWithText("Safety").assertExists()
    }

    /** Lists that stopped updating are named under Safe Browsing while it is on (SPEC, "Browsing features"). */
    @Test
    fun safeBrowsingSaysWhenItsListsStoppedUpdating() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-safe-browsing").performScrollTo()
        compose.onNodeWithTag("safe-browsing-stale").assertDoesNotExist()
        listsStale = true
        // Read again when the setting changes: off, nothing is updated and nothing is said.
        compose.onNodeWithTag("setting-safe-browsing").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("safe-browsing-stale").assertDoesNotExist()
        compose.onNodeWithTag("setting-safe-browsing").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("safe-browsing-stale").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("safe-browsing-stale").performScrollTo().assertTextContains("haven't updated for over 3 days", substring = true)
    }

    @Test
    fun closeTabsAfter30DaysAsksFirstWhenItWouldCloseTabsAtOnce() {
        show(PHONE_PORTRAIT)
        openSettings()
        // Nothing to close: it turns on at once.
        compose.onNodeWithTag("setting-close-old-tabs").performScrollTo().performClick()
        compose.waitUntil(5_000) { settings.closeOldTabs }
        compose.onNodeWithTag("close-old-tabs-dialog").assertDoesNotExist()
        compose.onNodeWithTag("setting-close-old-tabs").performClick()
        compose.waitUntil(5_000) { !settings.closeOldTabs }

        // 12 would close: it names them and says that only the latest 10 stay. Cancel keeps it off.
        oldTabs = 12
        compose.onNodeWithTag("setting-close-old-tabs").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("close-old-tabs-dialog").fetchSemanticsNodes().isNotEmpty() }
        // A no-break space keeps the count on the line of the words it ends, at any font size.
        compose.onNodeWithText("Tabs that close now:\u00a012", substring = true).assertExists()
        compose.onNodeWithText("keeps only each Profile's latest 10", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("close-old-tabs-dialog").assertDoesNotExist()
        assertFalse(settings.closeOldTabs)
        compose.onNodeWithTag("setting-close-old-tabs").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("close-old-tabs-confirm").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("close-old-tabs-confirm").performClick()
        compose.waitUntil(5_000) { settings.closeOldTabs }
    }

    @Test
    fun eachSettingSitsInItsGroup() {
        show(PHONE_PORTRAIT)
        openSettings()
        // The headings and the setting rows, in the panel's order: each row belongs to the heading before it.
        var group = ""
        val groups = compose.onAllNodes(
            SemanticsMatcher("a heading or a setting") {
                SemanticsProperties.Heading in it.config || it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("setting-") == true
            },
        ).fetchSemanticsNodes().mapNotNull { node ->
            if (SemanticsProperties.Heading in node.config) {
                group = node.config[SemanticsProperties.Text].joinToString()
                null
            } else {
                node.config[SemanticsProperties.TestTag] to group
            }
        }.toMap()
        val expected = mapOf(
            "setting-default-browser" to "General",
            "setting-website-languages" to "General",
            "setting-safe-browsing" to "Safety",
            "setting-https-only" to "Safety",
            "setting-secure-dns" to "Safety",
            "setting-push" to "Safety",
            "setting-gpc" to "Safety",
            "setting-lock-private-tabs" to "Safety",
            "setting-password-manager" to "Safety",
            "setting-compact-tabs" to "Tabs",
            "setting-address-bar-top" to "Tabs",
            "setting-homepage" to "Tabs",
            "setting-inactive-tabs" to "Tabs",
            "setting-close-old-tabs" to "Tabs",
            "setting-text-follows-device" to "Pages",
            "setting-darken-pages" to "Pages",
            "setting-pull-to-refresh" to "Pages",
            "setting-desktop-everywhere" to "Pages",
            "setting-autoplay" to "Pages",
            "setting-site-permissions" to "Pages",
            "setting-translations" to "Pages",
            "setting-site-settings" to "Only in Personal",
            "setting-clear-data" to "Only in Personal",
            // A bookmark file is the Active Profile's alone, a backup every Profile's.
            "setting-export-bookmarks" to "Only in Personal",
            "setting-import-bookmarks" to "Only in Personal",
            "setting-sync" to "Sync",
            "setting-export-backup" to "Backup",
            "setting-import-backup" to "Backup",
        )
        // Android 10 to 12 have no per-app language, so no Language row.
        val language = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) mapOf("setting-language" to "General") else emptyMap()
        assertEquals(expected + language, groups.filterKeys { it in expected || it == "setting-language" })
    }

    @Test
    fun theSettingsOfferABackupAndExportingAsksHowToProtectIt() {
        show(TABLET_LANDSCAPE)
        openSettings()
        compose.onNodeWithTag("setting-import-backup").performScrollTo().assertExists()
        compose.onNodeWithText("Bring back a backup file. You choose whether it joins what is here or replaces it.").assertExists()
        // The Active Profile's bookmarks, to and from other browsers (SPEC, "Bookmark files").
        compose.onNodeWithTag("setting-export-bookmarks").performScrollTo().assertExists()
        compose.onNodeWithText("Personal's bookmarks and Folders, in the HTML file other browsers import.").assertExists()
        compose.onNodeWithTag("setting-import-bookmarks").performScrollTo().assertExists()
        compose.onNodeWithText("Into Personal, from the HTML file Chrome, Firefox, Edge, Safari or Brave exports. You see what comes in first.").assertExists()
        compose.onNodeWithTag("setting-export-backup").performScrollTo().performClick()
        compose.onNodeWithTag("export-backup-dialog").assertExists()
    }

    /** The list starts as the device's, each change is kept at once, and one button goes back to the device's. */
    @Test
    fun theLanguagesForWebsitesStartAsTheDevicesAndKeepTheirOrder() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-website-languages").performScrollTo().assert(hasText("Device languages", substring = true)).performClick()
        compose.onNode(hasText("easier to tell apart", substring = true) and hasAnyAncestor(hasTestTag("website-languages-dialog"))).assertExists()
        val device = app.jrny.browser.ui.deviceLanguages()
        assertEquals(device.size, compose.onAllNodesWithTag("website-language-row").fetchSemanticsNodes().size)
        compose.onNodeWithTag("website-languages-reset").assertDoesNotExist()
        compose.onNodeWithTag("website-language-add").performClick()
        val added = if ("de" in device) "fr" else "de"
        // Typing its English name finds it at the top, among few.
        compose.onNodeWithTag("website-language-search").performTextInput(if (added == "fr") "frEnch" else "gerMAN")
        compose.onNodeWithTag("website-language-$added").assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasTestTagStartingWith("website-language-") and hasClickAction()).fetchSemanticsNodes().size <= 6)
        compose.onNodeWithTag("website-language-$added").performClick()
        assertEquals(device + added, settings.websiteLanguages)
        compose.onNodeWithTag("website-language-up-$added").performClick()
        assertEquals(added, settings.websiteLanguages.first())
        compose.onNodeWithTag("website-languages-reset").performClick()
        assertEquals(emptyList<String>(), settings.websiteLanguages)
        compose.onNodeWithTag("website-languages-done").performClick()
        compose.onNodeWithTag("setting-website-languages").assert(hasText("Device languages", substring = true))
    }

    @Test
    fun theHomePageIsOffUntilAWebAddressIsSavedAndAnEmptyFieldTurnsItOff() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-homepage").performScrollTo().assert(hasText("Off", substring = true))
            .assert(hasText("New Tabs open the Start Page", substring = true)).performClick()
        // A search is no address: it doesn't save.
        compose.onNodeWithTag("homepage-field").performTextReplacement("news today")
        compose.onNodeWithTag("homepage-save").assertIsNotEnabled()
        compose.onNodeWithText("Enter a web address, such as example.com.").assertExists()
        compose.onNodeWithTag("homepage-field").performTextReplacement("www.example.com/start")
        compose.onNodeWithTag("homepage-save").assertIsEnabled().performClick()
        assertEquals("http://www.example.com/start", settings.homepage)
        compose.onNodeWithTag("setting-homepage").assert(hasText("example.com", substring = true)).performClick()
        compose.onNodeWithTag("homepage-field").assert(hasText("http://www.example.com/start")).performTextReplacement("")
        compose.onNodeWithTag("homepage-save").assertIsEnabled().performClick()
        assertEquals(null, settings.homepage)
        compose.onNodeWithTag("setting-homepage").assert(hasText("Off", substring = true))
    }

    @Test
    fun secureDnsIsOffUntilAResolverIsChosenAndACustomOneMustBeHttps() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-secure-dns").performScrollTo().assert(hasText("Off", substring = true)).performClick()
        compose.onNodeWithTag("dns-Off").assertIsSelected()
        compose.onNodeWithText("The resolver you choose learns every site you look up, in every Profile.", substring = true).assertExists()
        compose.onNodeWithTag("dns-Custom").performClick()
        compose.onNodeWithTag("dns-custom-field").performTextReplacement("http://dns.example/dns-query")
        compose.onNodeWithTag("dns-save").assertIsNotEnabled()
        compose.onNodeWithTag("dns-custom-field").performTextReplacement("https://dns.example/dns-query")
        compose.onNodeWithTag("dns-strict").performScrollTo().performClick()
        compose.onNodeWithTag("dns-save").assertIsEnabled().performClick()
        assertEquals(SecureDns(DnsProvider.Custom, "https://dns.example/dns-query", strict = true), settings.secureDns)
        compose.onNodeWithTag("setting-secure-dns").assert(hasText("dns.example", substring = true))
    }

    @Test
    fun autoplayBlocksAudioUntilAnotherOfFirefoxsChoicesIsPicked() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-autoplay").performScrollTo().assert(hasText("Block audio only", substring = true)).performClick()
        compose.onNodeWithTag("autoplay-BlockAudible").assertIsSelected()
        compose.onNodeWithTag("autoplay-BlockOnCellular").assertExists()
        compose.onNodeWithTag("autoplay-AllowAll").assertExists()
        compose.onNodeWithTag("autoplay-BlockAll").performClick()
        compose.onNodeWithTag("autoplay-dialog").assertDoesNotExist()
        assertEquals(app.jrny.browser.site.Autoplay.BlockAll, settings.autoplay)
        compose.onNodeWithTag("setting-autoplay").assert(hasText("Block audio and video", substring = true))
    }

    /** Every site asks until a permission is ticked there, which then refuses it to every site without an answer. */
    @Test
    fun sitePermissionsAskUntilOneIsBlockedForEverySite() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-site-permissions").performScrollTo().assert(hasText("Sites ask first", substring = true)).performClick()
        compose.onNodeWithTag("site-permissions-location-state", useUnmergedTree = true).assert(hasText("Sites ask first"))
        compose.onNodeWithTag("site-permissions-location").assertIsOff().performClick()
        compose.onNodeWithTag("site-permissions-notifications").performClick()
        compose.onNodeWithTag("site-permissions-location").assertIsOn()
        // Each row says what its tick does.
        compose.onNodeWithTag("site-permissions-location-state", useUnmergedTree = true).assert(hasText("Refused without asking"))
        // Protected content (DRM) can be refused to every site too.
        compose.onNodeWithTag("site-permissions-drm").performScrollTo().assertIsOff()
        // And so can persistent storage, which Firefox asks about too.
        compose.onNodeWithTag("site-permissions-persistent-storage").performScrollTo().assertIsOff()
        assertEquals(setOf(app.jrny.browser.site.SiteSetting.Location, app.jrny.browser.site.SiteSetting.Notifications), settings.blockedPermissions)
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithTag("site-permissions-dialog").assertDoesNotExist()
        compose.onNodeWithTag("setting-site-permissions").assert(hasText("Refused without asking: Notifications and Location", substring = true))
    }

    @Test
    fun syncAsksForAPassphraseTypedTwiceThenShowsHowItStands() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-sync").performScrollTo().assert(hasText("Off", substring = true)).performClick()
        compose.onNodeWithText("Okapi contacts no server", substring = true).assertExists()
        // What a carrier app is, with the one tried first.
        compose.onNodeWithTag("sync-carrier").assert(hasText("A carrier app keeps one folder the same", substring = true))
            .assert(hasText("Syncthing-Fork from F-Droid was tried with Okapi and works", substring = true))
        compose.onNodeWithTag("sync-choose-folder").assertIsNotEnabled()
        compose.onNodeWithTag("sync-passphrase").performScrollTo().performTextReplacement("correct horse")
        compose.onNodeWithTag("sync-passphrase-again").performScrollTo().performTextReplacement("correct hors")
        compose.onNodeWithText("The passphrases are different").assertExists()
        compose.onNodeWithTag("sync-choose-folder").assertIsNotEnabled()
        compose.onNodeWithTag("sync-passphrase-again").performTextReplacement("correct horse")
        compose.onNodeWithTag("sync-choose-folder").assertIsEnabled()
        compose.onNodeWithText("Cancel").performClick()

        // On, and the folder can't be reached: it says so, and offers to choose it again.
        syncConfig = app.jrny.browser.sync.SyncConfig("content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FOkapi", "device", "Phone", history = false)
        syncStatus = app.jrny.browser.sync.SyncStatus(on = true, problem = app.jrny.browser.sync.SyncProblem.FolderGone, unreadable = 2)
        compose.onNodeWithTag("setting-sync").performScrollTo().assert(hasText("Needs you", substring = true)).performClick()
        compose.onNodeWithTag("sync-problem").assertExists()
        // It names this device and the folder its files are in.
        compose.onNodeWithTag("sync-shown-name").assert(hasText("Phone", substring = true))
        compose.onNodeWithTag("sync-shown-folder").assert(hasText("Okapi", substring = true))
        compose.onNodeWithTag("sync-unreadable").assert(hasText("2 devices", substring = true))
        compose.onNodeWithTag("sync-choose-folder").assertIsEnabled()
        syncStatus = app.jrny.browser.sync.SyncStatus(on = true, lastSynced = System.currentTimeMillis())
        compose.onNodeWithTag("sync-problem").assertDoesNotExist()
        // No other device's file yet: it says so, which a carrier that carries nothing shows.
        compose.onNodeWithTag("sync-newest").performScrollTo().assert(hasText("No other device's file has reached this folder yet", substring = true))
        // Then which came in last, and each device with when it last synced, and a way to remove one.
        val hour = 60L * 60 * 1000
        syncDevices = listOf(
            app.jrny.browser.sync.SyncDevice("tablet-id", "Tablet", System.currentTimeMillis() - hour),
            app.jrny.browser.sync.SyncDevice("old-id", "Tablet", System.currentTimeMillis() - 30 * 24 * hour),
        )
        compose.onNodeWithTag("sync-newest").performScrollTo().assert(hasText("The newest file came from Tablet, written 1 hour ago", substring = true))
        compose.onNodeWithTag("sync-device-old-id").performScrollTo().assert(hasAnyDescendant(hasText("Last synced", substring = true)))
        compose.onAllNodesWithContentDescription("Remove Tablet", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithTag("sync-remove-old-id").performScrollTo().performClick()
        compose.onNodeWithTag("sync-device-old-id").assertDoesNotExist()
        compose.onNodeWithTag("sync-device-tablet-id").assertExists()
        compose.onNodeWithTag("sync-now").performClick()
        compose.onNodeWithTag("sync-stop").performScrollTo().performClick()
        assertEquals(listOf("remove old-id", "now", "stop"), syncAsked)
    }

    /**
     * Site settings and Site Rules are each a choice of their own, off at first. What the other
     * devices bring that lets a site do more is named, as an import names it, and comes in only
     * on "Add"; the Settings row says sync needs the person meanwhile.
     */
    @Test
    fun syncNamesTheSiteRulesAndPermissionsThatWaitAndAddsThemOnATap() {
        syncConfig = app.jrny.browser.sync.SyncConfig("content://com.android.externalstorage.documents/tree/primary%3AOkapi", "device", "Phone", history = false)
        syncStatus = app.jrny.browser.sync.SyncStatus(on = true, lastSynced = System.currentTimeMillis())
        syncOffers = listOf(
            app.jrny.browser.sync.SyncOffer(app.jrny.browser.sync.SyncKey("p", "l1"), """{"pattern":"mail.example","createdAt":1}""", "Work"),
            app.jrny.browser.sync.SyncOffer(app.jrny.browser.sync.SyncKey("p", "s1"), """{"origin":"https://maps.example","setting":"location","enabled":true}""", "Work"),
        )
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("setting-sync").performScrollTo().assert(hasText("Needs you", substring = true)).performClick()
        compose.onNodeWithTag("sync-offers").performScrollTo()
            .assert(hasAnyDescendant(hasText("Site Rule: mail.example opens in Work")))
            .assert(hasAnyDescendant(hasText("maps.example: Location allowed, in Work")))
        compose.onNodeWithTag("sync-sites").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("sync-rules").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("sync-offers-add").performScrollTo().performClick()
        compose.onNodeWithTag("sync-offers").assertDoesNotExist()
        assertEquals(listOf("sites true", "rules true", "add"), syncAsked)
    }

    @Test
    fun pushIsOffUntilADistributorIsChosenWithTheProfilesThatGetIt() {
        show(PHONE_PORTRAIT)
        openSettings()
        // With no distributor app, it says to install one.
        compose.onNodeWithTag("setting-push").performScrollTo().assert(hasText("Off", substring = true)).performClick()
        compose.onNodeWithTag("push-off").assertIsSelected()
        compose.onNodeWithTag("push-none").assert(hasText("Sunup, which uses Mozilla's push server", substring = true))
        compose.onNodeWithText("but not what they say", substring = true).assertExists()
        // Each distributor it names opens its page in a Tab, and the dialog closes.
        compose.onNodeWithTag("push-get-ntfy").performScrollTo().performClick()
        compose.onNodeWithTag("push-dialog").assertDoesNotExist()
        assertEquals("https://unifiedpush.org/users/distributors/ntfy/", opened.last())
        openSettings()
        compose.onNodeWithTag("setting-push").performScrollTo().performClick()
        compose.onNodeWithTag("push-get-Sunup").performScrollTo().performClick()
        assertEquals("https://unifiedpush.org/users/distributors/sunup/", opened.last())
        openSettings()
        compose.onNodeWithTag("setting-push").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()

        distributors = listOf(app.jrny.browser.push.Distributor("org.example.ntfy", "ntfy"))
        compose.onNodeWithTag("setting-push").performScrollTo().performClick()
        compose.onNodeWithTag("push-none").assertDoesNotExist()
        // Opened from Settings, nothing is chosen for the person, even with one distributor.
        compose.onNodeWithTag("push-off").assertIsSelected()
        compose.onNodeWithTag("push-profile-test-1").assertDoesNotExist()
        compose.onNodeWithTag("push-org.example.ntfy").performClick()
        // Chosen, it starts in every Profile, and each can be left out.
        compose.onNodeWithTag("push-profile-test-1").performScrollTo().assertIsOn()
        compose.onNodeWithTag("push-profile-test-2").performScrollTo().assertIsOn().performClick().assertIsOff()
        // A locked Profile's messages are dropped, and the dialog says so.
        compose.onNodeWithTag("push-locked").performScrollTo().assert(hasText("A locked Profile gets no push.", substring = true))
        compose.onNodeWithTag("push-save").performClick()
        assertEquals(listOf<Pair<String?, Set<ProfileId>>>("org.example.ntfy" to setOf(TestProfiles.personal.id)), pushed)
        compose.onNodeWithTag("setting-push").assert(hasText("ntfy", substring = true))
    }

    @Test
    fun theSettingsShowWhatIsSetAndChangeIt() {
        show(TABLET_LANDSCAPE)
        openSettings()
        // What belongs to the Active Profile alone sits under its name.
        compose.onNodeWithText("For all Profiles").assertDoesNotExist()
        compose.onNodeWithText("Only in ${TestProfiles.personal.name}").performScrollTo().assertExists()
        compose.onNodeWithTag("engine-Google").performScrollTo()
        compose.onNodeWithTag("engine-Google").assertIsSelected()
        compose.onNodeWithTag("setting-suggestions").assertIsOn()
        compose.onNodeWithTag("setting-safe-browsing").assertIsOn()
        compose.onNodeWithTag("theme-System").assertIsSelected()

        compose.onNodeWithTag("engine-DuckDuckGo").performClick()
        compose.onNodeWithTag("setting-suggestions").performScrollTo().performClick()
        compose.onNodeWithTag("setting-safe-browsing").performScrollTo().performClick()
        compose.onNodeWithTag("theme-Dark").performScrollTo().performClick()

        compose.onNodeWithTag("setting-compact-tabs").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("setting-https-only").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("setting-gpc").performScrollTo().assertIsOn().performClick()
        // It asks first: Cancel leaves it off, and only "Trust" turns it on.
        compose.onNodeWithTag("setting-device-certificates").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("trust-certificates-ask").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("setting-device-certificates").assertIsOff()
        assertEquals(false, settings.trustDeviceCertificates)
        compose.onNodeWithTag("setting-device-certificates").performClick()
        compose.onNodeWithTag("trust-certificates-confirm").performClick()
        compose.onNodeWithTag("setting-cookie-notices").performScrollTo().assertIsOn().performClick()

        assertEquals(Settings(SearchEngine.DuckDuckGo, suggestions = false, safeBrowsing = false, theme = ThemeChoice.Dark, compactTabs = true, httpsOnly = true, globalPrivacyControl = false, hideCookieNotices = false, trustDeviceCertificates = true), settings)
        compose.onNodeWithTag("setting-compact-tabs").assertIsOn()
        compose.onNodeWithTag("engine-DuckDuckGo").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("setting-suggestions").assertIsOff()
        // The explanation names the engine the text would go to.
        compose.onNodeWithText("sent to DuckDuckGo", substring = true).assertExists()
    }

    @Test
    fun theirOwnSearchEnginesAreAddedWithAKeywordAndSearchesRunOnTheChosenOne() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("engine-add").performScrollTo().performClick()
        compose.onNodeWithTag("custom-search-address").performTextReplacement("http://kagi.com/search?q=%s")
        compose.onNodeWithTag("custom-search-use").assertIsNotEnabled()
        compose.onNodeWithTag("custom-search-address").performTextReplacement("https://kagi.com/search?q=%s")
        // A keyword another engine has, or suggestions from another site, aren't taken.
        compose.onNodeWithTag("custom-search-keyword").performTextReplacement("@bing")
        compose.onNodeWithTag("custom-search-use").assertIsNotEnabled()
        compose.onNodeWithTag("custom-search-keyword").performTextReplacement("kg")
        compose.onNodeWithTag("custom-search-suggest").performTextReplacement("https://tracker.example/s?q=%s")
        compose.onNodeWithTag("custom-search-use").assertIsNotEnabled()
        compose.onNodeWithTag("custom-search-suggest").performTextReplacement("")
        compose.onNodeWithTag("custom-search-use").assertIsEnabled().performClick()
        val kagi = CustomSearch.of("https://kagi.com/search?q=%s", "kg")!!
        assertEquals(listOf(kagi), settings.customSearches)
        // Adding one doesn't choose it.
        assertEquals(SearchEngine.Google, settings.searchEngine)
        compose.onNodeWithTag("engine-own-kg").performScrollTo().assert(hasText("kagi.com")).performClick()
        assertEquals(kagi, settings.searchEngine)
        compose.onNodeWithTag("engine-own-kg").assertIsSelected()
        // Its edit button doesn't push its radio button out of the column the others form.
        fun radioEnd(tag: String) = compose.onNodeWithTag("$tag-radio", useUnmergedTree = true).getBoundsInRoot().right
        assertEquals(radioEnd("engine-Google"), radioEnd("engine-own-kg"))
        // It is asked for no suggestions, and the setting says so.
        compose.onNodeWithText("kagi.com is not asked for suggestions", substring = true).assertExists()

        // A second one, with suggestions from its own site.
        compose.onNodeWithTag("engine-add").performScrollTo().performClick()
        compose.onNodeWithTag("custom-search-address").performTextReplacement("https://searx.example.org/search?q=%s")
        compose.onNodeWithTag("custom-search-keyword").performTextReplacement("kg")
        compose.onNodeWithText("Another search engine has this keyword.").assertExists()
        compose.onNodeWithTag("custom-search-keyword").performTextReplacement("")
        compose.onNodeWithTag("custom-search-suggest").performTextReplacement("https://searx.example.org/autocompleter?q=%s")
        compose.onNodeWithTag("custom-search-use").assertIsEnabled().performClick()
        assertEquals(listOf("kg", "example"), settings.customSearches.map { it.keyword })
        assertEquals("https://searx.example.org/autocompleter?q=%s", settings.customSearches.last().suggestTemplate)

        compose.onNodeWithTag("close-panel").performClick()
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.onNodeWithTag("address").performImeAction()
        compose.waitUntil(15_000) { tab.url?.startsWith("https://kagi.com/search?q=kotlin") == true }

        // Deleting the chosen engine chooses Google.
        openSettings()
        compose.onNodeWithTag("engine-own-kg-edit").performScrollTo().performClick()
        compose.onNodeWithTag("custom-search-delete").performClick()
        assertEquals(listOf("example"), settings.customSearches.map { it.keyword })
        assertEquals(SearchEngine.Google, settings.searchEngine)
        compose.onNodeWithTag("engine-Google").performScrollTo().assertIsSelected()
    }

    @Test
    fun aSearchRunsOnAnotherEngineThisOnceOrByItsKeyword() {
        val kagi = CustomSearch.of("https://kagi.com/search?q=%s", "k")!!
        settings = settings.copy(searchEngine = SearchEngine.DuckDuckGo, customSearches = listOf(kagi))
        offered = emptyList()
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("red pandas")
        // Offered with no suggestion at all: every engine but the chosen one.
        compose.onNodeWithTag("search-engines").assertExists()
        compose.onNodeWithTag("search-with-@ddg").assertDoesNotExist()
        compose.onNodeWithTag("search-engines").performScrollToNode(hasTestTag("search-with-k"))
        compose.onNodeWithTag("search-with-k").performClick()
        assertEquals("https://kagi.com/search?q=red+pandas", tab.url)
        assertEquals(SearchEngine.DuckDuckGo, settings.searchEngine)

        // A name Go searches for, as it ends in no known domain, may go to another engine too.
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("notes.txt")
        compose.onNodeWithTag("search-engines").assertExists()

        // An address isn't a search, and a keyword names its engine already.
        compose.onNodeWithTag("address").performTextReplacement("example.com")
        compose.onNodeWithTag("search-engines").assertDoesNotExist()
        compose.onNodeWithTag("address").performTextReplacement("@bing cats")
        compose.onNodeWithTag("search-engines").assertDoesNotExist()
        compose.onNodeWithTag("address").performImeAction()
        assertEquals("https://www.bing.com/search?q=cats", tab.url)
    }

    @Test
    fun aSuggestionGoesIntoTheFieldToTypeOnAndAPageCanLeaveTheHistory() {
        val kagi = CustomSearch.of("https://kagi.com/search?q=%s", "k")!!
        offered = listOf(
            Suggestion("Kotlin docs", "https://kotlinlang.org/docs/", Suggestion.Kind.History),
            Suggestion("kotlin coroutines", null, Suggestion.Kind.Search),
            Suggestion("kotlin flows", null, Suggestion.Kind.Search, engine = kagi),
        )
        show(PHONE_PORTRAIT)
        val start = tab.url
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 3 }
        // A search named by its engine's keyword keeps the keyword.
        compose.onAllNodesWithTag("suggestion-fill-in")[2].performClick()
        compose.onNodeWithTag("address").assert(hasEditableText("k kotlin flows "))
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 3 }
        compose.onAllNodesWithTag("suggestion-fill-in")[1].performClick()
        compose.onNodeWithTag("address").assert(hasEditableText("kotlin coroutines "))
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 3 }
        compose.onNodeWithContentDescription("Edit https://kotlinlang.org/docs/ in the address field").performClick()
        compose.onNodeWithTag("address").assert(hasEditableText("https://kotlinlang.org/docs/"))
        // Nothing loaded.
        assertEquals(start, tab.url)

        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 3 }
        compose.onNodeWithText("Kotlin docs").performTouchInput { longClick() }
        compose.onNodeWithTag("suggestion-forget").performClick()
        assertEquals(listOf("https://kotlinlang.org/docs/"), forgotten)
        compose.onAllNodesWithTag("suggestion").assertCountEquals(2)
    }

    @Test
    fun onAPhoneTheSettingsFillTheScreenAndBackClosesThem() {
        show(PHONE_PORTRAIT, pendingDeletions = 2)
        openSettings()
        compose.onNodeWithTag("bottom-bar").assertDoesNotExist()
        compose.onNodeWithTag("settings-pending-removal").performScrollTo().assertExists()
        compose.onNodeWithText("Version 1.2.3, with the GeckoView ${org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION} engine").performScrollTo().assertExists()
        Espresso.pressBack()
        compose.onNodeWithTag("panel-Settings").assertDoesNotExist()
        compose.onNodeWithTag("bottom-bar").assertExists()
    }

    @Test
    fun aboutLeadsToThePrivacyPolicyTheSourceAndEveryLicense() {
        show(PHONE_PORTRAIT)
        openSettings()
        compose.onNodeWithTag("about-privacy").performScrollTo().performClick()
        assertEquals(listOf(PRIVACY_POLICY), opened)
        // The page shows, in a new Tab of the Active Profile.
        compose.onNodeWithTag("panel-Settings").assertDoesNotExist()

        openSettings()
        compose.onNodeWithTag("about-source").performScrollTo().performClick()
        assertEquals(listOf(PRIVACY_POLICY, SOURCE_CODE), opened)

        openSettings()
        compose.onNodeWithTag("about-licenses").performScrollTo().performClick()
        compose.onNodeWithTag("licenses-dialog").assertExists()
        compose.onNodeWithText("Raymond Hill · GNU General Public License 3.0").assertExists()
        compose.onNodeWithTag("license-uBlock Origin").performClick()
        compose.onNodeWithText("GNU GENERAL PUBLIC LICENSE", substring = true).assertExists()
        compose.onNodeWithText("Close").performClick()
        // The engine's own page has its license and every notice it carries.
        compose.onNodeWithTag("license-GeckoView").performClick()
        assertEquals(listOf(PRIVACY_POLICY, SOURCE_CODE, "about:license"), opened)
    }

    @Test
    fun theLicenseListComesFromTheAppsOwnFile() {
        val listed = openSourceComponents(InstrumentationRegistry.getInstrumentation().targetContext)
        assertEquals(listOf("GeckoView", "uBlock Origin"), listed.take(2).map { it.name })
    }

    @Test
    fun withNoDeletedProfilesNothingIsSaidAboutThem() {
        show(TABLET_LANDSCAPE)
        openSettings()
        compose.onNodeWithTag("settings-pending-removal").assertDoesNotExist()
    }

    @Test
    fun theBrowserTakesItsAccentsFromTheActiveProfilesColor() {
        var primary = Color.Unspecified
        var onPrimary = Color.Unspecified
        var expected = Color.Unspecified
        var theme by mutableStateOf(ThemeChoice.Light)
        var color by mutableStateOf(ProfileColor.Teal.color)
        compose.mainClock.autoAdvance = true
        compose.setContent {
            JrnyTheme(theme) {
                // The Profile's own color, taken toward black only as far as 4.5:1 on its tinted lists needs.
                expected = app.jrny.browser.ui.theme.accentOn(color, dark = false, MaterialTheme.colorScheme.accentSurfaces())
                ProfileTheme(color) {
                    primary = MaterialTheme.colorScheme.primary
                    onPrimary = MaterialTheme.colorScheme.onPrimary
                }
            }
        }
        // On a light surface the accent is the Profile's color, with white on it.
        compose.waitUntil(5_000) { primary == expected && primary != Color.Unspecified }
        assertEquals(Color.White, onPrimary)
        // Another Profile, another accent.
        val teal = primary
        color = ProfileColor.Red.color
        compose.waitUntil(5_000) { primary == expected && primary != teal }
        // On a dark surface it is lightened to stay readable, and what sits on it is dark.
        theme = ThemeChoice.Dark
        compose.waitUntil(5_000) { primary.luminance() > ProfileColor.Red.color.luminance() + 0.2f }
        assertTrue("on a dark surface: $onPrimary", onPrimary.luminance() < 0.2f)
    }

    @Test
    fun theThemeSettingDecidesLightOrDark() {
        var background = 0f
        var theme by mutableStateOf(ThemeChoice.Dark)
        compose.setContent {
            JrnyTheme(theme) { background = MaterialTheme.colorScheme.background.luminance() }
        }
        compose.waitForIdle()
        assertTrue("dark background: $background", background < 0.2f)
        theme = ThemeChoice.Light
        compose.waitForIdle()
        assertTrue("light background: $background", background > 0.8f)
    }

    @Test
    fun aSearchGoesToTheChosenEngine() {
        settings = settings.copy(searchEngine = SearchEngine.DuckDuckGo)
        offered = emptyList()
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("two words")
        compose.onNodeWithTag("address").performImeAction()
        assertEquals("https://duckduckgo.com/?q=two+words", tab.url)
    }

    @Test
    fun typingOffersPagesAndSearchesInTheSidebarAndChoosingOneOpensIt() {
        // Typing brings up the keyboard. Forced onto a phone's screen, a tablet-sized window
        // would have none of the Sidebar's list left above it.
        assumeTrue(fitsTheScreen(TABLET_LANDSCAPE))
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("tab-list").assertExists()
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 2 }
        assertEquals(listOf("kotlin"), asked)
        // The suggestions take the Tab list's place while typing.
        compose.onNodeWithTag("tab-list").assertDoesNotExist()
        // The address field completes the site too (SPEC, "Browsing features"): the row is the one asked for.
        compose.onAllNodesWithTag("suggestion").filter(hasText("kotlinlang.org", substring = true)).assertCountEquals(1)

        compose.onNodeWithText("Kotlin docs").performClick()
        assertEquals("https://kotlinlang.org/docs/", tab.url)
        compose.onNodeWithTag("suggestions").assertDoesNotExist()
        compose.onNodeWithTag("tab-list").assertExists()
    }

    @Test
    fun openingAPanelGivesUpTheAddressBeingTyped() {
        assumeTrue(fitsTheScreen(TABLET_LANDSCAPE))
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 2 }

        openSettings()
        compose.onNodeWithTag("suggestions").assertDoesNotExist()
        compose.onNodeWithTag("tab-list").assertExists()
        // The field shows the page's own address again.
        compose.onNodeWithTag("address").assert(
            hasEditableText(tab.url!!),
        )
    }

    @Test
    fun onAPhoneASuggestedSearchRunsOnTheChosenEngine() {
        settings = settings.copy(searchEngine = SearchEngine.Bing)
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("kotlin")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 2 }
        compose.onNodeWithText("kotlin coroutines").performClick()
        assertEquals("https://www.bing.com/search?q=kotlin+coroutines", tab.url)
        compose.onNodeWithTag("suggestions").assertDoesNotExist()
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

/** A node whose test tag starts with [prefix]. */
private fun hasTestTagStartingWith(prefix: String) =
    androidx.compose.ui.test.SemanticsMatcher("test tag starts with $prefix") { node ->
        node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }
