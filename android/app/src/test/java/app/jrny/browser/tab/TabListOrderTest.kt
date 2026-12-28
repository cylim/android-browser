package app.jrny.browser.tab

import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Swiping and Ctrl+Tab follow the Tab list's order, skipping what it hides (SPEC, "Bottom Bar"). */
class TabListOrderTest {

    private val now = 100L * SavedTab.INACTIVE_AFTER_MS

    private fun tab(id: Long, bookmarkId: Long? = null, folderId: Long? = null, private: Boolean = false, old: Boolean = false) = SavedTab(
        TabId(if (private) -id else id), ProfileId("1"), "https://e$id.example/", "t$id", scrollY = 0, selected = false,
        isPrivate = private, bookmarkId = bookmarkId, shownAt = if (old) 0 else now, folderId = folderId,
    )

    private fun ids(order: List<SavedTab>) = order.map { it.id.value }

    private val a = tab(1)
    private val b = tab(2)
    private val pinnedTab = tab(3, bookmarkId = 30)
    private val pin = Bookmark(30, "https://e3.example/", "p")

    @Test
    fun pinnedTabsComeFirstThenTheOthersThenPrivateTabs() {
        // Saved in another order: the Pinned Tab opened last, and the Private Tab was opened before b.
        val secret = tab(9, private = true)
        val order = TabListOrder.of(listOf(a, secret, b, pinnedTab), listOf(PinnedItem.Page(pin)), a.id, inactiveTabs = true, now = now)
        assertEquals(listOf(3L, 1L, 2L, -9L), ids(order))
    }

    @Test
    fun aFolderListsItsPinnedTabsThenItsTabsAndAFolderOfOnlyTabsComesWithTheTabs() {
        val inFolder = tab(4, folderId = 7)
        val pinnedInFolder = tab(5, bookmarkId = 50)
        val onlyTabs = tab(6, folderId = 8)
        val folder = Folder(7, "Trip", items = listOf(Bookmark(50, "https://e5.example/", "p", folderId = 7)).map { PinnedItem.Page(it) })
        val tabsFolder = Folder(8, "Work")
        val order = TabListOrder.of(
            listOf(a, onlyTabs, inFolder, pinnedInFolder, b, pinnedTab),
            listOf(PinnedItem.Group(tabsFolder), PinnedItem.Group(folder), PinnedItem.Page(pin)),
            a.id, inactiveTabs = true, now = now,
        )
        assertEquals(listOf(5L, 4L, 3L, 6L, 1L, 2L), ids(order))
    }

    @Test
    fun aCollapsedFoldersTabsAndInactiveTabsAreSkippedUnlessShown() {
        val inFolder = tab(4, folderId = 7)
        val other = tab(5, folderId = 7)
        val old = tab(6, old = true)
        val folder = PinnedItem.Group(Folder(7, "Trip", collapsed = true))
        val all = listOf(old, a, inFolder, other, b)
        assertEquals(listOf(1L, 2L), ids(TabListOrder.of(all, listOf(folder), a.id, inactiveTabs = true, now = now)))
        // The one on screen stays listed under its collapsed Folder, so it is in the order too.
        assertEquals(listOf(4L, 1L, 2L), ids(TabListOrder.of(all, listOf(folder), inFolder.id, inactiveTabs = true, now = now)))
        // With Inactive Tabs off, an old Tab is an ordinary one.
        assertEquals(listOf(6L, 1L, 2L), ids(TabListOrder.of(all, listOf(folder), a.id, inactiveTabs = false, now = now)))
    }

    @Test
    fun aFolderInAFolderIsListedInItsPlaceAndHiddenWhenTheOuterOneIsCollapsed() {
        val inOuter = tab(4, folderId = 7)
        val inInner = tab(5, folderId = 8)
        val pinnedInInner = tab(6, bookmarkId = 60)
        val inner = Folder(8, "Clients", items = listOf(PinnedItem.Page(Bookmark(60, "https://e6.example/", "p", folderId = 8))), parentId = 7)
        val outer = Folder(7, "Work", items = listOf(PinnedItem.Group(inner)))
        val all = listOf(a, inInner, inOuter, pinnedInInner, b)
        // The inner Folder's Pinned Tab and Tabs, then the outer Folder's own Tabs, as the list shows them.
        assertEquals(listOf(6L, 5L, 4L, 1L, 2L), ids(TabListOrder.of(all, listOf(PinnedItem.Group(outer)), a.id, inactiveTabs = true, now = now)))
        // Collapsing the outer Folder hides the inner one's Tabs too, except the one on screen.
        val closed = listOf(PinnedItem.Group(outer.copy(collapsed = true)))
        assertEquals(listOf(1L, 2L), ids(TabListOrder.of(all, closed, a.id, inactiveTabs = true, now = now)))
        assertEquals(listOf(5L, 1L, 2L), ids(TabListOrder.of(all, closed, inInner.id, inactiveTabs = true, now = now)))
    }
}
