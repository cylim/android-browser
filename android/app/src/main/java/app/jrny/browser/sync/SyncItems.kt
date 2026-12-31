package app.jrny.browser.sync

import app.jrny.browser.backup.BackupBookmark
import app.jrny.browser.backup.BackupFolder
import app.jrny.browser.backup.BackupProfile
import app.jrny.browser.backup.BackupReading
import app.jrny.browser.backup.BackupSiteRule
import app.jrny.browser.backup.BackupSiteSetting
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.site.SiteSettingsRepository
import app.jrny.browser.tab.Zoom
import app.jrny.browser.backup.BackupVisit
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.data.SyncChange
import app.jrny.browser.library.FolderName
import app.jrny.browser.library.FolderTree
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64

/**
 * A backup's Profile as the things sync merges one by one, and back (ADR 0014). Each thing's key is
 * its kind's letter and a hash of what names it: a Folder's path ignoring case (ADR 0021), a
 * bookmark's or a reading list page's address, a visit's address and time. Its value is its fields
 * as JSON, the same for the same fields on every device.
 */
object SyncItems {
    const val FOLDER = 'f'
    const val BOOKMARK = 'b'
    const val READING = 'r'

    /** A Site setting of one site: synced only when the person includes Site settings. */
    const val SITE = 's'

    /** A Site Rule that sends links to the Profile: synced only when the person includes Site Rules. */
    const val RULE = 'l'

    /**
     * The kinds this version knows. A thing of another kind, from a later version, is left alone:
     * not taken, and never deleted for missing here.
     */
    val KINDS = setOf(SyncKey.LOOK[0], FOLDER, BOOKMARK, READING, SyncMerge.VISIT, SITE, RULE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** The Profile's name and look. */
    @Serializable
    data class Look(val name: String, val color: String, val icon: String, val emoji: String? = null, val tint: String = "Medium")

    /**
     * A Folder, with the name of its color, or null for none, and the names of the Folders it is in,
     * top level first, absent at the top level. Whether it is collapsed stays on each device.
     */
    @Serializable
    private data class FolderValue(val name: String, val position: Long = 0, val color: String? = null, val parents: List<String>? = null) {
        val path: List<String> get() = parents.orEmpty() + name
    }

    /** A bookmark names its Folder by its name in lower case, and the Folders that one is in by theirs, absent at the top level. */
    @Serializable
    private data class BookmarkValue(
        val url: String,
        val title: String = "",
        val createdAt: Long = 0,
        val folder: String? = null,
        val position: Long = 0,
        val parents: List<String>? = null,
    )

    /** A short hash of [text]: 16 bytes of its SHA-256, in URL-safe Base64. */
    fun hash(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).copyOf(16))

    private fun key(profile: String, kind: Char, name: String) = SyncKey(profile, kind + hash(name))

    /**
     * The things of [profile], which must have its id; with its visits only when [history], its
     * Site settings only when [sites] and its Site Rules only when [rules].
     */
    fun of(profile: BackupProfile, history: Boolean, sites: Boolean = false, rules: Boolean = false): Map<SyncKey, String> {
        val id = checkNotNull(profile.id) { "A synced Profile has an id" }
        val items = mutableMapOf<SyncKey, String>()
        items[SyncKey(id, SyncKey.LOOK)] = json.encodeToString(Look.serializer(), Look(profile.name, profile.color, profile.icon, profile.emoji, profile.tint))
        // A file's parents are checked as a backup's are, so no file makes a cycle (ADR 0021).
        val paths = FolderTree.paths(profile.folders.map { it.name }, FolderTree.parents(profile.folders.map { it.parent }))
        profile.folders.forEachIndexed { index, folder ->
            val path = paths[index]
            items[key(id, FOLDER, FolderTree.key(path))] =
                json.encodeToString(FolderValue.serializer(), FolderValue(folder.name, folder.position, folder.color, path.dropLast(1).ifEmpty { null }))
        }
        profile.bookmarks.forEach { bookmark ->
            val path = bookmark.folder?.let(paths::getOrNull)?.map { it.lowercase() }
            items[key(id, BOOKMARK, bookmark.url)] = json.encodeToString(
                BookmarkValue.serializer(),
                BookmarkValue(bookmark.url, bookmark.title, bookmark.createdAt, path?.last(), bookmark.position, path?.dropLast(1)?.ifEmpty { null }),
            )
        }
        profile.readingList.forEach { items[key(id, READING, it.url)] = json.encodeToString(BackupReading.serializer(), it) }
        if (history) profile.history.forEach { items[key(id, SyncMerge.VISIT, "${it.url}\n${it.visitedAt}")] = json.encodeToString(BackupVisit.serializer(), it) }
        if (sites) profile.siteSettings.forEach { items[key(id, SITE, "${it.origin}\n${it.setting}")] = json.encodeToString(BackupSiteSetting.serializer(), it) }
        if (rules) profile.siteRules.forEach { items[key(id, RULE, it.pattern)] = json.encodeToString(BackupSiteRule.serializer(), it) }
        return items
    }

