package app.jrny.browser.profile

import app.jrny.browser.data.ProfileDao
import app.jrny.browser.data.ProfileEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/** The Profiles and which one is active (SPEC, "Profiles"). */
class ProfileRepository(private val dao: ProfileDao) {

    /** Live Profiles, in the order the person put them in, else the order they were created. */
    val profiles: Flow<List<Profile>> = dao.observeLive().map { rows -> rows.map(::toProfile) }

    /** The Active Profile. Null only before [ensureFirstProfile] has run. */
    val activeProfile: Flow<Profile?> = dao.observeActive().map { it?.let(::toProfile) }

    /**
     * Each time a Profile becomes the Active Profile, even the one that already was: a link, a
     * notification or a moved Tab asks for it (SPEC, "Two browser windows"). A rename or a lock
     * turned on doesn't count.
     */
    val activations: Flow<ProfileId> = dao.observeActive().filterNotNull().distinctUntilChangedBy { it.id to it.activation }.map { ProfileId(it.id.toString()) }

    /** How many deleted Profiles still wait for their web data to be wiped at the next cold start. */
    val pendingDeletionCount: Flow<Int> = dao.observePendingCount()

    /**
     * On first launch, creates the first Profile with the id 1, which existing web data is stored
     * under (ADR 0004). Does nothing once any Profile exists.
     */
    suspend fun ensureFirstProfile(name: String) {
        if (dao.countAll() > 0) return
        dao.insertActive(ProfileEntity(id = FIRST_ID, name = name, color = ProfileColor.Blue.name, icon = ProfileIcon.Person.name))
    }

    /** Creates a Profile and makes it the Active Profile. */
    suspend fun create(
        name: String,
        color: ProfileColor,
        icon: ProfileIcon,
        emoji: String? = null,
        tint: ProfileTint = ProfileTint.Medium,
        locked: Boolean = false,
        clearOnClose: Boolean = false,
    ): Profile {
        val clean = requireNotNull(ProfileName.clean(name)) { "Not a Profile name" }
        val shown = emoji?.let(ProfileEmoji::clean)
        val id = dao.insertActive(ProfileEntity(name = clean, color = color.name, icon = stored(icon, shown), tint = tint.name, locked = locked, clearOnClose = clearOnClose))
        // An emoji takes the icon's place for good: only one of the two is kept.
        return Profile(ProfileId(id.toString()), clean, color, if (shown != null) ProfileIcon.Person else icon, shown, tint, locked, clearOnClose = clearOnClose)
    }

    /** Renames [profile], changes its look, or turns its lock or "Clear when Okapi closes" on or off. */
    suspend fun update(profile: Profile) {
        val clean = requireNotNull(ProfileName.clean(profile.name)) { "Not a Profile name" }
        dao.update(profile.id.toLong(), clean, profile.color.name, stored(profile.icon, profile.emoji?.let(ProfileEmoji::clean)), profile.tint.name, profile.locked, profile.clearOnClose)
    }

    /** The Profiles with "Clear when Okapi closes" on. */
    suspend fun clearOnCloseIds(): List<ProfileId> = dao.clearOnCloseIds().map { ProfileId(it.toString()) }

    /** Lets [id]'s sites push, or stops them (SPEC, "Push"). */
    suspend fun setPush(id: ProfileId, push: Boolean) = dao.setPush(id.toLong(), push)

    suspend fun activate(id: ProfileId) = dao.activate(id.toLong())

    /** Puts the Profiles in the order of [order]. */
    suspend fun reorder(order: List<ProfileId>) = dao.reorder(order.map { it.toLong() })

    /**
     * Deletes [id]: it disappears at once and its web data is wiped at the next cold start. If it
     * was the Active Profile, the one active before it takes over. Returns false, and does
     * nothing, for the last Profile, which can't be deleted.
     */
    suspend fun delete(id: ProfileId): Boolean = dao.markPendingUnlessLast(id.toLong())

    suspend fun pendingDeletion(): List<ProfileId> = dao.pendingIds().map { ProfileId(it.toString()) }

    /** The Profiles that aren't deleted. */
    suspend fun liveIds(): Set<ProfileId> = dao.liveIds().mapTo(mutableSetOf()) { ProfileId(it.toString()) }

    /** Forgets a deleted Profile once its web data is gone. */
    suspend fun purge(id: ProfileId) = dao.purge(id.toLong())

    private fun toProfile(row: ProfileEntity) = Profile(
        id = ProfileId(row.id.toString()),
        name = row.name,
        color = enumValueOrNull<ProfileColor>(row.color) ?: ProfileColor.Blue,
        icon = enumValueOrNull<ProfileIcon>(row.icon) ?: ProfileIcon.Person,
        emoji = row.icon.takeIf { it.startsWith(EMOJI) }?.removePrefix(EMOJI)?.let(ProfileEmoji::clean),
        tint = enumValueOrNull<ProfileTint>(row.tint) ?: ProfileTint.Medium,
        locked = row.locked,
        push = row.push,
        clearOnClose = row.clearOnClose,
    )

    /** The icon column holds an icon's name, or an emoji behind [EMOJI]. */
    private fun stored(icon: ProfileIcon, emoji: String?): String = if (emoji != null) EMOJI + emoji else icon.name

    private fun ProfileId.toLong(): Long = value.toLong()

    private inline fun <reified T : Enum<T>> enumValueOrNull(name: String): T? =
        enumValues<T>().firstOrNull { it.name == name }

    companion object {
        /** The first Profile's id, kept from Milestone 1 (ADR 0004). */
        const val FIRST_ID = 1L

        /** Before an emoji in the icon column. */
        internal const val EMOJI = "emoji:"
    }
}
