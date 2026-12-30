package app.jrny.browser.tab

import app.jrny.browser.data.ClosingTab
import app.jrny.browser.data.MovingTab
import app.jrny.browser.data.TabDao
import app.jrny.browser.data.TabEntity
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Each Profile's Tabs and which one each browser window shows (ADR 0018). A Profile always has at
 * least one Tab. A window asks for its Tabs with its [TabList], and opens and selects in it.
 */
class TabRepository(private val dao: TabDao) {

    /**
     * The Tabs of [list] in their order, with the window's selected Tab marked: the one it used
     * last of its own, or of the Profile's when none is its own yet.
     */
    fun tabs(list: TabList): Flow<List<SavedTab>> {
        val profile = list.profile.toLong()
        val rows = if (list.shared) dao.observeIn(profile, list.slot.column) else dao.observe(profile)
        return rows.map { all ->
            val selected = all.filter { it.windowSlot == list.slot.column }.ifEmpty { all }.maxByOrNull { it.lastUsed }?.id
            all.map { it.toSavedTab(selected = it.id == selected) }
        }
    }

    /**
     * Every Tab of [profile], in every window, for what belongs to the Profile and not to a
     * window. The Tab each window would show is marked selected, so none of them counts as unseen.
     */
    fun tabsOfProfile(profile: ProfileId): Flow<List<SavedTab>> = dao.observe(profile.toLong()).map { rows ->
        val shown = rows.groupBy { it.windowSlot }.values.mapNotNullTo(mutableSetOf()) { slot -> slot.maxByOrNull { it.lastUsed }?.id }
        rows.map { it.toSavedTab(selected = it.id in shown) }
    }

    /** Opens a Tab at the end of [list], showing [url] or nothing, and selects it. */
    suspend fun open(list: TabList, url: String? = null): TabId = TabId(dao.open(list.profile.toLong(), url, list.slot.column))

    /** Selects [id] in the window [slot], which it belongs to from now on. */
    suspend fun select(id: TabId, slot: WindowSlot) = dao.selectIn(id.value, slot.column)

    /**
     * "Move to the other window" for a Tab of a Profile both windows show: it belongs to the
     * window [to] now, which shows it. Its page and Back history go along, as nothing reloads
     * under another Profile.
     */
    suspend fun moveToWindow(id: TabId, to: TabList) = dao.selectIn(id.value, to.slot.column)

    /**
     * Writes what [change] takes (ADR 0018): the window's Tabs of the Profile it leaves to the
     * other window are that window's now, keeping its selected Tab, and for a Profile it joins the
     * other window in, every Tab is the other window's, and this one gets a new empty Tab. Each in
     * one step, and nothing closes.
     */
    suspend fun apply(change: WindowChange) {
        change.handsOver?.let { dao.handOver(it.toLong(), change.slot.column, change.slot.other.column) }
        change.joins?.let { dao.join(it.profile.toLong(), it.slot.column, it.slot.other.column) }
    }

    /** Puts [profile]'s Tabs [order] in that order, in the places they hold, around the Tabs not named. */
    suspend fun reorder(profile: ProfileId, order: List<TabId>) = dao.reorder(profile.toLong(), order.map { it.value })

    /** Closes [id]. The window's most recently used remaining Tab takes over; the Profile's last leaves an empty one. */
    suspend fun close(id: TabId) = dao.close(id.value)

    /** Closes every Tab of [profile], in every window, remembering none, and leaves one empty Tab. */
    suspend fun closeAll(profile: ProfileId) = dao.closeAll(profile.toLong())

    /** Opens [url] as a new Tab in [list] and selects it. Returns null, and opens nothing, when the Profile is gone. */
    suspend fun openUrl(list: TabList, url: String): TabId? = dao.openInLive(list.profile.toLong(), url, list.slot.column)?.let(::TabId)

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

    /** "Undo" for Tabs closed together: opens [closed] again in their places, in [list]; only [shown] is selected. */
    suspend fun reopenAll(closed: List<ClosedTab>, shown: TabId?, list: TabList): List<TabId> =
        dao.reopenAllClosed(closed.map { it.id }, closed.firstOrNull { it.tabId == shown }?.id, list.slot.column).map(::TabId)

    /**
     * Opens [closed] again in [list], in its old place or at the end with [atEnd], selects it, and
     * takes it off the list, in one step. Null when it was already reopened or cleared, or its Profile is gone.
     */
    suspend fun reopen(closed: ClosedTab, atEnd: Boolean, list: TabList): TabId? = dao.reopenClosed(closed.id, atEnd, list.slot.column)?.let(::TabId)

