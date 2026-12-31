package app.jrny.browser.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * One row for each address in a Profile's history: how often and when last it was visited, and
 * its latest title. The address field's suggestions read these rows, one per page, instead of
 * grouping every visit as each letter is typed ([HistoryDao.matching]).
 *
 * The rows are worked out from `history` by SQLite triggers ([HistoryPages]), so every way a visit
 * is written or goes keeps them true: a visit, a title, a removal, a clear, the trim, a backup's
 * Merge or Replace, sync, and a Profile's deletion, which also deletes its rows by the foreign key.
 */
@Entity(
    tableName = "history_pages",
    primaryKeys = ["profileId", "url"],
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    // The Start Page's latest pages.
    indices = [Index("profileId", "lastVisited")],
)
data class HistoryPageEntity(
    val profileId: Long,
    val url: String,
    /** The latest title a visit of [url] has, or "" when none has one. */
    val title: String,
    /** The [HistoryEntity.search] of the visit that gave [title]. */
    val search: String,
    val visits: Int,
    val lastVisited: Long,
)

/** The triggers that keep `history_pages` in step with `history`. */
object HistoryPages : RoomDatabase.Callback() {
    /**
     * Works the row of the page that [visit] (`new` or `old`) belongs to out again, or drops it
     * when the page has no visit left. A Profile that is going keeps no row: its rows go with it.
     */
    private fun refresh(visit: String) =
        "DELETE FROM history_pages WHERE profileId = $visit.profileId AND url = $visit.url; " +
            "INSERT INTO history_pages (profileId, url, title, search, visits, lastVisited) " +
            "SELECT profileId, url, title, search, " +
            "(SELECT COUNT(*) FROM history WHERE profileId = $visit.profileId AND url = $visit.url), " +
            "(SELECT MAX(visitedAt) FROM history WHERE profileId = $visit.profileId AND url = $visit.url) " +
            "FROM history WHERE profileId = $visit.profileId AND url = $visit.url " +
            "AND EXISTS (SELECT 1 FROM profiles WHERE id = $visit.profileId) " +
            "ORDER BY title != '' DESC, visitedAt DESC, id DESC LIMIT 1;"

    private val TRIGGERS = listOf(
        "CREATE TRIGGER IF NOT EXISTS history_pages_insert AFTER INSERT ON history BEGIN ${refresh("new")} END",
        "CREATE TRIGGER IF NOT EXISTS history_pages_delete AFTER DELETE ON history BEGIN ${refresh("old")} END",
        "CREATE TRIGGER IF NOT EXISTS history_pages_update AFTER UPDATE ON history BEGIN ${refresh("old")} ${refresh("new")} END",
    )

    /**
     * Each time the database opens, so a new database has them, and so does one whose `history`
     * table a later migration rebuilt, which drops a table's triggers.
     */
    override fun onOpen(db: SupportSQLiteDatabase) = create(db)

    fun create(db: SupportSQLiteDatabase) = TRIGGERS.forEach(db::execSQL)

    /** Version 29 works out the page of every visit kept. */
    class Fill : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "INSERT INTO history_pages (profileId, url, title, search, visits, lastVisited) " +
                    "SELECT profileId, url, " +
                    "COALESCE((SELECT named.title FROM history AS named WHERE named.profileId = h.profileId AND named.url = h.url " +
                    "AND named.title != '' ORDER BY named.visitedAt DESC, named.id DESC LIMIT 1), ''), " +
                    "(SELECT latest.search FROM history AS latest WHERE latest.profileId = h.profileId AND latest.url = h.url " +
                    "ORDER BY latest.title != '' DESC, latest.visitedAt DESC, latest.id DESC LIMIT 1), " +
                    "COUNT(*), MAX(visitedAt) FROM history AS h GROUP BY profileId, url",
            )
            create(db)
        }
    }
}
