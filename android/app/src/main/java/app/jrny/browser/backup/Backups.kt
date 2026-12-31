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
import app.jrny.browser.library.FolderTree
import app.jrny.browser.library.HistoryRepository
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileEmoji
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileName
import app.jrny.browser.profile.ProfileRepository
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.rules.LinkWrapper
import app.jrny.browser.rules.LinkWrapperList
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.settings.StoredSearch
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

/**
 * What a Replace changes besides the Profiles and the app settings: by extension id, the names of
 * the backup's Profiles each limited extension works in then, an empty list for none, and the
 * Link Wrappers it brings, or null when they stay.
 */
data class ReplaceChanges(val limits: Map<String, List<String>>, val linkWrappers: LinkWrapperList?)

/**
 * The Site Rules an import adds, and the sites a Merge adds Link Wrappers for, by their pattern,
 * for the person to see before choosing (SPEC, "Backup").
 */
data class ImportAdds(val siteRules: List<AddedSiteRule>, val mergeLinkWrappers: List<String>)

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
    /** The name, in the person's language, of a Profile whose name in the backup isn't one, read when it is needed. */
    private val fallbackProfile: () -> String = { "Profile" },
    /** The name, in the person's language, of a Folder whose name in the backup isn't one. */
    private val fallbackFolder: () -> String = { "Folder" },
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
        val limits = if (mode == ImportMode.Replace) limitsAfterReplace(backup) else emptyMap()
        val outcome = dao.restore(incoming, replace = mode == ImportMode.Replace, keepVisits = HistoryRepository.MAX_VISITS, extensionLimits = limits)
        if (mode == ImportMode.Replace) {
            // What a backup doesn't carry stays as it is here, such as the Private Tabs' lock (SPEC, "Locks").
            settings.update { backup.settings.applyTo(it) }
            linkWrappers.update { wrappersAfterReplace(backup, it) }
        } else if (backup.linkWrappers != null) {
            // Like Site Rules: what is missing here is added, and nothing here is changed or removed.
            linkWrappers.update { it.merge(wrappersAfterReplace(backup, it)) }
        }
        return Restored(outcome.replaced.map { ProfileId(it.toString()) }, outcome.shortcuts)
    }

    /**
     * What a Replace with [backup] changes besides the Profiles and the app settings, for the
     * person to see before choosing it: the Profiles each limited extension works in then, by
     * name, and the Link Wrappers, or null when they stay as they are.
     */
    suspend fun replaceChanges(backup: Backup): ReplaceChanges {
        val wrappers = wrappersAfterReplace(backup, linkWrappers.list.value)
        return ReplaceChanges(
            limits = limitsAfterReplace(backup).mapValues { (_, places) -> places.map { backup.profiles[it].name } },
            linkWrappers = wrappers.takeIf { it != linkWrappers.list.value },
        )
    }

    /**
     * What importing [backup] adds that sends links somewhere: each Site Rule, with the Profile it
     * opens links in, as the import would join the Profiles, and the sites a Merge adds Link
     * Wrappers for. A pattern two of the backup's Profiles have goes to the first, as the import
     * writes it.
     */
    suspend fun importAdds(backup: Backup): ImportAdds {
        val names = dao.liveProfileNames().toMutableList()
        val here = dao.sitePatterns().toSet()
        val seen = mutableSetOf<String>()
        val rules = backup.profiles.withOneActive().map { it.toRows(allows = false) }.flatMap { rows ->
            // A Merge joins each of the backup's Profiles to one here of the same name, one to one.
            val joined = names.indexOfFirst { it.equals(rows.profile.name, ignoreCase = true) }.takeIf { it >= 0 }?.let(names::removeAt)
            rows.siteRules.filter { seen.add(it.pattern) }.map { rule ->
                AddedSiteRule(rule.pattern, joined ?: rows.profile.name, newProfile = joined == null, onMerge = rule.pattern !in here)
            }
        }
        val wrappers = linkWrappers.list.value
        val merged = wrappers.merge(wrappersAfterReplace(backup, wrappers))
        val before = wrappers.all.map { it.pattern }.toSet()
        return ImportAdds(rules, merged.all.map { it.pattern }.filter { it !in before }.map { it.text })
    }

    /**
     * The Profiles, by place in [backup], each limited extension works in after a Replace: the
     * backup's limits, and none for one limited here that the backup doesn't name. Its Profiles
     * are deleted, and a deleted Profile never widens a limit (SPEC, "Extensions").
     */
    private suspend fun limitsAfterReplace(backup: Backup): Map<String, List<Int>> {
        val named = backup.extensionLimits
            .filter { it.extension.isNotBlank() && it.extension.length <= MAX_EXTENSION_ID && canLimit(it.extension) }
            .associate { limit -> limit.extension to limit.profiles.filter { it in backup.profiles.indices }.distinct() }
        return dao.extensionLimits().keys.associateWith { emptyList<Int>() } + named
    }

    /** The Link Wrappers after a Replace with [backup]: the default list with the backup's changes. */
    private fun wrappersAfterReplace(backup: Backup, here: LinkWrapperList): LinkWrapperList {
        // As a Site Rule's pattern, each wrapper is checked as if a person had typed it.
        val own = backup.linkWrappers?.own.orEmpty().mapNotNull { LinkWrapper.of(it.pattern, it.parameters) }
        val removed = backup.linkWrappers?.removed.orEmpty().mapNotNull(SitePattern::parse)
        return LinkWrapperRepository.restore(here.useDefault(), own, removed)
    }

    /**
     * [profile], from another device's sync file, as Okapi would store it (ADR 0014): what it
     * wouldn't store is left out, as an import leaves it. Null without a stable id. A site's
     * allowed permissions stay: sync holds them for the person to add (SPEC, "Sync").
     */
    fun clean(profile: BackupProfile): BackupProfile? {
        val id = profile.id?.takeIf(::isSyncId) ?: return null
        return profile.copy(id = id).toRows(allows = true).toBackup(active = null).copy(id = id)
    }

    private fun ProfileRows.toBackup(active: Long?): BackupProfile {
        val stored = profile.icon
        val emoji = stored.takeIf { it.startsWith(ProfileRepository.EMOJI) }?.removePrefix(ProfileRepository.EMOJI)
        // Each Folder before the Folders it holds, so a parent's index comes first (ADR 0021).
        val known = folders.map { it.id }.toSet()
        val inParent = folders.groupBy { it.parentId?.takeIf(known::contains) }
        val placed = HashSet<Long>()
        fun under(parent: Long?): List<FolderEntity> = inParent[parent].orEmpty().filter { placed.add(it.id) }.flatMap { listOf(it) + under(it.id) }
        val ordered = under(null)
        val folderIndex = ordered.mapIndexed { index, folder -> folder.id to index }.toMap()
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
            clearOnClose = profile.clearOnClose,
            folders = ordered.map { BackupFolder(it.name, it.position, it.collapsed, it.createdAt, it.color, it.parentId?.let(folderIndex::get)) },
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
            name = ProfileName.clean(name) ?: ProfileName.clean(name.trim().take(ProfileName.MAX_LENGTH)) ?: fallbackProfile(),
            color = enumName<ProfileColor>(color) ?: ProfileColor.Blue.name,
            icon = icon,
            tint = enumName<ProfileTint>(tint) ?: ProfileTint.Medium.name,
            activation = if (active) 1 else 0,
            push = push,
            clearOnClose = clearOnClose,
            syncId = id?.takeIf(::isSyncId) ?: app.jrny.browser.data.newSyncId(),
        )
        // Local ids start at 1: 0 would read as "none". A parent comes before its child, or the Folder is at the top level.
        val parents = FolderTree.parents(folders.map { it.parent })
        val folders = folders.mapIndexed { index, folder ->
            FolderEntity(
                id = index + 1L,
                profileId = 0,
                name = FolderName.clean(folder.name) ?: FolderName.clean(folder.name.trim().take(FolderName.MAX_LENGTH)) ?: fallbackFolder(),
                position = folder.position,
                collapsed = folder.collapsed,
                createdAt = folder.createdAt,
                // Only a color this version knows; another name is no color.
                color = ProfileColor.named(folder.color)?.name,
                parentId = parents[index]?.let { it + 1L },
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
        customSearches = customSearches.map(StoredSearch::of),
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
        desktopEverywhere = desktopEverywhere,
        autoplay = autoplay.name,
        blockedPermissions = blockedPermissions.map { it.key }.sorted(),
        httpsOnly = httpsOnly,
        globalPrivacyControl = globalPrivacyControl,
        hideCookieNotices = hideCookieNotices,
        privatePasswordFill = privatePasswordFill,
        trustDeviceCertificates = trustDeviceCertificates,
        dnsProvider = secureDns.provider.name,
        dnsCustomAddress = secureDns.customAddress,
        dnsStrict = secureDns.strict,
        alwaysTranslate = alwaysTranslate.sorted(),
        websiteLanguages = websiteLanguages,
        readerFont = reader.font.name,
        readerSize = reader.size,
        readerBackground = reader.background.name,
        checkForUpdates = checkForUpdates,
        installUpdates = installUpdates,
        listenRate = listenRate,
        homepage = homepage,
    )

    private companion object {
        /** Longer addresses and titles than any page gives aren't kept. */
        const val MAX_URL = 64 * 1024
        const val MAX_TITLE = 1_000

        /** Longer than any extension's id. */
        const val MAX_EXTENSION_ID = 256
        const val MAX_SYNC_ID = 64
    }
}
