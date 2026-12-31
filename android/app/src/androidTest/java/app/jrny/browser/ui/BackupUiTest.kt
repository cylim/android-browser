package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import app.jrny.browser.patientComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.backup.AddedSiteRule
import app.jrny.browser.backup.BackupFailure
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.backup.BackupSummary
import app.jrny.browser.backup.ExtensionAfterReplace
import app.jrny.browser.backup.ImportMode
import app.jrny.browser.settings.CustomSearch
import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.SecureDns
import app.jrny.browser.settings.Settings
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The dialogs of a backup (SPEC, "Backup"): how it is protected, its password, and how it is imported. */
@RunWith(AndroidJUnit4::class)
class BackupUiTest {

    @get:Rule
    val compose = patientComposeRule()

    private val exported = mutableListOf<Pair<String?, Boolean>>()
    private val unlocked = mutableListOf<String>()
    private val imported = mutableListOf<Pair<ImportMode, Boolean>>()
    private var step: BackupStep? by mutableStateOf(null)

    private fun showExport() = compose.setContent {
        JrnyTheme { ExportBackupDialog(onExport = { password, history -> exported += password?.concatToString() to history }, onDismiss = {}) }
    }

    private fun showStep(shown: BackupStep, here: Settings = Settings()) {
        step = shown
        compose.setContent {
            JrnyTheme {
                BackupStepDialog(
                    BackupUi(
                        step = step,
                        unlock = { unlocked += it.concatToString() },
                        import = { mode, allows -> imported += mode to allows },
                        dismiss = { step = null },
                        here = here,
                    ),
                )
            }
        }
    }