    /**
     * Opens [url], or nothing, as a new Tab right after [opener], whose page opened it as a new
     * window, and selects it. Null when the opener or its Profile is gone.
     */
    suspend fun openNextTo(opener: TabId, url: String?, opened: (TabId) -> Unit = {}): TabId? =
        dao.openNextTo(opener.value, url) { opened(TabId(it)) }?.let(::TabId)

    /**
     * Opens [url] as a new Tab at the end of [list], or of [opener]'s Folder in the opener's
     * window, named [title] until it loads, leaving the shown Tab shown. Null when the Profile is gone.
     */
    suspend fun openBehind(list: TabList, url: String, opener: TabId? = null, title: String = ""): TabId? =
        dao.openBehind(list.profile.toLong(), url, list.slot.column, opener?.value, title)?.let(::TabId)

    /**
     * Open in Profile: opens [url] as a new Tab in [list] and makes its Profile the Active Profile.
     * Returns null when the Profile is gone. [opened] gets the Tab before anyone can see it.
     */
    suspend fun openIn(list: TabList, url: String, opened: (TabId) -> Unit = {}): TabId? =
        dao.openAndActivate(list.profile.toLong(), url, list.slot.column) { opened(TabId(it)) }?.let(::TabId)

    /**
     * Move: closes each of [tabs] and opens its address as a new Tab in [to], whose Profile
     * becomes the Active Profile. Only the address is carried (ADR 0003). A Tab with a title to remember
     * goes on its Profile's Recently closed list in the same step, for "Undo". A Tab that is gone
     * or already in that Profile is passed over; nothing moves when the Profile is gone.
     */
    suspend fun move(tabs: List<Moving>, to: TabList, now: Long = System.currentTimeMillis()): List<Moved> =
        dao.move(tabs.map { MovingTab(it.id.value, it.url, it.title) }, to.profile.toLong(), now, to.slot.column).map { moved ->
            Moved(TabId(moved.id), moved.closed?.let { ClosedTab(it.id, ProfileId(it.profileId.toString()), TabId(it.tabId), it.url, it.title) }, moved.bookmarkId)
        }

    /** Moves one Tab, as [move] moves several, remembering it with [title]. Null when nothing moved. */
    suspend fun move(id: TabId, to: TabList, url: String, title: String? = null): Moved? = move(listOf(Moving(id, url, title)), to).singleOrNull()

    /**
     * "Undo" for a Move: [from]'s Profile becomes the Active Profile again, the Tabs [moved] opened
     * close, and the originals open again in their places in [from], [shown] selected. A moved
     * Pinned Tab's copy closes, and its bookmark stays. Returns the reopened Tabs.
     */
    suspend fun undoMove(from: TabList, moved: List<Moved>, shown: TabId?): List<TabId> {
        val undone = moved.filter { it.closed != null }
        val pinned = moved.mapNotNull { m -> m.bookmarkId?.let { m.tab.value to it } }
        return dao.undoMove(from.profile.toLong(), undone.map { it.tab.value }, undone.map { it.closed!!.id }, undone.firstOrNull { it.closed!!.tabId == shown }?.closed?.id, from.slot.column, pinned).map(::TabId)
    }

    /**
     * Shows the bookmark [bookmarkId] as a Pinned Tab in [list]: its open Tab is selected, and a
     * closed one gets a new Tab that loads the bookmark's address. An open Tab the other window
     * lists stays there, and is returned with that window, to show it. Null when the bookmark is gone.
     */
    suspend fun openPinned(bookmarkId: Long, list: TabList): ListedTab? = dao.openPinned(bookmarkId, list.slot.column, list.shared)?.toListed()

    /**
     * Shows the bookmark [bookmarkId] as a Pinned Tab, chosen on the Start Page of [tab] in
     * [list]: a closed one makes [tab] its Pinned Tab, with the bookmark's address, and an open
     * one is selected while [tab] closes, unless the other window lists it: then [tab] stays.
     * Returns the Tab that shows the bookmark and its window, or null when the bookmark is gone
     * or belongs to another Profile.
     */
    suspend fun openPinnedIn(tab: TabId, bookmarkId: Long, list: TabList): ListedTab? =
        dao.openPinnedIn(tab.value, bookmarkId, list.slot.column, list.shared)?.toListed()

    /** Gives [list] an empty Tab if it has none: the Profile, or the window's own Tabs while both windows show it. */
    suspend fun ensureOne(list: TabList) =
        if (list.shared) dao.ensureOneIn(list.profile.toLong(), list.slot.column) else dao.ensureOne(list.profile.toLong(), list.slot.column)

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
        slot = WindowSlot.of(windowSlot),
    )

    private fun app.jrny.browser.data.ShownTab.toListed() = ListedTab(TabId(id), WindowSlot.of(slot))

    private fun ProfileId.toLong(): Long = value.toLong()
}

/** A Tab shown, and the window it belongs to. */
data class ListedTab(val id: TabId, val slot: WindowSlot)
