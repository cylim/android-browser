package app.jrny.browser.tab

import app.jrny.browser.data.ClosedTabDao
import app.jrny.browser.data.ClosedTabEntity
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

    /** Keeps only [profile]'s latest ten again, after Tabs closed together kept more for "Undo". */
    suspend fun trim(profile: ProfileId) = dao.trim(profile.value.toLong(), ClosedTabDao.KEEP)

    private fun toClosed(row: ClosedTabEntity) = ClosedTab(row.id, ProfileId(row.profileId.toString()), TabId(row.tabId), row.url, row.title)
}
