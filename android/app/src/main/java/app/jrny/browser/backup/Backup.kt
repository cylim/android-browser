package app.jrny.browser.backup

import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.SecureDns
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.ReaderBackground
import app.jrny.browser.settings.ReaderFont
import app.jrny.browser.settings.ReaderStyle
import app.jrny.browser.settings.StoredSearch
import app.jrny.browser.settings.ThemeChoice
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import kotlinx.serialization.Serializable

/**
 * What a backup file holds (SPEC, "Backup"): the app's settings and every live Profile with its
 * look, bookmarks and Folders, history, open Tabs, Site Rules and Site settings, and the person's
 * own list of Link Wrappers. Never web data:
 * no cookies, site storage or sign-ins. Private Tabs, downloads, recently closed Tabs and Home
 * Screen Shortcuts stay on the device too.
 *
 * Read with unknown fields ignored, so a later version of the same [version] can add fields.
 */
@Serializable
data class Backup(
    val format: String = FORMAT,
    /** The file's version: 1 unless something in it needs a later one ([versioned]). */
    val version: Int = 1,
    /** When the backup was made, in milliseconds since the epoch. */
    val createdAt: Long,
    val settings: BackupSettings = BackupSettings(),
    /** In the order they were created; at most one is [BackupProfile.active]. */
    val profiles: List<BackupProfile>,
    /**
     * How the person changed the default list of Link Wrappers, or null while it is unchanged.
     * Backups made before Link Wrappers have none, and so hold the default list.
     */
    val linkWrappers: BackupLinkWrappers? = null,
    /**
     * The extensions limited to some Profiles, by id, each with the places in [profiles] of the
     * Profiles it works in (SPEC, "Extensions"). The extensions themselves aren't in a backup.
     */
    val extensionLimits: List<BackupExtensionLimit> = emptyList(),
    /** Set only in a device's sync file (ADR 0014): which device wrote it, and when each thing changed. */
    val sync: BackupSync? = null,
) {
    /**
     * This backup as it is written: at least version [NESTED_FOLDERS] once a Folder is inside another,
     * which a reader of version 1 would take for a top-level one (ADR 0021). A backup without one
     * keeps its version, so an older Okapi still reads it.
     */
    fun versioned(): Backup =
        if (profiles.any { profile -> profile.folders.any { it.parent != null } }) copy(version = maxOf(version, NESTED_FOLDERS)) else this

    companion object {
        const val FORMAT = "okapi-backup"

        /** The latest version this Okapi reads. */
        const val VERSION = 2

        /** The version that brought Folders within Folders. */
        const val NESTED_FOLDERS = 2
    }
}

