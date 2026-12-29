package app.jrny.browser.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import app.jrny.browser.library.ReadingEntity
import app.jrny.browser.library.SearchText

/**
 * One change a sync makes to a Profile here, named by the Profile's stable id (ADR 0014). Each
 * thing is found by what names it: a Folder by its path ignoring case (ADR 0021), a bookmark or a
 * page on the reading list by its address, a visit by its address and time. Values are already checked.
 */
sealed interface SyncChange {
    val profile: String

    data class Look(override val profile: String, val name: String, val color: String, val icon: String, val tint: String) : SyncChange

    /** [color] is the name of a Profile color, or null for none. [parents] names the Folders it is in, top level first. */
    data class Folder(override val profile: String, val name: String, val position: Long, val color: String? = null, val parents: List<String> = emptyList()) : SyncChange

    data class FolderGone(override val profile: String, val name: String, val parents: List<String> = emptyList()) : SyncChange

    /** [folder] is its Folder's name, or null at the top level, and [parents] the names of the Folders that one is in. */
    data class Bookmark(
        override val profile: String,
        val url: String,
        val title: String,
        val createdAt: Long,
        val folder: String?,
        val position: Long,
        val parents: List<String> = emptyList(),
    ) : SyncChange

    data class BookmarkGone(override val profile: String, val url: String) : SyncChange

    data class Reading(override val profile: String, val url: String, val title: String, val addedAt: Long, val readAt: Long?) : SyncChange

    data class ReadingGone(override val profile: String, val url: String) : SyncChange

    data class Visit(override val profile: String, val url: String, val title: String, val visitedAt: Long) : SyncChange

    data class VisitGone(override val profile: String, val url: String, val visitedAt: Long) : SyncChange

    /** A site's setting, its zoom with [level] (SPEC, "Site permissions and Site settings"). */
    data class SiteSetting(override val profile: String, val origin: String, val setting: String, val enabled: Boolean, val level: Int?) : SyncChange

    data class SiteSettingGone(override val profile: String, val origin: String, val setting: String) : SyncChange

    /** A Site Rule that sends links for [pattern] to the Profile. */
    data class SiteRule(override val profile: String, val pattern: String, val createdAt: Long) : SyncChange

    data class SiteRuleGone(override val profile: String, val pattern: String) : SyncChange
}

/** A live Profile's database id, its stable id, and whether it has a lock. */
data class SyncedProfile(val id: Long, val syncId: String, val locked: Boolean, val clearOnClose: Boolean = false)

/** Writes what a sync brings from other devices, in one transaction (ADR 0014). */
@Dao
abstract class SyncDao(private val database: RoomDatabase) {

    private val jrny: JrnyDatabase get() = database as JrnyDatabase

    @Query("SELECT id, syncId, locked, clearOnClose FROM profiles WHERE pendingDeletion = 0 ORDER BY position, id")
    abstract suspend fun profiles(): List<SyncedProfile>

    @Query("UPDATE profiles SET syncId = :to WHERE syncId = :from AND pendingDeletion = 0")
    protected abstract suspend fun rename(from: String, to: String)

    @Query("SELECT id FROM profiles WHERE syncId = :syncId AND pendingDeletion = 0 LIMIT 1")
    protected abstract suspend fun profileOf(syncId: String): Long?

    @Insert
    protected abstract suspend fun insertProfile(profile: ProfileEntity): Long

    @Query("SELECT locked FROM profiles WHERE id = :id")
    protected abstract suspend fun isLocked(id: Long): Boolean

    @Query("UPDATE profiles SET name = :name, color = :color, icon = :icon, tint = :tint WHERE id = :id")
    protected abstract suspend fun setLook(id: Long, name: String, color: String, icon: String, tint: String)

    /** The first of [parentId]'s Folders named [name], ignoring case, or of the top level's with null. */
    @Query("SELECT id FROM folders WHERE profileId = :profileId AND parentId IS :parentId AND name = :name COLLATE NOCASE ORDER BY id LIMIT 1")
    protected abstract suspend fun folderIn(profileId: Long, parentId: Long?, name: String): Long?

    @Query("SELECT EXISTS(SELECT 1 FROM folders WHERE parentId = :id)")
    protected abstract suspend fun holdsFolders(id: Long): Boolean

    /** The Folder at [path], names from the top level down, or null. */
    private suspend fun folderAt(profileId: Long, path: List<String>): Long? {
        var at: Long? = null
        for (name in path) at = folderIn(profileId, at, name) ?: return null
        return at
    }

    @Insert
    protected abstract suspend fun insertFolder(folder: FolderEntity): Long

