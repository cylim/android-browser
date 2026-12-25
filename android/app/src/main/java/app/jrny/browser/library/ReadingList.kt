package app.jrny.browser.library

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * A page a Profile saved to read later (SPEC, "Reading list"), with when it was added and, once
 * read, when. It isn't a bookmark, so it never shows as a Pinned Tab.
 */
data class ReadingItem(
    val id: Long,
    val url: String,
    val title: String,
    val addedAt: Long,
    val readAt: Long? = null,
    /** Whether Okapi keeps Reader view's copy of the page, to show when it can't load. */
    val savedCopy: Boolean = false,
    /** Whether Okapi keeps the whole page as it was shown, from "Save page" (SPEC, "Saved pages"). */
    val savedPage: Boolean = false,
) {
    val isRead: Boolean get() = readAt != null
}

/** One row per page on a Profile's reading list, at most one per address. */
@Entity(
    tableName = "reading_list",
    foreignKeys = [
        ForeignKey(entity = app.jrny.browser.data.ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId", "url", unique = true)],
)
data class ReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val url: String,
    val title: String,
    val addedAt: Long,
    val readAt: Long? = null,
)

/**
 * Reader view's copy of a page on the reading list, as [app.jrny.browser.tab.Article] JSON: the
 * text the page had when it was added, cleaned to elements that run and load nothing but images
 * (SPEC, "Reading list"). It goes with its page, and so with its Profile.
 */
@Entity(
    tableName = "reading_copies",
    foreignKeys = [
        ForeignKey(entity = ReadingEntity::class, parentColumns = ["id"], childColumns = ["readingId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class ReadingCopyEntity(
    @PrimaryKey val readingId: Long,
    val article: String,
    val savedAt: Long,
)

/** A page on the reading list, with whether its copy is kept, without the copy itself. */
data class ReadingRow(
    @androidx.room.Embedded val row: ReadingEntity,
    val savedCopy: Boolean,
)

@Dao
abstract class ReadingDao {
    /** A Profile's reading list: unread first, then read, each newest first. */
    @Query(
        "SELECT reading_list.*, EXISTS(SELECT 1 FROM reading_copies WHERE readingId = reading_list.id) AS savedCopy FROM reading_list " +
            "WHERE profileId = :profileId ORDER BY readAt IS NOT NULL, COALESCE(readAt, addedAt) DESC, id DESC",
    )
    abstract fun observe(profileId: Long): Flow<List<ReadingRow>>

    @Query("SELECT id FROM reading_list WHERE profileId = :profileId AND url = :url")
    abstract suspend fun idOf(profileId: Long, url: String): Long?

    /** Every Profile's rows, as they change: saved pages go with theirs (SPEC, "Saved pages"). */
    @Query("SELECT id FROM reading_list")
    abstract fun observeIds(): Flow<List<Long>>

    @Query("SELECT id FROM reading_list")
    abstract suspend fun allIds(): List<Long>

    @Query("SELECT id FROM reading_list WHERE profileId = :profileId")
    abstract suspend fun idsOf(profileId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertCopy(row: ReadingCopyEntity)

    /** Drops the copies of all but the [keep] newest in the Profile. */
    @Query(
        "DELETE FROM reading_copies WHERE readingId IN (SELECT readingId FROM reading_copies JOIN reading_list ON reading_list.id = readingId " +
            "WHERE profileId = :profileId ORDER BY savedAt DESC, readingId DESC LIMIT -1 OFFSET :keep)",
    )
    protected abstract suspend fun trimCopies(profileId: Long, keep: Int)

    /** Keeps [article] as the copy of the Profile's page at [url], if it is on its list, and at most [keep] copies in all. */
    @Transaction
    open suspend fun keepCopy(profileId: Long, url: String, article: String, savedAt: Long, keep: Int) {
        val id = idOf(profileId, url) ?: return
        insertCopy(ReadingCopyEntity(id, article, savedAt))
        trimCopies(profileId, keep)
    }

    @Query("SELECT article FROM reading_copies JOIN reading_list ON reading_list.id = readingId WHERE profileId = :profileId AND url = :url")
    abstract suspend fun copyOf(profileId: Long, url: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertRow(row: ReadingEntity): Long

    @Query("UPDATE reading_list SET title = :title, addedAt = :addedAt, readAt = NULL WHERE profileId = :profileId AND url = :url")
    protected abstract suspend fun renew(profileId: Long, url: String, title: String, addedAt: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean

    /** Adds [row]; a page already there comes back to the top, unread. Nothing for a deleted Profile. */
    @Transaction
    open suspend fun add(row: ReadingEntity) {
        if (!profileIsLive(row.profileId)) return
        if (insertRow(row) < 0) renew(row.profileId, row.url, row.title, row.addedAt)
    }

    @Query("UPDATE reading_list SET readAt = :readAt WHERE id = :id")
    abstract suspend fun setReadAt(id: Long, readAt: Long?)

    @Query("DELETE FROM reading_list WHERE id = :id")
    abstract suspend fun delete(id: Long)
}

/** Each Profile's reading list (SPEC, "Reading list"). */
class ReadingListRepository(private val dao: ReadingDao, private val now: () -> Long = System::currentTimeMillis) {
    fun items(profile: ProfileId): Flow<List<ReadingItem>> = dao.observe(profile.value.toLong()).map { rows ->
        rows.map { (it, saved) -> ReadingItem(it.id, it.url, it.title, it.addedAt, it.readAt, saved) }
    }

    /**
     * Saves [url] for later in [profile], unread, at the top of the list, with [copy], Reader
     * view's article as JSON, to show when the page can't load. A copy over [MAX_COPY] characters
     * or [MAX_COPY_BYTES] bytes isn't kept, and the Profile keeps the newest [MAX_COPIES] only.
     */
    suspend fun add(profile: ProfileId, url: String, title: String, copy: String? = null) {
        val at = now()
        dao.add(ReadingEntity(profileId = profile.value.toLong(), url = url, title = title.take(MAX_TITLE), addedAt = at))
        if (copy != null && copy.length <= MAX_COPY && copy.toByteArray(Charsets.UTF_8).size <= MAX_COPY_BYTES) dao.keepCopy(profile.value.toLong(), url, copy, at, MAX_COPIES)
    }

    /** The row of the page at [url] on [profile]'s list, or null. */
    suspend fun idOf(profile: ProfileId, url: String): Long? = dao.idOf(profile.value.toLong(), url)

    /** [profile]'s rows. */
    suspend fun idsOf(profile: ProfileId): Set<Long> = dao.idsOf(profile.value.toLong()).toSet()

    /** Every Profile's rows. */
    suspend fun allIds(): Set<Long> = dao.allIds().toSet()

    /** Every Profile's rows, each time the lists change. */
    fun observeIds(): Flow<List<Long>> = dao.observeIds()

    /** The copy kept of the page at [url] on [profile]'s list, or null. */
    suspend fun copyOf(profile: ProfileId, url: String): String? = dao.copyOf(profile.value.toLong(), url)

    /** Marks [item] read, as when it is opened from the list, or unread again. */
    suspend fun setRead(item: ReadingItem, read: Boolean) = dao.setReadAt(item.id, if (read) now() else null)

    suspend fun delete(item: ReadingItem) = dao.delete(item.id)

    companion object {
        const val MAX_TITLE = 1_000

        /** The longest copy kept, in characters: a long article's text is a few hundred thousand. */
        const val MAX_COPY = 1_000_000

        /**
         * The longest copy kept, in bytes as SQLite holds it, in UTF-8: Android reads a row back
         * through a 2 MB cursor window, and a longer one throws. Text of three bytes a character,
         * as Japanese or Chinese is, reaches it at half a million characters.
         */
        const val MAX_COPY_BYTES = 1_500_000

        /** How many copies a Profile keeps: those of the pages added last. */
        const val MAX_COPIES = 100
    }
}