/** The app's settings, by name. A value this version doesn't know falls back to the default. */
@Serializable
data class BackupSettings(
    /** A built-in engine's name, or the address of the person's own search engine, with `%s`. */
    val searchEngine: String? = null,
    /** The person's own search engines, absent from backups of versions that kept only one, in [searchEngine]. */
    val customSearches: List<StoredSearch>? = null,
    val suggestions: Boolean? = null,
    val safeBrowsing: Boolean? = null,
    val theme: String? = null,
    val compactTabs: Boolean? = null,
    val tabGrid: Boolean? = null,
    val addressBarTop: Boolean? = null,
    val textFollowsDevice: Boolean? = null,
    val textZoom: Int? = null,
    val darkenPages: Boolean? = null,
    val pullToRefresh: Boolean? = null,
    val desktopEverywhere: Boolean? = null,
    /** An `Autoplay` name, absent from backups of versions without the setting. */
    val autoplay: String? = null,
    /** The keys of `Settings.blockedPermissions`, absent from backups of versions without the setting. */
    val blockedPermissions: List<String>? = null,
    val httpsOnly: Boolean? = null,
    val globalPrivacyControl: Boolean? = null,
    /** "Hide cookie notices", absent from backups of versions without it: those leave it as it is. */
    val hideCookieNotices: Boolean? = null,
    /** "Password manager in Private Tabs", absent from backups of versions without it: off then. */
    val privatePasswordFill: Boolean? = null,
    val trustDeviceCertificates: Boolean? = null,
    /** A `DnsProvider` name. */
    val dnsProvider: String? = null,
    val dnsCustomAddress: String? = null,
    val dnsStrict: Boolean? = null,
    /** Languages translated as their pages load, absent from backups of versions without them. */
    val alwaysTranslate: List<String>? = null,
    /** The languages sites are asked for, in order, empty for the device's, absent from backups of versions without them. */
    val websiteLanguages: List<String>? = null,
    /** Reader view's `ReaderFont` and `ReaderBackground` names, and its text size in percent. */
    val readerFont: String? = null,
    val readerSize: Int? = null,
    val readerBackground: String? = null,
    /** "Check for new versions", absent from backups of versions without it. */
    val checkForUpdates: Boolean? = null,
    /** "Install new versions", absent from backups of versions without it. */
    val installUpdates: Boolean? = null,
    /** Listen's speed in percent, absent from backups of versions without Listen. */
    val listenRate: Int? = null,
    /** The address Home opens, absent while there is none and from backups of versions without it. */
    val homepage: String? = null,
) {
    /**
     * [here] with the settings a Replace takes. A value this version doesn't know is the default,
     * and what no backup carries, such as the Push distributor or the Private Tabs' lock, stays.
     */
    fun applyTo(here: Settings): Settings {
        val defaults = Settings()
        return StoredSearch.applyTo(here, searchEngine, customSearches.orEmpty()).copy(
            suggestions = suggestions ?: defaults.suggestions,
            safeBrowsing = safeBrowsing ?: defaults.safeBrowsing,
            theme = ThemeChoice.entries.firstOrNull { it.name == theme } ?: defaults.theme,
            compactTabs = compactTabs ?: defaults.compactTabs,
            tabGrid = tabGrid ?: defaults.tabGrid,
            addressBarTop = addressBarTop ?: defaults.addressBarTop,
            textFollowsDevice = textFollowsDevice ?: defaults.textFollowsDevice,
            textZoom = (textZoom ?: defaults.textZoom).coerceIn(Settings.MIN_TEXT_ZOOM, Settings.MAX_TEXT_ZOOM),
            darkenPages = darkenPages ?: defaults.darkenPages,
            pullToRefresh = pullToRefresh ?: defaults.pullToRefresh,
            desktopEverywhere = desktopEverywhere ?: defaults.desktopEverywhere,
            autoplay = app.jrny.browser.site.Autoplay.entries.firstOrNull { it.name == autoplay } ?: defaults.autoplay,
            blockedPermissions = blockedPermissions?.let { app.jrny.browser.settings.permissionsOf(it) } ?: defaults.blockedPermissions,
            httpsOnly = httpsOnly ?: defaults.httpsOnly,
            globalPrivacyControl = globalPrivacyControl ?: defaults.globalPrivacyControl,
            hideCookieNotices = hideCookieNotices ?: here.hideCookieNotices,
            privatePasswordFill = privatePasswordFill ?: defaults.privatePasswordFill,
            trustDeviceCertificates = trustDeviceCertificates ?: defaults.trustDeviceCertificates,
            secureDns = SecureDns(
                provider = DnsProvider.entries.firstOrNull { it.name == dnsProvider } ?: defaults.secureDns.provider,
                customAddress = dnsCustomAddress ?: defaults.secureDns.customAddress,
                strict = dnsStrict ?: defaults.secureDns.strict,
            ),
            alwaysTranslate = alwaysTranslate.orEmpty().filter(Settings::isLanguage).take(Settings.MAX_ALWAYS_TRANSLATE).toSet(),
            websiteLanguages = Settings.websiteLanguages(websiteLanguages.orEmpty()),
            reader = ReaderStyle(
                font = ReaderFont.entries.firstOrNull { it.name == readerFont } ?: defaults.reader.font,
                size = (readerSize ?: defaults.reader.size).coerceIn(ReaderStyle.MIN_SIZE, ReaderStyle.MAX_SIZE),
                background = ReaderBackground.entries.firstOrNull { it.name == readerBackground } ?: defaults.reader.background,
            ),
            checkForUpdates = checkForUpdates ?: defaults.checkForUpdates,
            installUpdates = installUpdates ?: defaults.installUpdates,
            listenRate = listenRate?.takeIf { it in Settings.LISTEN_RATES } ?: defaults.listenRate,
            homepage = homepage?.let(Settings::homepage),
        )
    }
}

