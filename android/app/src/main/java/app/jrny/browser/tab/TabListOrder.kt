package app.jrny.browser.tab

import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.allBookmarks
import app.jrny.browser.library.allFolders

/**
 * The open Tabs in the order the Tab list shows them, for swiping along the Bottom Bar and for
 * Ctrl+Tab (SPEC, "Bottom Bar"): the Pinned Tabs and Folders under "Pinned" with their open Tabs,
 * the Folders that hold only open Tabs, the other Tabs, then the Private Tabs.
 *
 * What the list hides is skipped, as Chrome skips a collapsed tab group: the Tabs of a collapsed
 * Folder and the Inactive Tabs under their label. The selected Tab is always in it, as the list
 * never hides it. With [hiding] false nothing is skipped, for the Tab Overview's grid, which has no
 * sections to collapse.
 */
object TabListOrder {

    fun of(all: List<SavedTab>, pinned: List<PinnedItem>, selected: TabId, inactiveTabs: Boolean, now: Long, hiding: Boolean = true): List<SavedTab> {
        val bookmarks = pinned.allBookmarks().map { it.id }.toSet()
        // A bookmark's open Tab is listed in the bookmark's row.
        val openOf = all.filter { it.bookmarkId in bookmarks }.associateBy { it.bookmarkId }
        val others = all.filter { it.bookmarkId !in bookmarks }
        val folderIds = pinned.allFolders().map { it.id }.toSet()
        val grouped = others.filter { !it.isPrivate && it.folderId in folderIds }.groupBy { it.folderId!! }

        fun shows(tab: SavedTab, hidden: Boolean) = !hiding || !hidden || tab.id == selected

        /** A Folder's open Tabs as the list shows them: what it holds in its order, then its own Tabs, hidden while it or one it is in is collapsed. */
        fun inGroup(group: PinnedItem.Group, hidden: Boolean = false): List<SavedTab> {
            val folder = group.folder
            val hides = hidden || folder.collapsed
            val held = folder.items.flatMap { entry ->
                when (entry) {
                    is PinnedItem.Page -> listOfNotNull(openOf[entry.bookmark.id]).filter { shows(it, hides) }
                    is PinnedItem.Group -> inGroup(entry, hides)
                }
            }
            return held + grouped[folder.id].orEmpty().filter { shows(it, hides) }
        }

        fun holdsOnlyTabs(item: PinnedItem) =
            item is PinnedItem.Group && item.folder.items.isEmpty() && grouped[item.folder.id].orEmpty().isNotEmpty()

        val groupedIds = grouped.values.flatten().map { it.id }.toSet()
        val rest = others.filter { it.id !in groupedIds }
        return buildList {
            for (item in pinned.filterNot(::holdsOnlyTabs)) {
                when (item) {
                    is PinnedItem.Page -> openOf[item.bookmark.id]?.let(::add)
                    is PinnedItem.Group -> addAll(inGroup(item))
                }
            }
            pinned.filter(::holdsOnlyTabs).forEach { addAll(inGroup(it as PinnedItem.Group)) }
            val (private, saved) = rest.partition { it.isPrivate }
            addAll(saved.filter { shows(it, hidden = inactiveTabs && it.isInactive(now)) })
            addAll(private)
        }
    }
}