    @Query("UPDATE folders SET name = :name, position = :position, color = :color WHERE id = :id")
    protected abstract suspend fun setFolder(id: Long, name: String, position: Long, color: String?)


    @Query("SELECT id FROM bookmarks WHERE profileId = :profileId AND url = :url")
    protected abstract suspend fun bookmarkOf(profileId: Long, url: String): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Query("UPDATE bookmarks SET title = :title, createdAt = :createdAt, folderId = :folderId, position = :position WHERE id = :id")
    protected abstract suspend fun setBookmark(id: Long, title: String, createdAt: Long, folderId: Long?, position: Long)

    @Query("UPDATE tabs SET bookmarkId = NULL WHERE bookmarkId = :bookmarkId")
    protected abstract suspend fun unpinTabs(bookmarkId: Long)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    protected abstract suspend fun deleteBookmark(id: Long)

    @Query("SELECT id FROM reading_list WHERE profileId = :profileId AND url = :url")
    protected abstract suspend fun readingOf(profileId: Long, url: String): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertReading(item: ReadingEntity): Long

    @Query("UPDATE reading_list SET title = :title, addedAt = :addedAt, readAt = :readAt WHERE id = :id")
    protected abstract suspend fun setReading(id: Long, title: String, addedAt: Long, readAt: Long?)

    @Query("DELETE FROM reading_list WHERE profileId = :profileId AND url = :url")
    protected abstract suspend fun deleteReading(profileId: Long, url: String)

    @Query("SELECT EXISTS(SELECT 1 FROM history WHERE profileId = :profileId AND url = :url AND visitedAt = :visitedAt)")
    protected abstract suspend fun hasVisit(profileId: Long, url: String, visitedAt: Long): Boolean

    @Insert
    protected abstract suspend fun insertVisit(visit: HistoryEntity): Long

    @Query("UPDATE history SET title = :title, search = :search WHERE profileId = :profileId AND url = :url AND visitedAt = :visitedAt")
    protected abstract suspend fun setVisitTitle(profileId: Long, url: String, visitedAt: Long, title: String, search: String)

    @Query("DELETE FROM history WHERE profileId = :profileId AND url = :url AND visitedAt = :visitedAt")
    protected abstract suspend fun deleteVisit(profileId: Long, url: String, visitedAt: Long)

    @androidx.room.Upsert
    protected abstract suspend fun upsertSiteSetting(row: SiteSettingEntity)

    @Query("DELETE FROM site_settings WHERE profileId = :profileId AND origin = :origin AND setting = :setting")
    protected abstract suspend fun deleteSiteSetting(profileId: Long, origin: String, setting: String)

    /** The Profile the rule for [pattern] sends links to, with whether it has a lock, or null for none. */
    @Query("SELECT p.id, p.syncId, p.locked, p.clearOnClose FROM site_rules r JOIN profiles p ON p.id = r.profileId WHERE r.pattern = :pattern LIMIT 1")
    protected abstract suspend fun ruleOwner(pattern: String): SyncedProfile?

    @Insert
    protected abstract suspend fun insertRule(rule: SiteRuleEntity): Long

    @Query("DELETE FROM site_rules WHERE pattern = :pattern")
    protected abstract suspend fun deleteRule(pattern: String)

    @Query("DELETE FROM site_rules WHERE pattern = :pattern AND profileId = :profileId")
    protected abstract suspend fun deleteRuleOf(profileId: Long, pattern: String)