@Serializable
data class BackupProfile(
    val name: String,
    /** A `ProfileColor` name. */
    val color: String,
    /** A `ProfileIcon` name. */
    val icon: String,
    /** Shown in the icon's place when set. */
    val emoji: String? = null,
    /** A `ProfileTint` name. */
    val tint: String = "Medium",
    /** Whether it was the Active Profile. */
    val active: Boolean = false,
    /** Whether its sites may push notifications (SPEC, "Push"). Its subscriptions stay on the device. */
    val push: Boolean = false,
    /** Whether "Clear when Okapi closes" is on (SPEC, "Clear when Okapi closes"). */
    val clearOnClose: Boolean = false,
    val folders: List<BackupFolder> = emptyList(),
    val bookmarks: List<BackupBookmark> = emptyList(),
    /** Oldest first. */
    val history: List<BackupVisit> = emptyList(),
    /** In the Tab list's order. */
    val tabs: List<BackupTab> = emptyList(),
    /** The Site Rules that send links to this Profile. */
    val siteRules: List<BackupSiteRule> = emptyList(),
    val siteSettings: List<BackupSiteSetting> = emptyList(),
    /** The reading list, oldest first (SPEC, "Reading list"). */
    val readingList: List<BackupReading> = emptyList(),
    /** Its stable id, the same on every device that syncs it (ADR 0014). Backups made before sync have none. */
    val id: String? = null,
)

/**
 * A Folder. [position] orders it among what its parent holds, or among the Profile's top-level
 * bookmarks and Folders; Folders and bookmarks share one counter, as in the database.
 */
@Serializable
data class BackupFolder(
    val name: String,
    val position: Long = 0,
    val collapsed: Boolean = false,
    val createdAt: Long = 0,
    /** The name of the Profile color it is marked with, absent for none and from backups of versions without it. */
    val color: String? = null,
    /**
     * The index in its Profile's folders of the Folder it is in, which comes before it, or absent at
     * the top level and in backups of version 1 (ADR 0021).
     */
    val parent: Int? = null,
)

/** A bookmark, at the top level, or in the Folder at index [folder] of its Profile's folders. */
@Serializable
data class BackupBookmark(val url: String, val title: String = "", val createdAt: Long = 0, val folder: Int? = null, val position: Long = 0)

/** A page on the reading list, read at [readAt] or not yet. */
@Serializable
data class BackupReading(val url: String, val title: String = "", val addedAt: Long = 0, val readAt: Long? = null)

@Serializable
data class BackupVisit(val url: String, val title: String = "", val visitedAt: Long)

/**
 * An open Tab: its address, or none for a Tab that shows the Start Page. [pinned] is the address
 * of the bookmark it is the Pinned Tab of. [selected] marks the Tab the Profile showed. [folder]
 * is the index, in its Profile's folders, of the Folder it is grouped in (SPEC, "Tabs in Folders").
 */
@Serializable
data class BackupTab(
    val url: String? = null,
    val title: String = "",
    val scrollY: Int = 0,
    val selected: Boolean = false,
    val pinned: String? = null,
    val folder: Int? = null,
)

/**
 * The person's changes to the default list of Link Wrappers: the wrappers they added or changed
 * ([own]), in their order, and the sites of the default ones they removed ([removed]). The default
 * list itself isn't in the backup, so the one of the version that reads it applies.
 */
@Serializable
data class BackupLinkWrappers(val own: List<BackupLinkWrapper> = emptyList(), val removed: List<String> = emptyList())

/** A Link Wrapper: a Site Rule's kind of pattern, and the query parameters that carry the address. */
@Serializable
data class BackupLinkWrapper(val pattern: String, val parameters: List<String>)

@Serializable
data class BackupSiteRule(val pattern: String, val createdAt: Long = 0)

/**
 * A Site setting: [setting] is a `SiteSetting` key, [enabled] allowed or blocked. A site's zoom is
 * the setting `zoom` with its percentage in [level] (SPEC, "Zoom"), which an older Okapi leaves out.
 */
@Serializable
data class BackupSiteSetting(val origin: String, val setting: String, val enabled: Boolean, val level: Int? = null)

/**
 * The most a backup holds (SPEC, "Backup"). Okapi saves no backup beyond them and refuses one
 * beyond them, so a crafted file can't fill the app with thousands of Profiles.
 */
object BackupLimits {
    const val PROFILES = 100
    const val TABS = 2_000
    const val BOOKMARKS = 10_000
    const val FOLDERS = 1_000
    const val SITE_RULES = 1_000
    const val SITE_SETTINGS = 10_000
    const val READING_LIST = 10_000
    const val LINK_WRAPPERS = 1_000
}

/** Whether this backup stays within [BackupLimits]. */
val Backup.withinLimits: Boolean
    get() = profiles.size <= BackupLimits.PROFILES &&
        profiles.all {
            it.tabs.size <= BackupLimits.TABS &&
                it.bookmarks.size <= BackupLimits.BOOKMARKS &&
                it.folders.size <= BackupLimits.FOLDERS &&
                it.siteRules.size <= BackupLimits.SITE_RULES &&
                it.siteSettings.size <= BackupLimits.SITE_SETTINGS &&
                it.readingList.size <= BackupLimits.READING_LIST
        } &&
        (linkWrappers?.let { it.own.size + it.removed.size } ?: 0) <= BackupLimits.LINK_WRAPPERS

