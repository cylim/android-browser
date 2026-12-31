package app.jrny.browser.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.jrny.browser.BrowsingData
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import app.jrny.browser.R
import app.jrny.browser.library.HistoryRange
import kotlin.math.roundToInt
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.ThemeChoice
import kotlinx.coroutines.launch

/** The app's settings and how to change them. */
class SettingsUi(
    val settings: Settings = Settings(),
    val update: ((Settings) -> Settings) -> Unit = {},
    /** Deleted Profiles whose web data is wiped at the next cold start (SPEC, "Profiles"). */
    val pendingDeletions: Int = 0,
    val version: String = "",
    /** Clears what is chosen from the Active Profile (SPEC, "Clear browsing data"). */
    val clearBrowsingData: (Set<BrowsingData>, HistoryRange) -> Unit = { _, _ -> },
    val backup: BackupUi = BackupUi(),
    /** Turns "Lock Private Tabs when you leave" on or off, asking first to turn it off (SPEC, "Locks"). */
    val lockPrivateTabs: (Boolean) -> Unit = {},
    /** Whether the device has a screen lock, which a lock needs. */
    val canLock: Boolean = true,
    /** Lets an extension work in the chosen Profiles only, or in every Profile when null (SPEC, "Extensions"). */
    val setExtensionProfiles: (org.mozilla.geckoview.WebExtension, Set<app.jrny.browser.profile.ProfileId>?) -> Unit = { _, _ -> },
    /** The UnifiedPush distributor apps installed now (SPEC, "Push"). */
    val pushDistributors: () -> List<app.jrny.browser.push.Distributor> = { emptyList() },
    /** Every Profile, for choosing those whose sites may push. */
    val profiles: List<app.jrny.browser.profile.Profile> = emptyList(),
    /** Brings pushes through a distributor, or none, to the Profiles chosen. */
    val setPush: (String?, Set<app.jrny.browser.profile.ProfileId>) -> Unit = { _, _ -> },
    /** Sync through a folder the person picks (SPEC, "Sync"). */
    val sync: SyncUi = SyncUi(),
    /**
     * Answers the Start Page's one offer to hide cookie notices, true to hide them, or null while
     * no offer is made: once answered, or while uBlock Origin is off.
     */
    val cookieOffer: ((Boolean) -> Unit)? = null,
    /** Answers the Start Page's one offer to turn on "Check for new versions", true to turn it on, or null while none is made. */
    val updateOffer: ((Boolean) -> Unit)? = null,
    /** The offer's third answer, to install new versions too, in the GitHub build only (ADR 0020). */
    val updateOfferInstall: (() -> Unit)? = null,
    /** Okapi's installer of its own new versions, in the GitHub build only (ADR 0020). */
    val selfUpdate: SelfUpdateUi? = null,
    /** How many Tabs "Close Tabs after 30 days" would close now, in every Profile. */
    val countOldTabs: suspend () -> Int = { 0 },
    /** Whether Google's Safe Browsing lists have gone without an update for 3 days ([app.jrny.browser.engine.SafeBrowsingLists]). */
    val safeBrowsingStale: suspend () -> Boolean = { false },
    /** What About says of a newer version or an old engine (SPEC, "About"). */
    val updateNotice: app.jrny.browser.engine.UpdateNotice = app.jrny.browser.engine.UpdateNotice.None,
    /** When the check for new versions last had GitHub's answer, in milliseconds since 1970, or null. */
    val releaseCheckedAt: Long? = null,
    /** The shown page's site, whose own search engine Settings may offer to add, or null. */
    val siteSearch: app.jrny.browser.settings.SiteSearch? = null,
)

/**
 * The app's settings, in the page's place. Most are shared by all Profiles; the ones that belong
 * to the Active Profile alone sit under its name. Each row is at least 56dp tall; text starts on
 * the panel's text line, and switches and radio buttons end 16dp from the column's edge.
 */