    /**
     * Gives this device's Profiles in [renames] their new stable ids, then makes [changes]. A
     * Profile's look that names no Profile here adds it, at the end of the list and not active. A
     * Profile with a lock is left as it is, in case its lock was turned on while the sync ran.
     * A Profile that got visits keeps those within [keepVisits].
     */
    @Transaction
    open suspend fun apply(renames: Map<String, String>, changes: List<SyncChange>, now: Long, keepVisits: HistoryBound) {
        renames.forEach { (from, to) -> rename(from, to) }
        val ids = mutableMapOf<String, Long?>()
        suspend fun profile(syncId: String): Long? = ids.getOrPut(syncId) { profileOf(syncId)?.takeUnless { isLocked(it) } }
        val visited = mutableSetOf<Long>()
        changes.sortedWith(compareBy({ ORDER.indexOf(it::class) }, ::depthOrder)).forEach { change ->
            if (change is SyncChange.Look) {
                val id = profile(change.profile)
                if (id != null) {
                    setLook(id, change.name, change.color, change.icon, change.tint)
                } else if (profileOf(change.profile) == null) {
                    val position = jrny.profiles().nextPosition()
                    ids[change.profile] = insertProfile(
                        ProfileEntity(name = change.name, color = change.color, icon = change.icon, tint = change.tint, position = position, syncId = change.profile),
                    )
                }
                return@forEach
            }
            val id = profile(change.profile) ?: return@forEach
            when (change) {
                is SyncChange.Look -> Unit
                is SyncChange.Folder -> {
                    // A parent another device deleted meanwhile comes back, empty, so the Folder keeps its path (ADR 0021).
                    var parent: Long? = null
                    for (name in change.parents) {
                        parent = folderIn(id, parent, name)
                            ?: insertFolder(FolderEntity(profileId = id, name = name, position = change.position, createdAt = now, parentId = parent))
                    }
                    folderIn(id, parent, change.name)?.let { setFolder(it, change.name, change.position, change.color) }
                        ?: insertFolder(FolderEntity(profileId = id, name = change.name, position = change.position, createdAt = now, color = change.color, parentId = parent))
                }
                // As a person deletes one: what it held goes to its parent. A Folder that still holds
                // Folders after the deepest went first is the parent of one another device kept or
                // moved in meanwhile: it stays, and the next sync writes it again, so every device
                // keeps that Folder's path (ADR 0021).
                is SyncChange.FolderGone -> folderAt(id, change.parents + change.name)?.takeUnless { holdsFolders(it) }?.let { jrny.bookmarks().deleteFolder(it) }
                is SyncChange.Bookmark -> {
                    val folder = change.folder?.let { folderAt(id, change.parents + it) }
                    bookmarkOf(id, change.url)?.let { setBookmark(it, change.title, change.createdAt, folder, change.position) }
                        ?: insertBookmark(BookmarkEntity(profileId = id, url = change.url, title = change.title, createdAt = change.createdAt, folderId = folder, position = change.position))
                }
                is SyncChange.BookmarkGone -> bookmarkOf(id, change.url)?.let { bookmark ->
                    unpinTabs(bookmark)
                    deleteBookmark(bookmark)
                }
                is SyncChange.Reading -> readingOf(id, change.url)?.let { setReading(it, change.title, change.addedAt, change.readAt) }
                    ?: insertReading(ReadingEntity(profileId = id, url = change.url, title = change.title, addedAt = change.addedAt, readAt = change.readAt))
                is SyncChange.ReadingGone -> deleteReading(id, change.url)
                is SyncChange.Visit -> if (hasVisit(id, change.url, change.visitedAt)) {
                    setVisitTitle(id, change.url, change.visitedAt, change.title, SearchText.ofVisit(change.url, change.title))
                } else {
                    insertVisit(HistoryEntity(profileId = id, url = change.url, title = change.title, visitedAt = change.visitedAt))
                    visited += id
                }
                is SyncChange.VisitGone -> deleteVisit(id, change.url, change.visitedAt)
                is SyncChange.SiteSetting -> upsertSiteSetting(SiteSettingEntity(id, change.origin, change.setting, change.enabled, change.level))
                is SyncChange.SiteSettingGone -> deleteSiteSetting(id, change.origin, change.setting)
                // One rule per pattern: a rule of a Profile that takes no part, one with a lock, stays.
                is SyncChange.SiteRule -> ruleOwner(change.pattern).let { owner ->
                    if (owner == null || (owner.id != id && !owner.locked && !owner.clearOnClose)) {
                        deleteRule(change.pattern)
                        insertRule(SiteRuleEntity(pattern = change.pattern, profileId = id, createdAt = change.createdAt))
                    }
                }
                is SyncChange.SiteRuleGone -> deleteRuleOf(id, change.pattern)
            }
        }
        visited.forEach { jrny.history().trim(it, keepVisits) }
    }

    private companion object {
        /**
         * Among Folders, a parent comes before the Folders it holds, and goes after them, so a Folder
         * that goes is still found by its path.
         */
        fun depthOrder(change: SyncChange): Int = when (change) {
            is SyncChange.Folder -> change.parents.size
            is SyncChange.FolderGone -> -change.parents.size
            else -> 0
        }

        /** Profiles first, then Folders, so a bookmark finds its Folder, and a Folder goes only once its bookmarks have moved. */
        val ORDER = listOf(
            SyncChange.Look::class, SyncChange.Folder::class, SyncChange.Bookmark::class, SyncChange.BookmarkGone::class,
            SyncChange.FolderGone::class, SyncChange.Reading::class, SyncChange.ReadingGone::class, SyncChange.Visit::class, SyncChange.VisitGone::class,
            SyncChange.SiteSetting::class, SyncChange.SiteSettingGone::class, SyncChange.SiteRuleGone::class, SyncChange.SiteRule::class,
        )
    }
}