/**
 * What a backup holds, for the person to see before importing it. [allowedSites] are the sites
 * it allows a permission without asking, such as the camera or protected content (DRM), which an import takes only when the person
 * ticks them. [settings] are the app settings a Replace takes, [extensions] and
 * [defaultLinkWrappers] what else it changes.
 */
data class BackupSummary(
    val profiles: List<String>,
    val bookmarks: Int,
    val visits: Int,
    val tabs: Int,
    val allowedSites: List<String> = emptyList(),
    val settings: Settings = Settings(),
    /** Each installed extension a Replace limits, with the backup's Profiles it works in then. */
    val extensions: List<ExtensionAfterReplace> = emptyList(),
    /** The Link Wrappers a Replace brings: true for the default list, false for a changed one, null when they stay. */
    val defaultLinkWrappers: Boolean? = null,
    /** The backup's Site Rules, each with the Profile it opens links in after the import. */
    val siteRules: List<AddedSiteRule> = emptyList(),
    /** The sites a Merge adds Link Wrappers for, by pattern. */
    val mergeLinkWrappers: List<String> = emptyList(),
    /** The sites the backup lets open pop-ups or play sound by themselves, which either way of importing brings. */
    val popupsOrSound: List<String> = emptyList(),
)

/**
 * A Site Rule of a backup: links to [pattern] open in [profile]. [newProfile] marks a Profile a
 * Merge adds rather than joins. [onMerge] is false for a pattern with a rule here, which a Merge
 * leaves as it is.
 */
data class AddedSiteRule(val pattern: String, val profile: String, val newProfile: Boolean, val onMerge: Boolean)

/**
 * An installed extension, by [name], that works only in [profiles] after a Replace, or in none.
 * [contentBlocker] marks uBlock Origin, whose limit lets ads and trackers through elsewhere.
 */
data class ExtensionAfterReplace(val name: String, val profiles: List<String>, val contentBlocker: Boolean = false)

val Backup.summary: BackupSummary
    get() = BackupSummary(
        profiles = profiles.map { it.name },
        bookmarks = profiles.sumOf { it.bookmarks.size },
        visits = profiles.sumOf { it.history.size },
        tabs = profiles.sumOf { profile -> profile.tabs.count { it.url != null } },
        allowedSites = profiles.flatMap { it.siteSettings }.filter { it.isAllow }.mapNotNull { SiteOrigin.of(it.origin)?.host }.distinct(),
        popupsOrSound = profiles.flatMap { it.siteSettings }
            .filter { it.enabled && (it.setting == SiteSetting.Popups.key || it.setting == SiteSetting.Autoplay.key) }
            .mapNotNull { SiteOrigin.of(it.origin)?.host }
            .distinct(),
        settings = settings.applyTo(Settings()),
    )

/**
 * True for a permission the site is given without asking: what an import takes only when the
 * person ticks it. Persistent storage only keeps the site's own data on the device, so it comes in
 * as a block does.
 */
val BackupSiteSetting.isAllow: Boolean get() = enabled && SiteSetting.fromKey(setting)?.let { it.isPermission && it != SiteSetting.PersistentStorage } == true

/** An extension that works only in some of the backup's Profiles: their places in its list. */
@Serializable
data class BackupExtensionLimit(val extension: String, val profiles: List<Int>)

/**
 * What makes a backup a device's sync file (ADR 0014): the device's id and the name the person
 * gave it, the stamp of each thing the file holds, and the tombstones of deleted things, by
 * [app.jrny.browser.sync.SyncKey]. A tombstone names a thing by a hash, never by its address.
 */
@Serializable
data class BackupSync(
    val device: String,
    val name: String = "",
    val stamps: Map<String, app.jrny.browser.sync.Stamp> = emptyMap(),
    val deleted: Map<String, app.jrny.browser.sync.Stamp> = emptyMap(),
    /** Tabs this device sent to another, until that device opens them. */
    val sent: List<app.jrny.browser.sync.SentTab> = emptyList(),
    /** The ids of Tabs other devices sent that this device opened, so their senders let them go. */
    val opened: List<String> = emptyList(),
    /** A hash that marks the phone the file was written on, so a new install there knows its old file (SPEC, "Sync"). */
    val machine: String = "",
)
