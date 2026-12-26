package app.jrny.browser.tab

import app.jrny.browser.data.ClosingTab
import app.jrny.browser.data.MovingTab
import app.jrny.browser.data.TabDao
import app.jrny.browser.data.TabEntity
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Each Profile's Tabs and which one it shows. A Profile always has at least one Tab. */
class TabRepository(private val dao: TabDao) {

    /** [profile]'s Tabs in their order, with its selected Tab marked. */
    fun tabs(profile: ProfileId): Flow<List<SavedTab>> = dao.observe(profile.toLong()).map { rows ->
        val selected = rows.maxByOrNull { it.lastUsed }?.id
        rows.map { it.toSavedTab(selected = it.id == selected) }
    }

    /** Opens a Tab at the end of [profile]'s list, showing [url] or nothing, and selects it. */
    suspend fun open(profile: ProfileId, url: String? = null): TabId = TabId(dao.open(profile.toLong(), url))

    suspend fun select(id: TabId) = dao.select(id.value)

    /** Puts [profile]'s Tabs [order] in that order, in the places they hold, around the Tabs not named. */
    suspend fun reorder(profile: ProfileId, order: List<TabId>) = dao.reorder(profile.toLong(), order.map { it.value })

    /** Closes [id]. The Profile's most recently used remaining Tab takes over; the last leaves an empty one. */
    suspend fun close(id: TabId) = dao.close(id.value)

    /** Closes every Tab of [profile], remembering none, and leaves one empty Tab. */
    suspend fun closeAll(profile: ProfileId) = dao.closeAll(profile.toLong())

    /** Opens [url] as a new Tab in [profile] and selects it. Returns null, and opens nothing, when the Profile is gone. */
    suspend fun openUrl(profile: ProfileId, url: String): TabId? = dao.openInLive(profile.toLong(), url)?.let(::TabId)

    /**
     * Closes [id] and puts it on its Profile's Recently closed list, showing [url] titled [title],
     * in one step. Returns it as closed, or null when the Tab or its Profile is gone.
     */
    suspend fun closeRemembering(id: TabId, url: String, title: String, now: Long = System.currentTimeMillis()): ClosedTab? =
        dao.closeRemembering(id.value, url, title, now)?.let {
            ClosedTab(it.id, ProfileId(it.profileId.toString()), TabId(it.tabId), it.url, it.title)
        }

    /**
     * Closes [tabs] together, each remembered by the page it gives, or by none, in one step.
     * Returns those put on the Recently closed list, which keeps them all until it is trimmed.
     */
    suspend fun closeAllRemembering(tabs: List<Pair<TabId, Pair<String, String>?>>, now: Long = System.currentTimeMillis()): List<ClosedTab> =
        dao.closeAllRemembering(tabs.map { (id, page) -> ClosingTab(id.value, page?.first, page?.second.orEmpty()) }, now).map {
            ClosedTab(it.id, ProfileId(it.profileId.toString()), TabId(it.tabId), it.url, it.title)
        }

    /** "Undo" for Tabs closed together: opens [closed] again in their places; only [shown] is selected. */
    suspend fun reopenAll(closed: List<ClosedTab>, shown: TabId?): List<TabId> =
        dao.reopenAllClosed(closed.map { it.id }, closed.firstOrNull { it.tabId == shown }?.id).map(::TabId)

    /**
     * Opens [closed] again, in its old place or at the end with [atEnd], selects it, and takes it
     * off the list, in one step. Null when it was already reopened or cleared, or its Profile is gone.
     */
    suspend fun reopen(closed: ClosedTab, atEnd: Boolean): TabId? = dao.reopenClosed(closed.id, atEnd)?.let(::TabId)

    /**
     * Opens [url], or nothing, as a new Tab right after [opener], whose page opened it as a new
     * window, and selects it. Null when the opener or its Profile is gone.
     */
    suspend fun openNextTo(opener: TabId, url: String?): TabId? = dao.openNextTo(opener.value, url)?.let(::TabId)

    /** Opens [url] as a new Tab at the end of [profile]'s list, or of [opener]'s Folder, named [title] until it loads, leaving the shown Tab shown. Null when the Profile is gone. */
    suspend fun openBehind(profile: ProfileId, url: String, opener: TabId? = null, title: String = ""): TabId? = dao.openBehind(profile.toLong(), url, opener?.value, title)?.let(::TabId)

