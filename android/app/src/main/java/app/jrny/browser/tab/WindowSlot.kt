package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId

/**
 * Which browser window: the first (`MainActivity`) or the second (`SecondWindowActivity`). There
 * are two window classes and at most two windows, so the class names the window, and a Tab's
 * [column] in the database says which window it belongs to (ADR 0018).
 */
enum class WindowSlot(val column: Int) {
    First(0),
    Second(1);

    val other: WindowSlot get() = if (this == First) Second else First

    companion object {
        fun of(column: Int): WindowSlot = if (column == Second.column) Second else First
    }
}

/**
 * The Tabs one browser window lists of [profile], which is what every Tab list is asked for with
 * (ADR 0018): all of the Profile's while the window is the only one that shows it, and only those
 * of its own [slot] while both windows show it ([shared]). Each Tab then is in exactly one list.
 */
data class TabList(val profile: ProfileId, val slot: WindowSlot, val shared: Boolean) {
    /** Whether [tab] is in this list. */
    fun has(tab: SavedTab): Boolean = tab.profileId == profile && (!shared || tab.slot == slot)

    companion object {
        /** The list of a window that is the only one showing [profile]. */
        fun alone(profile: ProfileId, slot: WindowSlot) = TabList(profile, slot, shared = false)
    }
}

/**
 * The window [slot] showed [left] and shows [shown] now, or closed with null, while the other
 * window shows [other], or none is open (ADR 0018). [fresh] is false for a window Android
 * rebuilt, which keeps its own Tabs.
 */
data class WindowChange(val slot: WindowSlot, val left: ProfileId?, val shown: ProfileId?, val other: ProfileId?, val fresh: Boolean) {
    /** The Profile this window leaves to the other window, which gets its Tabs of it. */
    val handsOver: ProfileId? get() = left?.takeIf { it != shown && it == other }

    /** The Profile this window starts to show beside the other window, which keeps every Tab of it, when [fresh]. */
    val joins: TabList? get() = shown?.takeIf { fresh && it != left && it == other }?.let { TabList(it, slot, shared = true) }
}
