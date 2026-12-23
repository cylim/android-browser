package app.jrny.browser.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * An extension the person limited to chosen Profiles (SPEC, "Extensions"). An extension without
 * a row works in every Profile. A row with no [ExtensionProfileEntity] works in none, as when
 * each chosen Profile was deleted: a deleted Profile never widens a limit.
 */
@Entity(tableName = "limited_extensions")
data class LimitedExtensionEntity(@PrimaryKey val extensionId: String)

/** One of the Profiles a limited extension works in. */
@Entity(
    tableName = "extension_profiles",
    primaryKeys = ["extensionId", "profileId"],
    foreignKeys = [
        ForeignKey(entity = LimitedExtensionEntity::class, parentColumns = ["extensionId"], childColumns = ["extensionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId")],
)
data class ExtensionProfileEntity(val extensionId: String, val profileId: Long)

/** A limited extension and one Profile it works in, or none ([profileId] null). */
data class ExtensionLimitRow(val extensionId: String, val profileId: Long?)

@Dao
abstract class ExtensionLimitDao {
    /** Every limited extension with each of its live Profiles; one with none comes once, with null. */
    @Query(
        "SELECT l.extensionId AS extensionId, p.id AS profileId FROM limited_extensions l " +
            "LEFT JOIN extension_profiles e ON e.extensionId = l.extensionId " +
            "LEFT JOIN profiles p ON p.id = e.profileId AND p.pendingDeletion = 0",
    )
    abstract fun observe(): Flow<List<ExtensionLimitRow>>

    @Query("SELECT extensionId FROM limited_extensions")
    abstract suspend fun limited(): List<String>

    @Query("SELECT extensionId FROM extension_profiles WHERE profileId = :profileId")
    abstract suspend fun extensionsOf(profileId: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertLimited(row: LimitedExtensionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertProfile(row: ExtensionProfileEntity)

    @Query("DELETE FROM limited_extensions WHERE extensionId = :extensionId")
    abstract suspend fun forget(extensionId: String)

    @Query("DELETE FROM limited_extensions")
    abstract suspend fun forgetAll()

    @Query("SELECT id FROM profiles WHERE pendingDeletion = 0")
    protected abstract suspend fun liveProfiles(): List<Long>

    /** [extensionId] works in [profiles] only, the live ones of them, or in every Profile when null. */
    @Transaction
    open suspend fun set(extensionId: String, profiles: Set<Long>?) {
        forget(extensionId)
        if (profiles == null) return
        insertLimited(LimitedExtensionEntity(extensionId))
        val live = liveProfiles().toSet()
        profiles.filter { it in live }.forEach { insertProfile(ExtensionProfileEntity(extensionId, it)) }
    }
}
