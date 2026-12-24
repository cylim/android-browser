package app.jrny.browser.backup

import app.jrny.browser.address.WebAddress
import app.jrny.browser.data.BackupDao
import app.jrny.browser.data.BookmarkEntity
import app.jrny.browser.data.FolderEntity
import app.jrny.browser.data.HistoryEntity
import app.jrny.browser.data.ProfileEntity
import app.jrny.browser.data.ProfileRows
import app.jrny.browser.data.SiteRuleEntity
import app.jrny.browser.data.SiteSettingEntity
import app.jrny.browser.data.TabEntity
import app.jrny.browser.library.FolderName
import app.jrny.browser.library.HistoryRepository
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileEmoji
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileName
import app.jrny.browser.profile.ProfileRepository
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.rules.LinkWrapper
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.library.ReadingEntity
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.site.SiteSettingsRepository
import app.jrny.browser.tab.Zoom

/** What importing a backup does with what is already here (SPEC, "Backup"). */
enum class ImportMode {
    /** Adds what is missing. Nothing here is changed or removed. */
    Merge,

    /** Deletes every Profile here and puts the backup's in their place, with its settings. */
    Replace,
}

/** What an import took away: the Profiles it replaced, whose web data must go, and their shortcuts. */
data class Restored(val replaced: List<ProfileId>, val shortcuts: List<String>)

/**
 * Makes a [Backup] of what the app keeps, and brings one back (SPEC, "Backup"). Everything read
 * from a backup is checked as if a person had typed it: what Okapi wouldn't have stored itself,
 * such as an address that isn't a web address, is left out.
 */
