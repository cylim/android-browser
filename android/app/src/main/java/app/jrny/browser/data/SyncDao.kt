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
 * thing is found by what names it: a Folder by its name ignoring case, a bookmark or a page on the
 * reading list by its address, a visit by its address and time. Values are already checked.
 */
sealed interface SyncChange {
    val profile: String

    data class Look(override val profile: String, val name: String, val color: String, val icon: String, val tint: String) : SyncChange

    /** [color] is the name of a Profile color, or null for none. */
    data class Folder(override val profile: String, val name: String, val position: Long, val color: String? = null) : SyncChange

    data class FolderGone(override val profile: String, val name: String) : SyncChange

    /** [folder] is its Folder's name, or null at the top level. */
    data class Bookmark(override val profile: String, val url: String, val title: String, val createdAt: Long, val folder: String?, val position: Long) : SyncChange

    data class BookmarkGone(override val profile: String, val url: String) : SyncChange

    data class Reading(override val profile: String, val url: String, val title: String, val addedAt: Long, val readAt: Long?) : SyncChange

    data class ReadingGone(override val profile: String, val url: String) : SyncChange

    data class Visit(override val profile: String, val url: String, val title: String, val visitedAt: Long) : SyncChange

    data class VisitGone(override val profile: String, val url: String, val visitedAt: Long) : SyncChange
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

    @Query("SELECT id FROM folders WHERE profileId = :profileId AND name = :name COLLATE NOCASE LIMIT 1")
    protected abstract suspend fun folderOf(profileId: Long, name: String): Long?

    @Insert
    protected abstract suspend fun insertFolder(folder: FolderEntity): Long

    @Query("UPDATE folders SET name = :name, position = :position, color = :color WHERE id = :id")
    protected abstract suspend fun setFolder(id: Long, name: String, position: Long, color: String?)

    @Query("UPDATE bookmarks SET folderId = NULL WHERE folderId = :folderId")
    protected abstract suspend fun emptyFolder(folderId: Long)

    @Query("UPDATE tabs SET folderId = NULL WHERE folderId = :folderId")
    protected abstract suspend fun ungroupTabs(folderId: Long)

    @Query("DELETE FROM folders WHERE id = :id")
    protected abstract suspend fun deleteFolder(id: Long)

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

    @Query(
        "DELETE FROM history WHERE profileId = :profileId AND id NOT IN " +
            "(SELECT id FROM history WHERE profileId = :profileId ORDER BY visitedAt DESC, id DESC LIMIT :keep)",
    )
    protected abstract suspend fun trimHistory(profileId: Long, keep: Int)

    /**
     * Gives this device's Profiles in [renames] their new stable ids, then makes [changes]. A
     * Profile's look that names no Profile here adds it, at the end of the list and not active. A
     * Profile with a lock is left as it is, in case its lock was turned on while the sync ran.
     * A Profile keeps at most [keepVisits] visits, the newest.
     */
    @Transaction
    open suspend fun apply(renames: Map<String, String>, changes: List<SyncChange>, now: Long, keepVisits: Int) {
        renames.forEach { (from, to) -> rename(from, to) }
        val ids = mutableMapOf<String, Long?>()
        suspend fun profile(syncId: String): Long? = ids.getOrPut(syncId) { profileOf(syncId)?.takeUnless { isLocked(it) } }
        val visited = mutableSetOf<Long>()
        changes.sortedBy { ORDER.indexOf(it::class) }.forEach { change ->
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
                is SyncChange.Folder -> folderOf(id, change.name)?.let { setFolder(it, change.name, change.position, change.color) }
                    ?: insertFolder(FolderEntity(profileId = id, name = change.name, position = change.position, createdAt = now, color = change.color))
                is SyncChange.FolderGone -> folderOf(id, change.name)?.let { folder ->
                    emptyFolder(folder)
                    ungroupTabs(folder)
                    deleteFolder(folder)
                }
                is SyncChange.Bookmark -> {
                    val folder = change.folder?.let { folderOf(id, it) }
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
            }
        }
        visited.forEach { trimHistory(it, keepVisits) }
    }

    private companion object {
        /** Profiles first, then Folders, so a bookmark finds its Folder, and a Folder goes only once its bookmarks have moved. */
        val ORDER = listOf(
            SyncChange.Look::class, SyncChange.Folder::class, SyncChange.Bookmark::class, SyncChange.BookmarkGone::class,
            SyncChange.FolderGone::class, SyncChange.Reading::class, SyncChange.ReadingGone::class, SyncChange.Visit::class, SyncChange.VisitGone::class,
        )
    }
}
