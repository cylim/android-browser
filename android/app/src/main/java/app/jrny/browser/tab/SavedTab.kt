package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId

/** Identifies a Tab. Saved Tabs have the id of their database row; Private Tabs have negative ids. */
@JvmInline
value class TabId(val value: Long)

/**
 * What is kept about a Tab while it isn't live: its address, title and scroll position, never the
 * page's content (SPEC, "Tabs"). A normal Tab's is in the database, so it comes back after
 * Android kills the app. A Private Tab's is only in memory ([PrivateTabs]).
 */
data class SavedTab(
    val id: TabId,
    val profileId: ProfileId,
    /** Null for a new Tab that hasn't loaded anything. */
    val url: String?,
    val title: String,
    val scrollY: Int,
    /** The Tab the Profile shows: its most recently selected one. */
    val selected: Boolean,
    val isPrivate: Boolean = false,
    /** The bookmark this Tab is the open Pinned Tab of, or null for an ordinary Tab. */
    val bookmarkId: Long? = null,
    /** When it was last shown, or opened, in milliseconds since the epoch. A Private Tab's is 0. */
    val shownAt: Long = 0,
    /** The Folder this ordinary Tab is grouped in, or null (SPEC, "Tabs in Folders"). */
    val folderId: Long? = null,
    /** The browser window it belongs to, which counts while both windows show its Profile (ADR 0018). */
    val slot: WindowSlot = WindowSlot.First,
) {
    /** True for a bookmark's open Pinned Tab, which the Sidebar lists under "Pinned". */
    val isPinned: Boolean get() = bookmarkId != null

    val pageTitle: String? get() = pageTitle(title, url)
    val displayHost: String get() = displayHost(url)

    /**
     * Whether it is an Inactive Tab at [now] (SPEC, "Inactive Tabs"): an ordinary Tab, not the one
     * shown, that hasn't been shown for [INACTIVE_AFTER_MS].
     */
    fun isInactive(now: Long): Boolean = !isPrivate && !isPinned && !selected && now - shownAt >= INACTIVE_AFTER_MS

    /**
     * Whether "Close Tabs after 30 days" closes it at [now] (SPEC, "Inactive Tabs"): an Inactive
     * Tab outside any Folder that hasn't been shown for [CLOSE_AFTER_MS].
     */
    fun isOld(now: Long): Boolean = isInactive(now) && folderId == null && now - shownAt >= CLOSE_AFTER_MS

    companion object {
        /** 14 days. */
        const val INACTIVE_AFTER_MS = 14L * 24 * 60 * 60 * 1000

        /** 30 days. */
        const val CLOSE_AFTER_MS = 30L * 24 * 60 * 60 * 1000
    }
}