    /** The name in a Profile's look, or null for a value that isn't one. */
    fun nameOf(look: String): String? = decode(Look.serializer(), look)?.name

    /**
     * The Profile [id] made of [values], its things' values; null without its look. A value that
     * isn't what its kind holds is left out. Tabs stay empty. An Okapi from before Site settings
     * and Site Rules synced reads neither, so it never takes or deletes them.
     */
    fun profile(id: String, values: Collection<Pair<Char, String>>): BackupProfile? {
        val look = values.firstOrNull { it.first == SyncKey.LOOK[0] }?.let { decode(Look.serializer(), it.second) } ?: return null
        val folders = folders(values.filter { it.first == FOLDER }.mapNotNull { decode(FolderValue.serializer(), it.second) })
        val folderIndex = folders.mapIndexed { index, folder -> FolderTree.key(folder.path) to index }.toMap()
        return BackupProfile(
            id = id,
            name = look.name,
            color = look.color,
            icon = look.icon,
            emoji = look.emoji,
            tint = look.tint,
            folders = folders.map { BackupFolder(it.name, it.position, color = it.color, parent = it.parents?.let { parents -> folderIndex[FolderTree.key(parents)] }) },
            bookmarks = values.filter { it.first == BOOKMARK }.mapNotNull { decode(BookmarkValue.serializer(), it.second) }.sortedBy { it.position }
                .map { BackupBookmark(it.url, it.title, it.createdAt, it.folder?.let { folder -> folderIndex[FolderTree.key(it.parents.orEmpty() + folder)] }, it.position) },
            history = values.filter { it.first == SyncMerge.VISIT }.mapNotNull { decode(BackupVisit.serializer(), it.second) }.sortedBy { it.visitedAt },
            readingList = values.filter { it.first == READING }.mapNotNull { decode(BackupReading.serializer(), it.second) }.sortedBy { it.addedAt },
            siteSettings = values.filter { it.first == SITE }.mapNotNull { decode(BackupSiteSetting.serializer(), it.second) }.sortedWith(compareBy({ it.origin }, { it.setting })),
            siteRules = values.filter { it.first == RULE }.mapNotNull { decode(BackupSiteRule.serializer(), it.second) }.sortedBy { it.createdAt },
        )
    }

    /**
     * [values] as a file's list of Folders, each parent before the Folders it holds, one Folder to a
     * path. A Folder whose parent isn't among them keeps its path, and the parent comes back, empty,
     * named as its value names it, so every device that reads the same files makes the same one
     * (ADR 0021). A path deeper than [FolderTree.MAX_DEPTH] isn't a Folder.
     */
    private fun folders(values: List<FolderValue>): List<FolderValue> {
        val kept = values.filter { it.path.size <= FolderTree.MAX_DEPTH }.distinctBy { FolderTree.key(it.path) }
        val byPath = kept.associateByTo(LinkedHashMap()) { FolderTree.key(it.path) }
        kept.forEach { folder ->
            val path = folder.path
            for (depth in 1 until path.size) {
                byPath.getOrPut(FolderTree.key(path.take(depth))) { FolderValue(path[depth - 1], folder.position, parents = path.take(depth - 1).ifEmpty { null }) }
            }
        }
        return byPath.values.sortedWith(compareBy({ it.path.size }, { it.position }))
    }

