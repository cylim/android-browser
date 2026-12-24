package app.jrny.browser.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A site's push subscription in a Profile (SPEC, "Push"). [token] is the random name the
 * distributor knows it by, [scope] the engine's name for the service worker, with the Profile's
 * session context in it, and [endpoint] the address the site's server sends to, null until the
 * distributor gives one. The keys never leave the device: backups leave this table out.
 * [recentSalts] holds the salts of the last messages, in hex, so a message sent twice shows once.
 */
@Entity(
    tableName = "push_subscriptions",
    foreignKeys = [ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("profileId"), Index(value = ["scope"], unique = true)],
)
class PushSubscriptionEntity(
    @PrimaryKey val token: String,
    val profileId: Long,
    val scope: String,
    val distributor: String,
    val endpoint: String?,
    val publicKey: ByteArray,
    val privateKey: ByteArray,
    val authSecret: ByteArray,
    val appServerKey: ByteArray?,
    val recentSalts: String = "",
) {
    /** Keys stay out of logs. */
    override fun toString() = "PushSubscription"
}

@Dao
abstract class PushSubscriptionDao {
    /**
     * The subscription named [token], while its Profile is live and takes push. A deleted
     * Profile's, or one of a Profile whose push was turned off, is no one's.
     */
    @Query(
        "SELECT s.* FROM push_subscriptions s JOIN profiles p ON p.id = s.profileId " +
            "WHERE s.token = :token AND p.pendingDeletion = 0 AND p.push = 1",
    )
    abstract suspend fun live(token: String): PushSubscriptionEntity?

    @Query("SELECT * FROM push_subscriptions WHERE scope = :scope")
    abstract suspend fun byScope(scope: String): PushSubscriptionEntity?

    @Query("SELECT * FROM push_subscriptions WHERE token = :token")
    abstract suspend fun byToken(token: String): PushSubscriptionEntity?

    @Query("SELECT * FROM push_subscriptions WHERE profileId = :profileId")
    abstract suspend fun ofProfile(profileId: Long): List<PushSubscriptionEntity>

    @Query("SELECT * FROM push_subscriptions")
    abstract suspend fun all(): List<PushSubscriptionEntity>

    @Insert
    abstract suspend fun insert(row: PushSubscriptionEntity)

    @Query("UPDATE push_subscriptions SET endpoint = :endpoint WHERE token = :token")
    abstract suspend fun setEndpoint(token: String, endpoint: String)

    @Query("UPDATE push_subscriptions SET recentSalts = :salts WHERE token = :token")
    abstract suspend fun setRecentSalts(token: String, salts: String)

    @Query("DELETE FROM push_subscriptions WHERE token = :token")
    abstract suspend fun delete(token: String)
}