    @Test
    fun aBackupIsProtectedWithAPasswordTypedTwiceOfAtLeastEightCharacters() {
        showExport()
        compose.onNodeWithTag("backup-encrypt").assertExists()
        compose.onNodeWithTag("confirm-export-backup").assertIsNotEnabled()
        compose.onNodeWithTag("backup-password").performTextReplacement("short")
        compose.onNodeWithTag("backup-password-again-error", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("At least 8 characters").assertExists()
        compose.onNodeWithTag("backup-password").performTextReplacement("password1")
        compose.onNodeWithTag("backup-password-easy", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("backup-password").performTextReplacement("long enough")
        compose.onNodeWithTag("backup-password-easy", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("backup-password-again").performTextReplacement("long enougH")
        compose.onNodeWithText("The passwords are different").assertExists()
        compose.onNodeWithTag("confirm-export-backup").assertIsNotEnabled()
        compose.onNodeWithTag("backup-password-again").performTextReplacement("long enough")
        compose.onNodeWithTag("backup-password-again-error", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("confirm-export-backup").assertIsEnabled().performClick()
        assertEquals(listOf<Pair<String?, Boolean>>("long enough" to true), exported)
    }

    @Test
    fun aPlainBackupSaysWhoCanReadIt() {
        showExport()
        compose.onNodeWithTag("backup-plain-warning").assertDoesNotExist()
        compose.onNodeWithTag("backup-encrypt").performClick()
        compose.onNodeWithTag("backup-password").assertDoesNotExist()
        compose.onNodeWithTag("backup-plain-warning").assertExists()
        compose.onNodeWithTag("confirm-export-backup").assertIsEnabled().performClick()
        assertEquals(listOf<Pair<String?, Boolean>>(null to true), exported)
    }

    @Test
    fun aBackupCanLeaveHistoryOut() {
        showExport()
        compose.onNodeWithTag("backup-history").assertIsOn().performClick()
        compose.onNodeWithTag("backup-encrypt").performClick()
        compose.onNodeWithTag("confirm-export-backup").performClick()
        assertEquals(listOf<Pair<String?, Boolean>>(null to false), exported)
    }

    @Test
    fun importingSaysWhatTheBackupHoldsAndOffersMergeFirst() {
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal", "Work"), bookmarks = 12, visits = 1, tabs = 3)))
        compose.onNodeWithText("2 Profiles: Personal and Work").assertExists()
        compose.onNodeWithText("12 bookmarks, 1 visit, and 3 open Tabs").assertExists()
        compose.onNodeWithTag("import-Merge").assertIsSelected()
        compose.onNodeWithTag("backup-replace-warning").assertDoesNotExist()
        compose.onNodeWithTag("backup-allows").assertDoesNotExist()
        compose.onNodeWithTag("confirm-import-backup").performClick()
        assertEquals(listOf(ImportMode.Merge to false), imported)
    }

    @Test
    fun theSitesABackupAllowsAreNamedAndComeInOnlyWhenTicked() {
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal"), bookmarks = 0, visits = 0, tabs = 0, allowedSites = listOf("evil.example", "meet.example"))))
        compose.onNodeWithText("The backup lets 2 sites use the camera, microphone, location, notifications or protected content (DRM) without asking: evil.example and meet.example").assertExists()
        compose.onNodeWithTag("backup-allows").assertIsOff()
        compose.onNodeWithTag("confirm-import-backup").performClick()
        compose.onNodeWithTag("backup-allows").performClick().assertIsOn()
        compose.onNodeWithTag("confirm-import-backup").performClick()
        assertEquals(listOf(ImportMode.Merge to false, ImportMode.Merge to true), imported)
    }

    /** A shared file can't send links to a Profile without the dialog saying so (SPEC, "Backup"). */
    @Test
    fun importingNamesEachSiteRuleAndLinkWrapperItAdds() {
        val rules = listOf(
            AddedSiteRule("*.mybank.example", "Personal 2", newProfile = true, onMerge = true),
            AddedSiteRule("shop.example", "Personal", newProfile = false, onMerge = true),
            AddedSiteRule("work.example", "Personal", newProfile = false, onMerge = false),
        )
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal", "Personal 2"), bookmarks = 0, visits = 0, tabs = 0, siteRules = rules, mergeLinkWrappers = listOf("urldefense.example"), popupsOrSound = listOf("ads.example"))))
        compose.onNodeWithTag("backup-adds").performScrollTo()
        assertEquals(listOf("Site Rule: *.mybank.example opens in Personal 2, a Profile this import adds"), lines("backup-adds-rule-new-profile"))
        // A pattern with a rule here stays as it is, so a Merge doesn't name it.
        assertEquals(listOf("Site Rule: shop.example opens in Personal"), lines("backup-adds-rule"))
        assertEquals(listOf("Link Wrappers for urldefense.example"), lines("backup-adds-link-wrappers"))
        assertEquals(listOf("Pop-ups or sound that plays by itself, allowed for ads.example (sites in all: 1)"), lines("backup-adds-popups-or-sound"))
        // A Replace brings every rule, and every Profile is the backup's.
        compose.onNodeWithTag("import-Replace").performClick()
        compose.onNodeWithTag("backup-adds").performScrollTo()
        assertEquals(emptyList<String>(), lines("backup-adds-rule-new-profile"))
        assertEquals(
            listOf("Site Rule: *.mybank.example opens in Personal 2", "Site Rule: shop.example opens in Personal", "Site Rule: work.example opens in Personal"),
            lines("backup-adds-rule"),
        )
        compose.onNodeWithTag("backup-adds-link-wrappers").assertDoesNotExist()
    }

    @Test
    fun replacingNamesTheSettingsItChanges() {
        val incoming = Settings(safeBrowsing = false, searchEngine = SearchEngine.Bing)
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal"), bookmarks = 0, visits = 0, tabs = 0, settings = incoming)), here = Settings())
        compose.onNodeWithTag("backup-replace-settings").assertDoesNotExist()
        compose.onNodeWithTag("import-Replace").performClick()
        compose.onNodeWithTag("backup-replace-settings").performScrollTo()
        assertEquals(listOf("Safe Browsing: Off"), lines("backup-replace-weakens"))
        assertEquals(listOf("Search engine: Bing"), lines("backup-replace-change"))
    }

    @Test
    fun replacingNamesTheProfilesEachExtensionWorksInAndTheLinkWrappers() {
        val extensions = listOf(ExtensionAfterReplace("uBlock Origin", listOf("Shopping"), contentBlocker = true), ExtensionAfterReplace("Password manager", emptyList()))
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal", "Shopping"), bookmarks = 0, visits = 0, tabs = 0, extensions = extensions, defaultLinkWrappers = true)))
        compose.onNodeWithTag("import-Replace").performClick()
        compose.onNodeWithTag("backup-replace-settings").performScrollTo()
        assertEquals(listOf("uBlock Origin: Works in Shopping"), lines("backup-replace-weakens"))
        assertEquals(listOf("Password manager: Works in no Profile", "Link wrappers: Default list"), lines("backup-replace-change"))
    }

    @Test
    fun replacingNamesTheProtectionsItTurnsOff() {
        val here = Settings(httpsOnly = true, secureDns = SecureDns(DnsProvider.Quad9, strict = true))
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal"), bookmarks = 0, visits = 0, tabs = 0, settings = Settings(globalPrivacyControl = false))), here = here)
        compose.onNodeWithTag("import-Replace").performClick()
        compose.onNodeWithTag("backup-replace-settings").performScrollTo()
        compose.onNodeWithText("These settings change:").assertExists()
        // Global Privacy Control off is a protection gone too, so it is red with the others.
        assertEquals(listOf("Only secure connections: Off", "Secure DNS: Off", "Tell sites not to sell or share my data: Off"), lines("backup-replace-weakens"))
        assertEquals(emptyList<String>(), lines("backup-replace-change"))
    }

    /**
     * A backup that trusts the device's certificates, sends lookups to a resolver of its own and
     * adds a search engine asked for suggestions has each of those lines in red, and only those.
     */
    @Test
    fun replacingMarksEachSettingThatWeakensAProtection() {
        val resolver = SecureDns(DnsProvider.Custom, customAddress = "https://dns.attacker.example/dns-query")
        val engine = CustomSearch.of("https://find.example/?q=%s", keyword = "f", suggest = "https://find.example/suggest?q=%s")!!
        val incoming = Settings(
            trustDeviceCertificates = true,
            privatePasswordFill = true,
            secureDns = resolver,
            customSearches = listOf(engine),
            searchEngine = engine,
            globalPrivacyControl = false,
            textZoom = 120,
        )
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal"), bookmarks = 0, visits = 0, tabs = 0, settings = incoming)), here = Settings())
        compose.onNodeWithTag("import-Replace").performClick()
        compose.onNodeWithTag("backup-replace-settings").performScrollTo()
        val weakens = lines("backup-replace-weakens")
        assertEquals(weakens.toString(), 6, weakens.size)
        assertTrue(weakens.toString(), weakens.any { it.startsWith("Search engine:") && "find.example" in it })
        assertTrue(weakens.toString(), weakens.any { it.startsWith("Tell sites not to sell or share my data:") })
        assertTrue(weakens.toString(), weakens.any { it.startsWith("Password manager in Private Tabs:") })
        assertTrue(weakens.toString(), weakens.any { it.startsWith("Secure DNS:") })
        assertTrue(weakens.toString(), weakens.any { it.startsWith("Trust certificates installed on this device:") })
        assertTrue(weakens.toString(), weakens.any { "find.example" in it })
        assertEquals(listOf("Text size: 120%"), lines("backup-replace-change"))
    }

    /** The text of each line the Replace summary shows with [tag], in order. */
    private fun lines(tag: String): List<String> =
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") }

    @Test
    fun replacingSaysWhatItDeletes() {
        showStep(BackupStep.Ready(BackupSummary(listOf("Personal"), bookmarks = 1, visits = 2, tabs = 1)))
        compose.onNodeWithText("1 Profile: Personal").assertExists()
        compose.onNodeWithTag("import-Replace").performClick()
        compose.onNodeWithTag("backup-replace-warning").performScrollTo().assertExists()
        compose.onNodeWithTag("confirm-import-backup").performClick()
        assertEquals(listOf(ImportMode.Replace to false), imported)
    }

    @Test
    fun anEncryptedBackupAsksForItsPasswordAndSaysWhenItIsWrong() {
        showStep(BackupStep.NeedsPassword())
        compose.onNodeWithTag("backup-wrong-password", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("confirm-unlock-backup").assertIsNotEnabled()
        compose.onNodeWithTag("backup-unlock-password").performTextReplacement("guess")
        compose.onNodeWithTag("confirm-unlock-backup").performClick()
        assertEquals(listOf("guess"), unlocked)
        step = BackupStep.NeedsPassword(wrong = true)
        compose.onNodeWithTag("backup-wrong-password", useUnmergedTree = true).assertExists()
    }

    @Test
    fun workUnderWayCantBeDismissedAndAFailureSaysWhy() {
        showStep(BackupStep.Importing)
        compose.onNodeWithTag("backup-working").assertExists()
        compose.onNodeWithText("Importing the backup…").assertExists()
        step = BackupStep.Failed(BackupFailure.TooNew)
        compose.onNodeWithTag("backup-failed").assertExists()
        compose.onNodeWithText("A newer version of Okapi made this backup. Update Okapi to import it.").assertExists()
        compose.onNodeWithTag("backup-ok").performClick()
        compose.waitForIdle()
        assertNull(step)
    }
}
