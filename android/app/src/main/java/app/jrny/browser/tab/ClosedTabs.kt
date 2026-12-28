package app.jrny.browser.tab

import app.jrny.browser.data.ClosedTabDao
import app.jrny.browser.data.ClosedTabEntity
import app.jrny.browser.data.UndoHolds
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A Tab a Profile closed recently: what it showed, and the place it had (SPEC, "Reopen closed Tab"). */
data class ClosedTab(val id: Long, val profileId: ProfileId, val tabId: TabId, val url: String, val title: String)

/** Each Profile's recently closed Tabs, its latest ten, kept on disk with only their address and title. */
class ClosedTabRepository(private val dao: ClosedTabDao) {

    /** [profile]'s recently closed Tabs, newest first. */
    fun closed(profile: ProfileId): Flow<List<ClosedTab>> = dao.observe(profile.value.toLong()).map { rows -> rows.map(::toClosed) }

    /** Forgets the Tabs [profile] closed since [since], or all of them. */
    suspend fun clear(profile: ProfileId, since: Long = Long.MIN_VALUE) = dao.clear(profile.value.toLong(), since)

    /** The recently closed Tabs with [ids] that are still on the list, in the order of [ids]. */
    suspend fun find(ids: List<Long>): List<ClosedTab> {
        val found = dao.find(ids).associateBy { it.id }
        return ids.mapNotNull { found[it]?.let(::toClosed) }
    }

    /** Keeps only [profile]'s latest ten again, after Tabs closed together kept more for "Undo". */
    suspend fun trim(profile: ProfileId) = dao.trim(profile.value.toLong(), ClosedTabDao.KEEP, UndoHolds.ids())

    private fun toClosed(row: ClosedTabEntity) = ClosedTab(row.id, ProfileId(row.profileId.toString()), TabId(row.tabId), row.url, row.title)
}

/** A Tab a Move takes to another Profile: its address, and with a [title] it is remembered as closed where it was, for "Undo". */
data class Moving(val id: TabId, val url: String, val title: String?)

/**
 * What a Move did with one Tab: [tab] is the Tab it opened, [closed] the original on Recently
 * closed, or null. [bookmarkId] names the bookmark of a Pinned Tab moved, which keeps its page.
 */
data class Moved(val tab: TabId, val closed: ClosedTab?, val bookmarkId: Long? = null) {
    /** Whether "Undo" can take this Tab back. */
    val undoable: Boolean get() = closed != null || bookmarkId != null
}

/**
 * A Move that "Undo" can take back: [count] Tabs went from [from] to [to], and [undoable] are those
 * remembered on Recently closed, which "Undo" opens again. [shown] was on screen.
 */
data class MovedTabs(val from: ProfileId, val to: Profile, val count: Int, val undoable: List<Moved>, val shown: TabId?)
