package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * A Profile's open Private Tabs. They share one temporary web data store, named by [session],
 * which is discarded when the last of them closes.
 */
data class PrivateSession(
    val profile: ProfileId,
    /** Counts the Profile's private sessions since the app started. Each gets a store of its own. */
    val session: Int,
    val tabs: List<SavedTab>,
)

/**
 * Every Profile's Private Tabs (SPEC, "Private Tabs"). They are kept only here, in memory: never
 * in the database, so they are never restored after the app is killed. One instance serves the
 * whole app, so they survive the window being rebuilt (a rotation Android doesn't handle in
 * place, or Android reclaiming the window in the background). When the person closes the app's
 * window, they are closed with it ([closeAll]), even if Android keeps the process around.
 *
 * A window's selected Private Tab, while it has one, is what the window shows instead of its
 * selected normal Tab. Each Private Tab belongs to a window ([SavedTab.slot]), as a saved Tab
 * does, so while both windows show one Profile each has its own (ADR 0018). The Profile's session
 * and its store are shared by both.
 */
class PrivateTabs {
    private val sessions = MutableStateFlow<Map<ProfileId, PrivateSession>>(emptyMap())
    private var nextId = -1L
    private var nextSession = 1

    /** [profile]'s Private Tabs, or null while it has none. */
    fun session(profile: ProfileId): Flow<PrivateSession?> = sessions.map { it[profile] }.distinctUntilChanged()

    fun current(profile: ProfileId): PrivateSession? = sessions.value[profile]

    /** The open Private Tab with [id], in whichever Profile it is. */
    fun find(id: TabId): SavedTab? = sessions.value.values.firstNotNullOfOrNull { session -> session.tabs.firstOrNull { it.id == id } }

    /**
     * Opens a Private Tab in [list], showing [url] or nothing, and selects it, unless [select]
     * is false. It goes at the end of the list, or right after the open Private Tab [after]. The
     * Profile's first one starts a session.
     */
    @Synchronized
    fun open(list: TabList, url: String? = null, select: Boolean = true, after: TabId? = null): TabId {
        val profile = list.profile
        val id = TabId(nextId--)
        val tab = SavedTab(id, profile, url, title = "", scrollY = 0, selected = select, isPrivate = true, slot = list.slot)
        sessions.update { all ->
            val session = all[profile] ?: PrivateSession(profile, nextSession++, emptyList())
            val others = if (select) session.tabs.map { if (list.has(it)) it.copy(selected = false) else it } else session.tabs
            val at = others.indexOfFirst { it.id == after }.takeIf { it >= 0 }?.plus(1) ?: others.size
            all + (profile to session.copy(tabs = others.take(at) + tab + others.drop(at)))
        }
        return id
    }

    /**
     * Makes [id] the Private Tab [list]'s window shows, or none of them with null: its normal Tab
     * shows again. The other window's Private Tabs keep theirs. [id] belongs to the window from now on.
     */
    fun select(list: TabList, id: TabId?) = change(list.profile) { tabs ->
        tabs.map { if (it.id == id) it.copy(selected = true, slot = list.slot) else if (list.has(it)) it.copy(selected = false) else it }
    }

    /** "Move to the other window": [id] belongs to [to]'s window now, and shows there. */
    fun moveToWindow(id: TabId, to: TabList) = select(to, id)

    /**
     * What [change] takes for the Private Tabs, as [TabRepository.apply] for the saved ones: those
     * of the Profile the window leaves are the other window's, none of them shown there, and
     * every one of a Profile it joins the other window in stays the other's.
     */
    fun apply(change: WindowChange) {
        val from = change.slot
        change.handsOver?.let { profile -> change(profile) { tabs -> tabs.map { if (it.slot == from) it.copy(slot = from.other, selected = false) else it } } }
        change.joins?.let { list -> change(list.profile) { tabs -> tabs.map { it.copy(slot = list.slot.other) } } }
    }

    fun savePage(profile: ProfileId, id: TabId, url: String?, title: String) =
        change(profile) { tabs -> tabs.map { if (it.id == id) it.copy(url = url, title = title) else it } }

    fun saveScroll(profile: ProfileId, id: TabId, scrollY: Int) =
        change(profile) { tabs -> tabs.map { if (it.id == id) it.copy(scrollY = scrollY) else it } }

    /**
     * Closes [id]. If it was the selected one, the Profile's normal Tab shows again. Returns the
     * session that ended because this was its last Private Tab, whose store is now to be
     * discarded, or null.
     */
    @Synchronized
    fun close(profile: ProfileId, id: TabId): PrivateSession? {
        val session = sessions.value[profile] ?: return null
        val left = session.tabs.filter { it.id != id }
        if (left.size == session.tabs.size) return null
        sessions.update { all -> if (left.isEmpty()) all - profile else all + (profile to session.copy(tabs = left)) }
        return session.takeIf { left.isEmpty() }
    }

    /** Closes all of [profile]'s Private Tabs. Returns the session that ended, or null if it had none. */
    @Synchronized
    fun closeAll(profile: ProfileId): PrivateSession? {
        val session = sessions.value[profile] ?: return null
        sessions.update { it - profile }
        return session
    }

    /** Closes every Profile's Private Tabs. Returns the sessions that ended. */
    @Synchronized
    fun closeAll(): List<PrivateSession> {
        val ended = sessions.value.values.toList()
        sessions.value = emptyMap()
        return ended
    }

    private fun change(profile: ProfileId, tabs: (List<SavedTab>) -> List<SavedTab>) = sessions.update { all ->
        val session = all[profile] ?: return@update all
        all + (profile to session.copy(tabs = tabs(session.tabs)))
    }
}