class Backups(
    private val dao: BackupDao,
    private val settings: SettingsRepository,
    private val linkWrappers: LinkWrapperRepository,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Whether the extension with this id can be limited to some Profiles: not one installed with
     * the cookies permission (ADR 0009). A backup made by hand is held to that too.
     */
    private val canLimit: (String) -> Boolean = { true },
) {

    /** Every live Profile, with its history unless [history] is false, and the settings. */
    suspend fun snapshot(history: Boolean = true): Backup {
        val rows = dao.snapshot().let { rows -> if (history) rows else rows.map { it.copy(history = emptyList()) } }
        val active = rows.maxByOrNull { it.profile.activation }?.profile?.id
        val places = rows.mapIndexed { index, it -> it.profile.id to index }.toMap()
        return Backup(
            createdAt = now(),
            settings = settings.settings.value.toBackup(),
            profiles = rows.map { it.toBackup(active) },
            linkWrappers = linkWrappers.list.value.takeUnless { it.isDefault }?.let { list ->
                BackupLinkWrappers(list.own.map { BackupLinkWrapper(it.pattern.text, it.parameters) }, list.removed.map { it.text })
            },
            extensionLimits = dao.extensionLimits().map { (extension, profiles) -> BackupExtensionLimit(extension, profiles.mapNotNull(places::get)) },
        )
    }

    /**
     * Brings [backup] back as [mode] says. A site the backup allows the camera, the microphone or
     * location keeps that only with [allows]; its blocks and Desktop site choices always come in,
     * so a shared file can't give a site a permission the person didn't see (SPEC, "Backup").
     */
    suspend fun restore(backup: Backup, mode: ImportMode, allows: Boolean): Restored {
        val incoming = backup.profiles.withOneActive().map { it.toRows(allows) }
        val limits = backup.extensionLimits
            .filter { it.extension.isNotBlank() && it.extension.length <= MAX_EXTENSION_ID && canLimit(it.extension) }
            .associate { limit -> limit.extension to limit.profiles.filter { it in backup.profiles.indices } }
        val outcome = dao.restore(incoming, replace = mode == ImportMode.Replace, keepVisits = HistoryRepository.MAX_VISITS, extensionLimits = limits)
        // As a Site Rule's pattern, each wrapper is checked as if a person had typed it.
        val changes = backup.linkWrappers
        val own = changes?.own.orEmpty().mapNotNull { LinkWrapper.of(it.pattern, it.parameters) }
        val removed = changes?.removed.orEmpty().mapNotNull(SitePattern::parse)
        if (mode == ImportMode.Replace) {
            val restored = backup.settings.toSettings()
            // What a backup doesn't carry stays as it is here, such as the Private Tabs' lock (SPEC, "Locks").
            settings.update { restored.copy(lockPrivateTabs = it.lockPrivateTabs, inactiveTabs = it.inactiveTabs) }
            linkWrappers.update { LinkWrapperRepository.restore(it.useDefault(), own, removed) }
        } else if (changes != null) {
            // Like Site Rules: what is missing here is added, and nothing here is changed or removed.
            linkWrappers.update { it.merge(LinkWrapperRepository.restore(it.useDefault(), own, removed)) }
        }
        return Restored(outcome.replaced.map { ProfileId(it.toString()) }, outcome.shortcuts)
    }

    /**
     * [profile], from another device's sync file, as Okapi would store it (ADR 0014): what it
     * wouldn't store is left out, as an import leaves it. Null without a stable id.
     */
    fun clean(profile: BackupProfile): BackupProfile? {
        val id = profile.id?.takeIf(::isSyncId) ?: return null
        return profile.copy(id = id).toRows(allows = false).toBackup(active = null).copy(id = id)
    }

    private fun ProfileRows.toBackup(active: Long?): BackupProfile {
        val stored = profile.icon
        val emoji = stored.takeIf { it.startsWith(ProfileRepository.EMOJI) }?.removePrefix(ProfileRepository.EMOJI)
        val folderIndex = folders.mapIndexed { index, folder -> folder.id to index }.toMap()
        val bookmarkUrl = bookmarks.associate { it.id to it.url }
        val selected = tabs.maxByOrNull { it.lastUsed }?.id
        return BackupProfile(
            name = profile.name,
            color = profile.color,
            icon = if (emoji != null) ProfileIcon.Person.name else stored,
            emoji = emoji,
            tint = profile.tint,
            active = profile.id == active,
            push = profile.push,
            folders = folders.map { BackupFolder(it.name, it.position, it.collapsed, it.createdAt) },
            bookmarks = bookmarks.map { BackupBookmark(it.url, it.title, it.createdAt, it.folderId?.let(folderIndex::get), it.position) },
            history = history.map { BackupVisit(it.url, it.title, it.visitedAt) },
            tabs = tabs.map {
                BackupTab(it.url, it.title, it.scrollY, selected = it.id == selected, pinned = it.bookmarkId?.let(bookmarkUrl::get), folder = it.folderId?.let(folderIndex::get))
            },
            siteRules = siteRules.map { BackupSiteRule(it.pattern, it.createdAt) },
            siteSettings = siteSettings.map { BackupSiteSetting(it.origin, it.setting, it.enabled, it.level) },
            readingList = readingList.map { BackupReading(it.url, it.title, it.addedAt, it.readAt) },
            id = profile.syncId,
        )
    }

    /** At most one Profile is active; with none, the first is. */
    private fun List<BackupProfile>.withOneActive(): List<BackupProfile> {
        val active = indexOfFirst { it.active }.takeIf { it >= 0 } ?: 0
        return mapIndexed { index, profile -> profile.copy(active = index == active) }
    }

    /** The backup's Profile as rows to restore, with ids local to the backup (see [ProfileRows]). */
    private fun BackupProfile.toRows(allows: Boolean): ProfileRows {
        val emoji = emoji?.let(ProfileEmoji::clean)
        val icon = if (emoji != null) ProfileRepository.EMOJI + emoji else enumName<ProfileIcon>(icon) ?: ProfileIcon.Person.name
        val profile = ProfileEntity(
            name = ProfileName.clean(name) ?: ProfileName.clean(name.trim().take(ProfileName.MAX_LENGTH)) ?: FALLBACK_NAME,
            color = enumName<ProfileColor>(color) ?: ProfileColor.Blue.name,
            icon = icon,
            tint = enumName<ProfileTint>(tint) ?: ProfileTint.Medium.name,
            activation = if (active) 1 else 0,
            push = push,
            syncId = id?.takeIf(::isSyncId) ?: app.jrny.browser.data.newSyncId(),
        )
        // Local ids start at 1: 0 would read as "none".
        val folders = folders.mapIndexed { index, folder ->
            FolderEntity(
                id = index + 1L,
                profileId = 0,
                name = FolderName.clean(folder.name) ?: FolderName.clean(folder.name.trim().take(FolderName.MAX_LENGTH)) ?: FALLBACK_FOLDER,
                position = folder.position,
                collapsed = folder.collapsed,
                createdAt = folder.createdAt,
            )
        }
        val bookmarks = bookmarks.filter { isWeb(it.url) }.distinctBy { it.url }.mapIndexed { index, bookmark ->
            BookmarkEntity(
                id = index + 1L,
                profileId = 0,
                url = bookmark.url,
                title = bookmark.title.take(MAX_TITLE),
                createdAt = bookmark.createdAt,
                folderId = bookmark.folder?.takeIf { it in folders.indices }?.let { it + 1L },
                position = bookmark.position,
            )
        }
        val bookmarkIds = bookmarks.associate { it.url to it.id }
        val history = history.filter { isWeb(it.url) }
            .sortedBy { it.visitedAt }
            .takeLast(HistoryRepository.MAX_VISITS)
            .map { HistoryEntity(profileId = 0, url = it.url, title = it.title.take(MAX_TITLE), visitedAt = it.visitedAt) }
        val tabs = tabs.filter { it.url == null || isWeb(it.url) }.let { kept ->
            val selected = kept.indexOfFirst { it.selected }
            kept.mapIndexed { index, tab ->
                TabEntity(
                    profileId = 0,
                    url = tab.url,
                    title = tab.title.take(MAX_TITLE),
                    scrollY = tab.scrollY.coerceAtLeast(0),
                    lastUsed = if (index == selected) 1 else 0,
                    bookmarkId = tab.pinned?.let(bookmarkIds::get),
                    folderId = tab.folder?.takeIf { it in folders.indices }?.let { it + 1L },
                )
            }
        }
        val siteRules = siteRules.mapNotNull { rule ->
            SitePattern.parse(rule.pattern)?.let { SiteRuleEntity(pattern = it.text, profileId = 0, createdAt = rule.createdAt) }
        }.distinctBy { it.pattern }
        val siteSettings = siteSettings.filter { allows || !it.isAllow }.mapNotNull { row ->
            val origin = SiteOrigin.of(row.origin) ?: return@mapNotNull null
            if (row.setting == SiteSettingsRepository.ZOOM) {
                val level = row.level?.takeIf { Zoom.isLevel(it) && it != Zoom.DEFAULT } ?: return@mapNotNull null
                return@mapNotNull SiteSettingEntity(profileId = 0, origin = origin.text, setting = row.setting, enabled = true, level = level)
            }
            val setting = SiteSetting.fromKey(row.setting) ?: return@mapNotNull null
            SiteSettingEntity(profileId = 0, origin = origin.text, setting = setting.key, enabled = row.enabled)
        }.distinctBy { it.origin to it.setting }
        val readingList = readingList.filter { isWeb(it.url) }.distinctBy { it.url }.map {
            ReadingEntity(profileId = 0, url = it.url, title = it.title.take(MAX_TITLE), addedAt = it.addedAt, readAt = it.readAt)
        }
        return ProfileRows(profile, folders, bookmarks, history, tabs, siteRules, siteSettings, readingList)
    }

    /** A Profile's stable id as Okapi makes them, or one like it: letters, digits, `-` and `_`. */
    private fun isSyncId(id: String): Boolean = id.length in 1..MAX_SYNC_ID && id.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' }

    private fun isWeb(url: String): Boolean = url.length <= MAX_URL && WebAddress.isWebAddress(url)

    private inline fun <reified T : Enum<T>> enumName(name: String): String? = enumValues<T>().firstOrNull { it.name == name }?.name

    private fun Settings.toBackup() = BackupSettings(
        searchEngine = searchEngine.key,
        suggestions = suggestions,
        safeBrowsing = safeBrowsing,
        theme = theme.name,
        compactTabs = compactTabs,
        tabGrid = tabGrid,
        addressBarTop = addressBarTop,
        textFollowsDevice = textFollowsDevice,
        textZoom = textZoom,
        darkenPages = darkenPages,
        pullToRefresh = pullToRefresh,
        httpsOnly = httpsOnly,
        globalPrivacyControl = globalPrivacyControl,
        dnsProvider = secureDns.provider.name,
        dnsCustomAddress = secureDns.customAddress,
        dnsStrict = secureDns.strict,
    )

    private companion object {
        /** Longer addresses and titles than any page gives aren't kept. */
        const val MAX_URL = 64 * 1024
        const val MAX_TITLE = 1_000

        /** Longer than any extension's id. */
        const val MAX_EXTENSION_ID = 256
        const val MAX_SYNC_ID = 64
        const val FALLBACK_NAME = "Profile"
        const val FALLBACK_FOLDER = "Folder"
    }
}