    /**
     * Open in Profile: opens [url] as a new Tab in [profile] and makes it the Active Profile.
     * Returns null when the Profile is gone.
     */
    suspend fun openIn(profile: ProfileId, url: String): TabId? = dao.openAndActivate(profile.toLong(), url)?.let(::TabId)

    /**
     * Move: closes each of [tabs] and opens its address as a new Tab in [profile], which becomes
     * the Active Profile. Only the address is carried (ADR 0003). A Tab with a title to remember
     * goes on its Profile's Recently closed list in the same step, for "Undo". A Tab that is gone
     * or already in [profile] is passed over; nothing moves when [profile] is gone.
     */
    suspend fun move(tabs: List<Moving>, profile: ProfileId, now: Long = System.currentTimeMillis()): List<Moved> =
        dao.move(tabs.map { MovingTab(it.id.value, it.url, it.title) }, profile.toLong(), now).map { moved ->
            Moved(TabId(moved.id), moved.closed?.let { ClosedTab(it.id, ProfileId(it.profileId.toString()), TabId(it.tabId), it.url, it.title) }, moved.bookmarkId)
        }

    /** Moves one Tab, as [move] moves several, remembering it with [title]. Null when nothing moved. */
    suspend fun move(id: TabId, profile: ProfileId, url: String, title: String? = null): Moved? = move(listOf(Moving(id, url, title)), profile).singleOrNull()

    /**
     * "Undo" for a Move: [from] becomes the Active Profile again, the Tabs [moved] opened close,
     * and the originals open again in their places, [shown] selected. A moved Pinned Tab's copy
     * closes, and its bookmark stays. Returns the reopened Tabs.
     */
    suspend fun undoMove(from: ProfileId, moved: List<Moved>, shown: TabId?): List<TabId> {
        val undone = moved.filter { it.closed != null }
        val pinned = moved.mapNotNull { m -> m.bookmarkId?.let { m.tab.value to it } }
        return dao.undoMove(from.toLong(), undone.map { it.tab.value }, undone.map { it.closed!!.id }, undone.firstOrNull { it.closed!!.tabId == shown }?.closed?.id, pinned).map(::TabId)
    }

    /**
     * Shows the bookmark [bookmarkId] as a Pinned Tab: its open Tab is selected, and a closed one
     * gets a new Tab that loads the bookmark's address. Returns null when the bookmark is gone.
     */
    suspend fun openPinned(bookmarkId: Long): TabId? = dao.openPinned(bookmarkId)?.let(::TabId)

    /**
     * Shows the bookmark [bookmarkId] as a Pinned Tab, chosen on the Start Page of [tab]: a closed
     * one makes [tab] its Pinned Tab, with the bookmark's address, and an open one is selected
     * while [tab] closes. Returns the Tab that shows the bookmark, or null when the bookmark is
     * gone or belongs to another Profile.
     */
    suspend fun openPinnedIn(tab: TabId, bookmarkId: Long): TabId? = dao.openPinnedIn(tab.value, bookmarkId)?.let(::TabId)

    /** Gives [profile] an empty Tab if it has none. */
    suspend fun ensureOne(profile: ProfileId) = dao.ensureOne(profile.toLong())

    suspend fun savePage(id: TabId, url: String?, title: String) = dao.savePage(id.value, url, title)

    suspend fun saveScroll(id: TabId, scrollY: Int) = dao.saveScroll(id.value, scrollY)

    /** Groups [id] in the Folder [folderId] of its Profile, or takes it out with null (SPEC, "Tabs in Folders"). */
    suspend fun setFolder(id: TabId, folderId: Long?) = dao.setFolder(id.value, folderId)

    /** Notes that [id] is shown now, so it isn't an Inactive Tab. */
    suspend fun markShown(id: TabId, now: Long = System.currentTimeMillis()) = dao.setShownAt(id.value, now)

    private fun TabEntity.toSavedTab(selected: Boolean) = SavedTab(
        id = TabId(id),
        profileId = ProfileId(profileId.toString()),
        url = url,
        title = title,
        scrollY = scrollY,
        selected = selected,
        bookmarkId = bookmarkId,
        shownAt = shownAt,
        folderId = folderId,
    )

    private fun ProfileId.toLong(): Long = value.toLong()
}
