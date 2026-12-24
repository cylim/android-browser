package app.jrny.browser.tab

import app.jrny.browser.library.PinnedItem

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
        val bookmarks = pinned.flatMap { item ->
            when (item) {
                is PinnedItem.Page -> listOf(item.bookmark.id)
                is PinnedItem.Group -> item.folder.bookmarks.map { it.id }
            }
        }.toSet()
        // A bookmark's open Tab is listed in the bookmark's row.
        val openOf = all.filter { it.bookmarkId in bookmarks }.associateBy { it.bookmarkId }
        val others = all.filter { it.bookmarkId !in bookmarks }
        val folderIds = pinned.filterIsInstance<PinnedItem.Group>().map { it.folder.id }.toSet()
        val grouped = others.filter { !it.isPrivate && it.folderId in folderIds }.groupBy { it.folderId!! }

        fun shows(tab: SavedTab, hidden: Boolean) = !hiding || !hidden || tab.id == selected

        fun inGroup(group: PinnedItem.Group): List<SavedTab> {
            val folder = group.folder
            return (folder.bookmarks.mapNotNull { openOf[it.id] } + grouped[folder.id].orEmpty()).filter { shows(it, folder.collapsed) }
        }

        fun holdsOnlyTabs(item: PinnedItem) =
            item is PinnedItem.Group && item.folder.bookmarks.isEmpty() && grouped[item.folder.id].orEmpty().isNotEmpty()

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
