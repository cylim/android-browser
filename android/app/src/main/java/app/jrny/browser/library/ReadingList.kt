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
data class ReadingItem(val id: Long, val url: String, val title: String, val addedAt: Long, val readAt: Long? = null) {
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

@Dao
abstract class ReadingDao {
    /** A Profile's reading list: unread first, then read, each newest first. */
    @Query("SELECT * FROM reading_list WHERE profileId = :profileId ORDER BY readAt IS NOT NULL, COALESCE(readAt, addedAt) DESC, id DESC")
    abstract fun observe(profileId: Long): Flow<List<ReadingEntity>>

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

    @Query("UPDATE reading_list SET readAt = :readAt WHERE profileId = :profileId AND url = :url AND readAt IS NULL")
    abstract suspend fun markReadAt(profileId: Long, url: String, readAt: Long)

    @Query("DELETE FROM reading_list WHERE id = :id")
    abstract suspend fun delete(id: Long)
}

/** Each Profile's reading list (SPEC, "Reading list"). */
class ReadingListRepository(private val dao: ReadingDao, private val now: () -> Long = System::currentTimeMillis) {
    fun items(profile: ProfileId): Flow<List<ReadingItem>> = dao.observe(profile.value.toLong()).map { rows ->
        rows.map { ReadingItem(it.id, it.url, it.title, it.addedAt, it.readAt) }
    }

    /** Saves [url] for later in [profile], unread, at the top of the list. */
    suspend fun add(profile: ProfileId, url: String, title: String) =
        dao.add(ReadingEntity(profileId = profile.value.toLong(), url = url, title = title.take(MAX_TITLE), addedAt = now()))

    suspend fun setRead(item: ReadingItem, read: Boolean) = dao.setReadAt(item.id, if (read) now() else null)

    /** [url] was opened from the list: it counts as read. */
    suspend fun opened(profile: ProfileId, url: String) = dao.markReadAt(profile.value.toLong(), url, now())

    suspend fun delete(item: ReadingItem) = dao.delete(item.id)

    companion object {
        const val MAX_TITLE = 1_000
    }
}
