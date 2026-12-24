package app.jrny.browser.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A normal Tab's Back and Forward pages, as [app.jrny.browser.tab.KeptHistory] keeps them, so
 * they come back after Android kills the app (SPEC, "Tabs"). Apart from [TabEntity], so the Tab
 * list neither reads them nor changes each time a page loads. They go with their Tab's row.
 */
@Entity(
    tableName = "tab_pages",
    foreignKeys = [ForeignKey(entity = TabEntity::class, parentColumns = ["id"], childColumns = ["tabId"], onDelete = ForeignKey.CASCADE)],
)
data class TabPagesEntity(
    @PrimaryKey val tabId: Long,
    val pages: String,
)

@Dao
abstract class TabPagesDao {
    /** Keeps [pages] for the Tab [tabId], only while its row is there: a Tab that just closed keeps nothing. */
    @Query("INSERT OR REPLACE INTO tab_pages (tabId, pages) SELECT id, :pages FROM tabs WHERE id = :tabId")
    abstract suspend fun keep(tabId: Long, pages: String)

    @Query("DELETE FROM tab_pages WHERE tabId = :tabId")
    abstract suspend fun forget(tabId: Long)

    @Query("SELECT pages FROM tab_pages WHERE tabId = :tabId")
    abstract suspend fun pages(tabId: Long): String?

    /** Forgets the Back and Forward pages of every Tab of [profileId], when its history is cleared. */
    @Query("DELETE FROM tab_pages WHERE tabId IN (SELECT id FROM tabs WHERE profileId = :profileId)")
    abstract suspend fun clear(profileId: Long)
}