@Composable
fun SettingsPanel(
    ui: SettingsUi,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** How many Site Rules there are, shown on the row that leads to them. */
    siteRules: Int = 0,
    onSiteRules: () -> Unit = {},
    /** The Active Profile, whose Site settings the row that leads to them names. */
    profileName: String = "",
    /** How many sites the Active Profile has Site settings for. */
    sites: Int = 0,
    onSiteSettings: () -> Unit = {},
    /** The Active Profile's id: Clear browsing data's dialog belongs to it, and closes if it changes. */
    profileId: String = "",
    /** How many extensions are installed, shown on the row that leads to them. */
    extensions: Int = 0,
    onExtensions: () -> Unit = {},
    /** Opens Translations, the language models for translating pages (SPEC, "Translate pages"). */
    onTranslations: () -> Unit = {},
    /** Opens a web address in a new Tab of the Active Profile: the privacy policy, the source code. */
    onOpenWeb: (String) -> Unit = {},
) {
    val settings = ui.settings
    var clearing by remember(profileId) { mutableStateOf(false) }
    var choosingDns by remember { mutableStateOf(false) }
    if (choosingDns) {
        SecureDnsDialog(
            settings.secureDns,
            onChoose = { dns ->
                ui.update { it.copy(secureDns = dns) }
                choosingDns = false
            },
            onDismiss = { choosingDns = false },
        )
    }
    var choosingLanguages by remember { mutableStateOf(false) }
    if (choosingLanguages) {
        WebsiteLanguagesDialog(settings.websiteLanguages, onChange = { list -> ui.update { it.copy(websiteLanguages = list) } }, onDismiss = { choosingLanguages = false })
    }
    var choosingHomepage by remember { mutableStateOf(false) }
    if (choosingHomepage) {
        HomepageDialog(
            settings.homepage,
            onChoose = { address ->
                ui.update { it.copy(homepage = address) }
                choosingHomepage = false
            },
            onDismiss = { choosingHomepage = false },
        )
    }
    var choosingAutoplay by remember { mutableStateOf(false) }
    if (choosingAutoplay) {
        AutoplayDialog(
            settings.autoplay,
            onChoose = { choice ->
                ui.update { it.copy(autoplay = choice) }
                choosingAutoplay = false
            },
            onDismiss = { choosingAutoplay = false },
        )
    }
    var choosingPermissions by remember { mutableStateOf(false) }
    if (choosingPermissions) {
        SitePermissionsDialog(
            settings.blockedPermissions,
            onChange = { blocked -> ui.update { it.copy(blockedPermissions = blocked) } },
            onDismiss = { choosingPermissions = false },
        )
    }
    var choosingPush by remember { mutableStateOf(false) }
    val distributors = remember(choosingPush, settings.pushDistributor) { ui.pushDistributors() }
    if (choosingPush) {
        PushDialog(
            settings.pushDistributor,
            distributors,
            ui.profiles,
            onChoose = { distributor, profiles ->
                ui.setPush(distributor, profiles)
                choosingPush = false
            },
            onDismiss = { choosingPush = false },
            onOpenWeb = { page ->
                choosingPush = false
                onOpenWeb(page)
            },
        )
    }
    var syncing by remember { mutableStateOf(false) }
    if (syncing) SyncDialog(ui.sync) { syncing = false }
    // Turning "Close Tabs after 30 days" on asks first when it would close Tabs at once.
    var closingOld by remember { mutableStateOf<Int?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    closingOld?.let { count ->
        CloseOldTabsDialog(
            count,
            onClose = {
                ui.update { it.copy(closeOldTabs = true) }
                closingOld = null
            },
            onDismiss = { closingOld = null },
        )
    }
    if (clearing) {
        ClearBrowsingDataDialog(
            profileName,
            onClear = { chosen, range ->
                ui.clearBrowsingData(chosen, range)
                clearing = false
            },
            onDismiss = { clearing = false },
        )
    }
    // The password waits here, in memory only, while the person chooses where the backup goes.
    var exportPassword by remember { mutableStateOf<CharArray?>(null) }
    // These survive Android recreating the activity meanwhile; the password doesn't.
    var askingExport by rememberSaveable { mutableStateOf(false) }
    var exportEncrypted by rememberSaveable { mutableStateOf(false) }
    var exportHistory by rememberSaveable { mutableStateOf(true) }
    // A place already chosen for a backup whose password was lost: the dialog asks again for it.
    var exportTarget by rememberSaveable { mutableStateOf<Uri?>(null) }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_TYPE)) { target ->
        val password = exportPassword
        exportPassword = null
        when {
            // Back to the dialog, which still has what was typed.
            target == null -> password?.fill('\u0000')
            // Never written plain because the password was lost on the way.
            exportEncrypted && password == null -> {
                exportTarget = target
                askingExport = true
            }
            else -> {
                askingExport = false
                ui.backup.export(target, password, exportHistory)
            }
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { source ->
        if (source != null) ui.backup.open(source)
    }
    val saveBookmarks = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BOOKMARKS_TYPE)) { target ->
        if (target != null) ui.backup.exportBookmarks(target)
    }
    val openBookmarks = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { source ->
        if (source != null) ui.backup.openBookmarks(source)
    }
    if (askingExport) {
        ExportBackupDialog(
            onExport = { password, history ->
                val chosen = exportTarget
                exportHistory = history
                if (chosen != null) {
                    exportTarget = null
                    askingExport = false
                    ui.backup.export(chosen, password, history)
                } else {
                    exportPassword = password
                    exportEncrypted = password != null
                    saveBackup.launch(backupFileName())
                }
            },
            onDismiss = {
                askingExport = false
                exportTarget = null
            },
        )
    }
    // Trusting the device's certificate authorities weakens every secure page, so it asks once first.
    var askingTrust by rememberSaveable { mutableStateOf(false) }
    if (askingTrust) {
        AlertDialog(
            onDismissRequest = { askingTrust = false },
            modifier = Modifier.testTag("trust-certificates-ask"),
            title = { Text(stringResource(R.string.trust_device_certificates_ask)) },
            text = { Text(stringResource(R.string.trust_device_certificates_ask_body)) },
            confirmButton = {
                TextButton(onClick = { askingTrust = false; ui.update { it.copy(trustDeviceCertificates = true) } }, modifier = Modifier.testTag("trust-certificates-confirm")) {
                    Text(stringResource(R.string.trust_device_certificates_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { askingTrust = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    PanelFrame(
        tag = "panel-Settings",
        title = stringResource(R.string.settings),
        subtitle = null,
        onClose = onClose,
        modifier = modifier,
    ) {
        // App settings first, each section for one thing; then what belongs to the Active
        // Profile alone, under its name; then backups and About.
        var query by rememberSaveable { mutableStateOf("") }
        val filter = remember(query) { SettingsFilter(query) }
        // The rows follow the search typed at their top (SettingsSearch.kt).
        CompositionLocalProvider(LocalSettingsFilter provides filter) { Column(Modifier.verticalScroll(rememberScrollState()).padding(contentPadding)) {
            PanelSearchField(query, { query = it }, R.string.search_settings, "settings-search")
            SettingsSection(stringResource(R.string.general)) {
                DefaultBrowserRow()
                LanguageRow()
                Link(
                    title = R.string.website_languages,
                    explanation = stringResource(R.string.website_languages_explanation),
                    value = websiteLanguagesLabel(settings.websiteLanguages),
                    tag = "setting-website-languages",
                ) { choosingLanguages = true }
            }

            SettingsSection(stringResource(R.string.search_engine)) {
                // The block shows for its heading and for any engine's name or keyword in it.
                val engines = (SearchEngine.entries + settings.customSearches).flatMap { listOf(it.label, it.keyword) }
                Searchable(stringResource(R.string.search_engine), stringResource(R.string.custom_search_add), stringResource(R.string.search_keyword_hint), *engines.toTypedArray()) {
                    SearchEngineChoices(settings, ui.update, ui.siteSearch)
                }
                Toggle(
                    title = R.string.search_suggestions,
                    explanation = if (settings.searchEngine.suggestTemplate == null) {
                        stringResource(R.string.search_suggestions_custom_explanation, settings.searchEngine.label)
                    } else {
                        stringResource(R.string.search_suggestions_explanation, settings.searchEngine.label)
                    },
                    checked = settings.suggestions,
                    tag = "setting-suggestions",
                ) { on -> ui.update { it.copy(suggestions = on) } }
            }

            SettingsSection(stringResource(R.string.safety)) {
                Toggle(
                    title = R.string.safe_browsing,
                    explanation = stringResource(R.string.safe_browsing_explanation),
                    checked = settings.safeBrowsing,
                    tag = "setting-safe-browsing",
                ) { on -> ui.update { it.copy(safeBrowsing = on) } }
                // Updates that fail say nothing by themselves: the lists would grow old under "On".
                val stale by produceState(false, settings.safeBrowsing) { value = settings.safeBrowsing && ui.safeBrowsingStale() }
                if (stale && LocalSettingsFilter.current.matches(stringResource(R.string.safe_browsing), stringResource(R.string.safe_browsing_stale))) {
                    Text(
                        stringResource(R.string.safe_browsing_stale),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET).padding(bottom = 8.dp).testTag("safe-browsing-stale"),
                    )
                }
                Toggle(
                    title = R.string.https_only,
                    explanation = stringResource(R.string.https_only_explanation),
                    checked = settings.httpsOnly,
                    tag = "setting-https-only",
                ) { on -> ui.update { it.copy(httpsOnly = on) } }
                Toggle(
                    title = R.string.trust_device_certificates,
                    explanation = stringResource(R.string.trust_device_certificates_explanation),
                    checked = settings.trustDeviceCertificates,
                    tag = "setting-device-certificates",
                ) { on -> if (on) askingTrust = true else ui.update { it.copy(trustDeviceCertificates = false) } }
                Link(
                    title = R.string.secure_dns,
                    explanation = stringResource(R.string.secure_dns_explanation),
                    value = secureDnsLabel(settings.secureDns),
                    tag = "setting-secure-dns",
                    onClick = { choosingDns = true },
                )
                Link(
                    title = R.string.push,
                    explanation = stringResource(R.string.push_explanation),
                    value = pushLabel(settings.pushDistributor, distributors),
                    tag = "setting-push",
                    onClick = { choosingPush = true },
                )
                Toggle(
                    title = R.string.global_privacy_control,
                    explanation = stringResource(R.string.global_privacy_control_explanation),
                    checked = settings.globalPrivacyControl,
                    tag = "setting-gpc",
                ) { on -> ui.update { it.copy(globalPrivacyControl = on) } }
                Toggle(
                    title = R.string.hide_cookie_notices,
                    explanation = stringResource(R.string.hide_cookie_notices_explanation),
                    checked = settings.hideCookieNotices,
                    tag = "setting-cookie-notices",
                ) { on -> ui.update { it.copy(hideCookieNotices = on) } }
                Toggle(
                    title = R.string.lock_private_tabs,
                    explanation = stringResource(if (ui.canLock || settings.lockPrivateTabs) R.string.lock_private_tabs_explanation else R.string.lock_needs_screen_lock),
                    checked = settings.lockPrivateTabs,
                    tag = "setting-lock-private-tabs",
                    enabled = ui.canLock || settings.lockPrivateTabs,
                ) { on -> ui.lockPrivateTabs(on) }
                PasswordManagerRow()
                Toggle(
                    title = R.string.private_password_fill,
                    explanation = stringResource(R.string.private_password_fill_explanation),
                    checked = settings.privatePasswordFill,
                    tag = "setting-private-password-fill",
                ) { on -> ui.update { it.copy(privatePasswordFill = on) } }
            }

            SettingsSection(stringResource(R.string.theme)) {
                Searchable(stringResource(R.string.theme), stringResource(R.string.theme_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)) { Column(Modifier.selectableGroup()) {
                    ThemeChoice.entries.forEach { theme ->
                        val label = when (theme) {
                            ThemeChoice.System -> R.string.theme_system
                            ThemeChoice.Light -> R.string.theme_light
                            ThemeChoice.Dark -> R.string.theme_dark
                        }
                        Choice(stringResource(label), selected = settings.theme == theme, tag = "theme-${theme.name}") {
                            ui.update { it.copy(theme = theme) }
                        }
                    }
                } }
                // Where a person looking for a Profile's colors under Theme finds them.
                Note(stringResource(R.string.theme_profile_colors), "theme-profile-colors")
            }

            SettingsSection(stringResource(R.string.tabs)) {
                // How the Tabs and the bar that lists them are laid out, then what becomes of old Tabs.
                Toggle(
                    title = R.string.compact_tabs,
                    explanation = stringResource(R.string.compact_tabs_explanation),
                    checked = settings.compactTabs,
                    tag = "setting-compact-tabs",
                ) { on -> ui.update { it.copy(compactTabs = on) } }
                Toggle(
                    title = R.string.address_bar_top,
                    explanation = stringResource(R.string.address_bar_top_explanation),
                    checked = settings.addressBarTop,
                    tag = "setting-address-bar-top",
                ) { on -> ui.update { it.copy(addressBarTop = on) } }
                Link(
                    title = R.string.homepage,
                    explanation = stringResource(R.string.homepage_explanation),
                    value = homepageLabel(settings.homepage),
                    tag = "setting-homepage",
                    onClick = { choosingHomepage = true },
                )
                Toggle(
                    title = R.string.inactive_tabs_setting,
                    explanation = stringResource(R.string.inactive_tabs_explanation),
                    checked = settings.inactiveTabs,
                    tag = "setting-inactive-tabs",
                ) { on -> ui.update { it.copy(inactiveTabs = on) } }
                Toggle(
                    title = R.string.close_old_tabs_setting,
                    explanation = stringResource(R.string.close_old_tabs_explanation),
                    checked = settings.closeOldTabs,
                    tag = "setting-close-old-tabs",
                ) { on ->
                    if (!on) {
                        ui.update { it.copy(closeOldTabs = false) }
                    } else {
                        scope.launch {
                            val count = ui.countOldTabs()
                            if (count == 0) ui.update { it.copy(closeOldTabs = true) } else closingOld = count
                        }
                    }
                }
            }

            SettingsSection(stringResource(R.string.pages)) {
                Toggle(
                    title = R.string.text_follows_device,
                    explanation = stringResource(R.string.text_follows_device_explanation),
                    checked = settings.textFollowsDevice,
                    tag = "setting-text-follows-device",
                ) { on -> ui.update { it.copy(textFollowsDevice = on) } }
                if (!settings.textFollowsDevice) Searchable(stringResource(R.string.text_size)) { TextSize(settings.textZoom) { zoom -> ui.update { it.copy(textZoom = zoom) } } }
                Toggle(
                    title = R.string.darken_pages,
                    explanation = stringResource(R.string.darken_pages_explanation),
                    checked = settings.darkenPages,
                    tag = "setting-darken-pages",
                ) { on -> ui.update { it.copy(darkenPages = on) } }
                Toggle(
                    title = R.string.pull_to_refresh,
                    explanation = stringResource(R.string.pull_to_refresh_explanation),
                    checked = settings.pullToRefresh,
                    tag = "setting-pull-to-refresh",
                ) { on -> ui.update { it.copy(pullToRefresh = on) } }
                Toggle(
                    title = R.string.desktop_everywhere,
                    explanation = stringResource(R.string.desktop_everywhere_explanation),
                    checked = settings.desktopEverywhere,
                    tag = "setting-desktop-everywhere",
                ) { on -> ui.update { it.copy(desktopEverywhere = on) } }
                Link(
                    title = R.string.autoplay,
                    // The choices are too long for the row's end: the chosen one is its second line.
                    explanation = autoplayLabel(settings.autoplay),
                    value = "",
                    tag = "setting-autoplay",
                    onClick = { choosingAutoplay = true },
                )
                Link(
                    title = R.string.site_permissions,
                    explanation = sitePermissionsSummary(settings.blockedPermissions),
                    value = "",
                    tag = "setting-site-permissions",
                    keywords = permissionLabels(),
                    onClick = { choosingPermissions = true },
                )
                Link(
                    title = R.string.translations,
                    explanation = stringResource(R.string.translations_explanation),
                    value = "",
                    tag = "setting-translations",
                    onClick = onTranslations,
                )
            }

            SettingsSection(stringResource(R.string.links_from_other_apps)) {
                Link(
                    title = R.string.site_rules,
                    explanation = stringResource(R.string.site_rules_setting_explanation),
                    value = if (siteRules == 0) stringResource(R.string.site_rules_none) else pluralStringResource(R.plurals.site_rule_count, siteRules, siteRules),
                    tag = "setting-site-rules",
                    onClick = onSiteRules,
                )
            }

            SettingsSection(stringResource(R.string.extensions)) {
                Link(
                    title = R.string.extensions,
                    explanation = stringResource(R.string.extensions_explanation),
                    value = if (extensions == 0) stringResource(R.string.extensions_none) else pluralStringResource(R.plurals.extension_count, extensions, extensions),
                    tag = "setting-extensions",
                    onClick = onExtensions,
                )
            }

            SettingsSection(stringResource(R.string.settings_profile_section, profileName)) {
                Link(
                    title = R.string.site_settings,
                    explanation = stringResource(R.string.site_settings_explanation, profileName),
                    value = if (sites == 0) stringResource(R.string.site_settings_none) else pluralStringResource(R.plurals.site_count, sites, sites),
                    tag = "setting-site-settings",
                    onClick = onSiteSettings,
                )
                Link(
                    title = R.string.clear_browsing_data,
                    explanation = stringResource(R.string.clear_browsing_data_explanation, profileName),
                    value = "",
                    tag = "setting-clear-data",
                    onClick = { clearing = true },
                )
                // A bookmark file holds the Active Profile's bookmarks only, so its rows are this Profile's.
                Link(
                    title = R.string.export_bookmarks,
                    explanation = stringResource(R.string.export_bookmarks_explanation, profileName),
                    value = "",
                    tag = "setting-export-bookmarks",
                    onClick = { saveBookmarks.launch(bookmarksFileName()) },
                )
                Link(
                    title = R.string.import_bookmarks,
                    explanation = stringResource(R.string.import_bookmarks_explanation, profileName),
                    value = "",
                    tag = "setting-import-bookmarks",
                    // Some file managers call a .html file something else.
                    onClick = { openBookmarks.launch(arrayOf(BOOKMARKS_TYPE, "application/xhtml+xml", "application/octet-stream", "text/plain")) },
                )
            }

            SettingsSection(stringResource(R.string.sync)) {
                Link(
                    title = R.string.sync,
                    explanation = stringResource(R.string.sync_explanation),
                    value = syncLabel(ui.sync),
                    tag = "setting-sync",
                    onClick = { syncing = true },
                )
            }

            SettingsSection(stringResource(R.string.backup)) {
                Link(
                    title = R.string.export_backup,
                    explanation = stringResource(R.string.export_backup_explanation),
                    value = "",
                    tag = "setting-export-backup",
                    onClick = { askingExport = true },
                )
                Link(
                    title = R.string.import_backup,
                    explanation = stringResource(R.string.import_backup_explanation),
                    value = "",
                    tag = "setting-import-backup",
                    // Some file managers don't call a .json file JSON.
                    onClick = { openBackup.launch(arrayOf(BACKUP_TYPE, "application/octet-stream", "text/plain")) },
                )
                if (ui.pendingDeletions > 0) {
                    Note(pluralStringResource(R.plurals.profiles_pending_removal, ui.pendingDeletions, ui.pendingDeletions), "settings-pending-removal")
                }
            }

            AboutSection(
                ui.version, onOpenWeb, ui.updateNotice, settings.checkForUpdates, ui.releaseCheckedAt,
                // Installing needs the check: off, it turns installing off too, and installing turns it on.
                onChecking = { on -> ui.update { it.copy(checkForUpdates = on, installUpdates = on && it.installUpdates) } },
                selfUpdate = ui.selfUpdate,
                installing = settings.installUpdates,
                onInstalling = { on -> ui.update { it.copy(installUpdates = on, checkForUpdates = it.checkForUpdates || on) } },
            )
            // After the rows, so each has been counted.
            if (filter.searching && filter.found == 0) NoMatch()
        } }
    }
}

/** Backup files are JSON, encrypted or not (SPEC, "Backup"). */
private const val BACKUP_TYPE = "application/json"

/** The name the save dialog offers, with today's date: `okapi-backup-2026-11-25.json`. */
private fun backupFileName(): String = "okapi-backup-${java.time.LocalDate.now()}.json"

/** Bookmarks for other browsers are the HTML file they all import (SPEC, "Bookmark files"). */
private const val BOOKMARKS_TYPE = "text/html"

/** The name the save dialog offers, with today's date and no Profile's name: `okapi-bookmarks-2026-12-28.html`. */
private fun bookmarksFileName(): String = "okapi-bookmarks-${java.time.LocalDate.now()}.html"

@Composable
internal fun Section(title: Int) = Section(stringResource(title))

@Composable
internal fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** What the Settings search says when it finds no row. */
@Composable
private fun NoMatch() {
    Text(
        stringResource(R.string.no_matching_settings),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // TalkBack says it as the rows go, as the find bar says its count.
        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 12.dp).testTag("settings-no-match").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Note(text: String, tag: String) {
    if (!LocalSettingsFilter.current.matches(text)) return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 12.dp).testTag(tag),
    )
}

/** One of several choices. The whole row is the target, and the radio button follows the text. */
@Composable
private fun Choice(label: String, selected: Boolean, tag: String, onChoose: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onChoose)
            .padding(horizontal = PANEL_TEXT_INSET)
            .testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        RadioButton(selected = selected, onClick = null)
    }
}

/**
 * A row that leads to more settings, with what they are for underneath, and at its end what is
 * set there now and an arrow. The arrow ends on the same line as the switches.
 */
@Composable
internal fun Link(title: Int, explanation: String, value: String, tag: String, keywords: List<String> = emptyList(), onClick: () -> Unit) {
    // [keywords]: what the screen behind the row holds, which the search finds it by too.
    if (!LocalSettingsFilter.current.matches(stringResource(title), explanation, value, *keywords.toTypedArray())) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp)
            .testTag(tag),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/**
 * Text size for every page (SPEC, "Text size"): a slider in steps of 10%, from 50% to 200%, with
 * a sample line in that size.
 */
@Composable
private fun TextSize(zoom: Int, onChange: (Int) -> Unit) {
    val steps = (Settings.MAX_TEXT_ZOOM - Settings.MIN_TEXT_ZOOM) / Settings.TEXT_ZOOM_STEP
    Column(Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("setting-text-size")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.text_size), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.percent, zoom), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = zoom.toFloat(),
            onValueChange = { onChange((it / Settings.TEXT_ZOOM_STEP).roundToInt() * Settings.TEXT_ZOOM_STEP) },
            valueRange = Settings.MIN_TEXT_ZOOM.toFloat()..Settings.MAX_TEXT_ZOOM.toFloat(),
            steps = steps - 1,
            modifier = Modifier.testTag("text-size-slider"),
        )
        Text(
            stringResource(R.string.text_size_sample),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize * (zoom / 100f)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Asks what to clear from the Active Profile (SPEC, "Clear browsing data"): how far back, then a
 * checkbox each, history and cached files checked at first. The time applies to history,
 * recently closed Tabs and the list of downloads only, and the dialog says so once something
 * else is checked. Checking
 * cookies says that every Account in the Profile will be signed out.
 */
@Composable
private fun ClearBrowsingDataDialog(profileName: String, onClear: (Set<BrowsingData>, HistoryRange) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(setOf(BrowsingData.History, BrowsingData.Cache)) }
    var range by remember { mutableStateOf(HistoryRange.Everything) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("clear-data-dialog"),
        title = { Text(stringResource(R.string.clear_browsing_data_title, profileName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HistoryRangeChoice(range) { range = it }
                Text(stringResource(R.string.clear_browsing_data_body), modifier = Modifier.padding(vertical = 8.dp))
                BrowsingData.entries.forEach { data ->
                    val label = when (data) {
                        BrowsingData.History -> R.string.data_history
                        BrowsingData.Cookies -> R.string.data_cookies
                        BrowsingData.Cache -> R.string.data_cache
                        BrowsingData.SiteSettings -> R.string.data_site_settings
                        BrowsingData.ClosedTabs -> R.string.data_closed_tabs
                        BrowsingData.SiteIcons -> R.string.data_site_icons
                        BrowsingData.Downloads -> R.string.data_downloads
                        BrowsingData.SavedPages -> R.string.data_saved_pages
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .leftOutOfAutofill().toggleable(value = data in chosen, role = Role.Checkbox) { on -> chosen = if (on) chosen + data else chosen - data }
                            .testTag("clear-${data.name}"),
                    ) {
                        Checkbox(checked = data in chosen, onCheckedChange = null)
                        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                // The engine clears cookies, its cache, permissions and icons only from all time.
                if (range != HistoryRange.Everything && (chosen - BrowsingData.History - BrowsingData.ClosedTabs - BrowsingData.Downloads).isNotEmpty()) {
                    Text(
                        stringResource(R.string.clear_range_note),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp).testTag("clear-range-note"),
                    )
                }
                // The open pages load again, so no visited link keeps its color (SPEC, "Clear browsing data").
                if (BrowsingData.History in chosen) {
                    Text(
                        stringResource(R.string.clear_history_pages_note),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp).testTag("clear-history-pages-note"),
                    )
                }
                // The engine can clear its cache only for every Profile at once (SPEC, "Clear browsing data").
                if (BrowsingData.Cache in chosen) {
                    Text(
                        stringResource(R.string.clear_cache_note),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp).testTag("clear-cache-note"),
                    )
                }
                if (BrowsingData.Cookies in chosen) {
                    Text(
                        stringResource(R.string.clear_cookies_warning, profileName),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp).testTag("clear-cookies-warning"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onClear(chosen, range) }, enabled = chosen.isNotEmpty(), modifier = Modifier.testTag("confirm-clear-data")) {
                Text(stringResource(R.string.clear))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** An on/off setting with what it means underneath. The whole row is the target. */
@Composable
internal fun Toggle(title: Int, explanation: String, checked: Boolean, tag: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    if (!LocalSettingsFilter.current.matches(stringResource(title), explanation)) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .leftOutOfAutofill().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp)
            .testTag(tag),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