    /**
     * The change that makes [key] hold [value], or deletes it when [value] is null: [old] is what
     * it holds here, which names what to delete. Null for a value that isn't what its kind holds.
     */
    fun change(key: SyncKey, value: String?, old: String?): SyncChange? {
        val profile = key.profile
        val text = value ?: old ?: return null
        return when (key.kind) {
            SyncKey.LOOK[0] -> if (value == null) {
                null
            } else {
                decode(Look.serializer(), value)?.let {
                    SyncChange.Look(profile, it.name, it.color, it.emoji?.let { emoji -> app.jrny.browser.profile.ProfileRepository.EMOJI + emoji } ?: it.icon, it.tint)
                }
            }
            FOLDER -> decode(FolderValue.serializer(), text)?.takeIf { folder -> folder.path.size <= FolderTree.MAX_DEPTH && folder.path.all { FolderName.clean(it) == it } }?.let {
                val parents = it.parents.orEmpty()
                if (value == null) {
                    SyncChange.FolderGone(profile, it.name, parents)
                } else {
                    SyncChange.Folder(profile, it.name, it.position, ProfileColor.named(it.color)?.name, parents)
                }
            }
            BOOKMARK -> decode(BookmarkValue.serializer(), text)?.let {
                if (value == null) {
                    SyncChange.BookmarkGone(profile, it.url)
                } else {
                    SyncChange.Bookmark(profile, it.url, it.title, it.createdAt, it.folder, it.position, it.parents.orEmpty())
                }
            }
            READING -> decode(BackupReading.serializer(), text)?.let {
                if (value == null) SyncChange.ReadingGone(profile, it.url) else SyncChange.Reading(profile, it.url, it.title, it.addedAt, it.readAt)
            }
            SyncMerge.VISIT -> decode(BackupVisit.serializer(), text)?.let {
                if (value == null) SyncChange.VisitGone(profile, it.url, it.visitedAt) else SyncChange.Visit(profile, it.url, it.title, it.visitedAt)
            }
            SITE -> siteSetting(text)?.let { if (value == null) SyncChange.SiteSettingGone(profile, it.origin, it.setting) else SyncChange.SiteSetting(profile, it.origin, it.setting, it.enabled, it.level) }
            RULE -> siteRule(text)?.let { if (value == null) SyncChange.SiteRuleGone(profile, it.pattern) else SyncChange.SiteRule(profile, it.pattern, it.createdAt) }
            else -> null
        }
    }

    /** The Site setting [value] holds, as Okapi stores one, or null for anything else. */
    fun siteSetting(value: String): BackupSiteSetting? {
        val row = decode(BackupSiteSetting.serializer(), value) ?: return null
        if (SiteOrigin.of(row.origin)?.text != row.origin) return null
        if (row.setting == SiteSettingsRepository.ZOOM) return row.takeIf { Zoom.isLevel(it.level) && it.level != Zoom.DEFAULT }?.copy(enabled = true)
        return row.takeIf { SiteSetting.fromKey(it.setting) != null }?.copy(level = null)
    }

    /** The Site Rule [value] holds, as Okapi stores one, or null for anything else. */
    fun siteRule(value: String): BackupSiteRule? = decode(BackupSiteRule.serializer(), value)?.takeIf { SitePattern.parse(it.pattern)?.text == it.pattern }

    /**
     * Whether [value] for [key], another device's, lets a site do more here than [here], what this
     * device holds: a Site Rule this device doesn't have in that Profile, or a site allowed a
     * permission, pop-ups, sound that plays by itself or its scripts. Such a change waits for the
     * person, as an import names it (SPEC, "Sync"). The same rule made at another time is no
     * change: its key holds the Profile and the pattern.
     */
    fun loosens(key: SyncKey, value: String, here: String?): Boolean = when (key.kind) {
        RULE -> here == null
        SITE -> value != here && siteSetting(value)?.let { row -> row.enabled && SiteSetting.fromKey(row.setting)?.let { it.isPermission || it in LOOSE } == true } == true
        else -> false
    }

    /** Whether deleting [here], this device's Site setting, takes a block away, which waits for the person: a block stays. */
    fun unblocks(key: SyncKey, here: String?): Boolean =
        key.kind == SITE && here != null && siteSetting(here)?.let { !it.enabled && SiteSetting.fromKey(it.setting) != null } == true

    private val LOOSE = setOf(SiteSetting.Autoplay, SiteSetting.Popups, SiteSetting.JavaScript)

    /** When the visit [value] holds was made, or null for a value that isn't a visit. */
    fun visitedAt(value: String): Long? = decode(BackupVisit.serializer(), value)?.visitedAt

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, text: String): T? =
        try {
            json.decodeFromString(serializer, text)
        } catch (_: IllegalArgumentException) {
            // kotlinx-serialization's errors, SerializationException among them, are IllegalArgumentExceptions.
            null
        }
}
