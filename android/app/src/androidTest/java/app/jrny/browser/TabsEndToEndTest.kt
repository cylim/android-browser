package app.jrny.browser

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.TestPages.page
import app.jrny.browser.TestPages.tapUntil
import app.jrny.browser.library.Bookmark
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real app and database, through the real UI in whichever layout the device shows: open a
 * Tab, have both Tabs come back after the activity is recreated, and close one.
 */
@RunWith(AndroidJUnit4::class)
class TabsEndToEndTest {

    @get:Rule
    val compose = patientActivityRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun tabs(): List<SavedTab> {
        compose.waitUntil(10_000) { browser().active.value != null }
        return browser().active.value!!.tabs
    }

    private fun selected(): SavedTab = tabs().single { it.selected }

    /** The selected Tab, live. */
    private fun shownTab(): Tab {
        // Waited for here, not on the UI thread: there the wait would block the very thread that
        // has to deliver the Tabs.
        val saved = selected()
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    private fun load(url: String, title: String) {
        val tab = shownTab()
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
        compose.waitUntil(10_000) { selected().url == url && selected().title == title }
    }

    /** The one bookmark of [url]. The list is read from the database, and can come after the Tab says it is pinned. */
    private fun bookmarkOf(url: String): Bookmark {
        compose.waitUntil(10_000) { browser().bookmarks.value.any { it.url == url } }
        return browser().bookmarks.value.single { it.url == url }
    }

    /** Opens a Tab from the UI: the Sidebar's button, or the Tab Overview's. */
    private fun openTabFromTheUi() {
        compose.waitForIdle()
        if (compose.onAllNodesWithTag("tab-count").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("tab-count").performClick()
        }
        awaitNode("new-tab")
        compose.onNodeWithTag("new-tab").performClick()
    }

    /** Waits for the Tab Overview, and what it reads from the database, which can come after the tap that opens it. */
    private fun awaitNode(tag: String) = compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun aNewTabComesBackAfterRecreationAndCanBeClosed() {
        // Pages whose title never changes: a title that changes while the page loads would make
        // the Tab's row, which the test finds by name, come and go.
        val firstPage = page("<title>first page</title>")
        val secondPage = page("<title>second page</title>")
        load(firstPage, "first page")
        val first = selected().id
        val before = tabs().size

        openTabFromTheUi()
        compose.waitUntil(10_000) { tabs().size == before + 1 }
        val added = selected()
        assertNull(added.url)
        // A new Tab opens with the keyboard up for an address. The test types none.
        closeKeyboard()
        load(secondPage, "second page")

        compose.activityRule.scenario.recreate()

        compose.waitUntil(10_000) { tabs().size == before + 1 }
        assertEquals(added.id, selected().id)
        assertEquals(firstPage, tabs().single { it.id == first }.url)
        val restored = shownTab()
        compose.waitUntil(15_000) { !restored.isLoading && restored.url == secondPage && restored.title == "second page" }

        // Close it from the UI: the Tab shown before it comes back.
        if (compose.onAllNodesWithTag("tab-count").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("tab-count").performClick()
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Close second page").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Close second page").performClick()
        compose.waitUntil(10_000) { tabs().size == before }
        assertEquals(first, selected().id)
    }

    @Test
    fun aTabClosedFromTheListOffersUndoThereAndUndoPutsItBack() = TestServer(
        mapOf("/keep" to "<title>keep page</title>", "/gone" to "<title>closed page</title>"),
    ).use { server ->
        // Web pages: only those go on the list of closed Tabs.
        val keep = server.url("/keep")
        val gone = server.url("/gone")
        load(keep, "keep page")
        val before = tabs().size
        openTabFromTheUi()
        compose.waitUntil(10_000) { tabs().size == before + 1 }
        closeKeyboard()
        load(gone, "closed page")
        val closed = selected().id
        // A notice of another kind is up at the same time: "Undo" still shows.
        compose.runOnUiThread { browser().openInNewTab(selected(), keep) }
        compose.waitUntil(10_000) { tabs().size == before + 2 }

        // On a phone, from the Tab Overview, which stays open.
        if (compose.onAllNodesWithTag("tab-count").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("tab-count").performClick()
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Close closed page").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Close closed page").performClick()
        compose.waitUntil(10_000) { tabs().size == before + 1 }
        // Shown, and read out by a screen reader as it appears.
        compose.onNodeWithTag("tab-closed-prompt").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        tapUntil(compose, "tab-closed-action") { tabs().size == before + 2 }
        assertEquals(closed, selected().id)
        compose.onNodeWithTag("tab-closed-prompt").assertDoesNotExist()
    }

    @Test
    fun tabsClosedTogetherComeBackWithOneUndo() = TestServer(
        mapOf("/a" to "<title>page a</title>", "/b" to "<title>page b</title>"),
    ).use { server ->
        load(server.url("/a"), "page a")
        val before = tabs()
        compose.runOnUiThread { browser().openInNewTab(selected(), server.url("/b")) }
        compose.waitUntil(10_000) { tabs().size == before.size + 1 }
        val closing = tabs().filter { it.url == server.url("/a") || it.url == server.url("/b") }.map { it.id }
        assertEquals(2, closing.size)
        compose.runOnUiThread { browser().closeTabs(closing) }
        compose.waitUntil(10_000) { tabs().none { it.id in closing } }
        // The bar comes once both are written to Recently closed, a moment after they leave the list.
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("tab-closed-prompt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("tab-closed-prompt").assertIsDisplayed()
        compose.onNodeWithText("Closed 2 Tabs").assertIsDisplayed()

        tapUntil(compose, "tab-closed-action") { tabs().map { it.id }.containsAll(closing) }
        compose.onNodeWithTag("tab-closed-prompt").assertDoesNotExist()
    }

    @Test
    fun anUnpinnedTabOffersUndoAndUndoPinsItAgainInItsPlace() = TestServer(mapOf("/pin" to "<title>pinned page</title>")).use { server ->
        val url = server.url("/pin")
        load(url, "pinned page")
        val tab = selected()
        compose.runOnUiThread { browser().pinTab(tab) }
        compose.waitUntil(10_000) { selected().isPinned }
        val bookmark = bookmarkOf(url)

        // On a phone, from the Tab Overview.
        if (compose.onAllNodesWithTag("tab-count").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("tab-count").performClick()
        }
        awaitNode("pinned-row-${bookmark.id}")
        compose.onNodeWithTag("pinned-row-${bookmark.id}").performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-unpin").performClick()
        compose.waitUntil(10_000) { !selected().isPinned }
        compose.onNodeWithTag("unpinned-prompt").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNode(hasText("Unpinned pinned page") and hasAnyAncestor(hasTestTag("unpinned-prompt"))).assertIsDisplayed()

        tapUntil(compose, "unpinned-action") { selected().isPinned }
        assertEquals(bookmark, bookmarkOf(url))
        compose.onNodeWithTag("unpinned-prompt").assertDoesNotExist()

        // The app's data as it was.
        compose.runOnUiThread { browser().deleteBookmark(bookmark) }
        compose.waitUntil(10_000) { browser().justUnpinned != null }
        compose.runOnUiThread { browser().dismissJustUnpinned() }
    }

    @Test
    fun theStarRemovesABookmarkWithUndoThatBringsBackItsNameAndFolder() = TestServer(mapOf("/pay" to "<title>pay page</title>")).use { server ->
        val url = server.url("/pay")
        load(url, "pay page")
        compose.runOnUiThread { browser().pinTab(selected()) }
        compose.waitUntil(10_000) { selected().isPinned }
        val pinned = bookmarkOf(url)
        compose.runOnUiThread {
            browser().addFolder(browser().active.value!!.profile, "Work", first = pinned)
            browser().renameBookmark(pinned, "Payroll")
        }
        compose.waitUntil(10_000) { browser().bookmarks.value.single { it.url == url }.let { it.folderId != null && it.title == "Payroll" } }
        val bookmark = bookmarkOf(url)

        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-bookmark").performScrollTo().performClick()
        compose.waitUntil(10_000) { !selected().isPinned && browser().bookmarks.value.none { it.url == url } }
        compose.onNode(hasText("Removed bookmark Payroll") and hasAnyAncestor(hasTestTag("unpinned-prompt"))).assertIsDisplayed()

        tapUntil(compose, "unpinned-action") { selected().isPinned }
        // The same bookmark, with its name and its Folder, pinned to the Tab again.
        assertEquals(bookmark, bookmarkOf(url))

        // The app's data as it was.
        compose.runOnUiThread { browser().deleteBookmark(bookmark) }
        compose.waitUntil(10_000) { browser().justUnpinned != null }
        compose.runOnUiThread {
            browser().dismissJustUnpinned()
            browser().pinned.value?.second.orEmpty().filterIsInstance<app.jrny.browser.library.PinnedItem.Group>().filter { it.folder.name == "Work" }.forEach { browser().deleteFolder(it.folder) }
        }
        compose.waitUntil(10_000) { browser().justDeletedFolder != null }
        compose.runOnUiThread { browser().dismissJustUnpinned() }
    }

    @Test
    fun aDeletedFolderOffersUndoThatPutsItBackWithItsPinnedTab() = TestServer(mapOf("/trip" to "<title>trip page</title>")).use { server ->
        val url = server.url("/trip")
        load(url, "trip page")
        compose.runOnUiThread { browser().pinTab(selected()) }
        compose.waitUntil(10_000) { selected().isPinned }
        val pinned = bookmarkOf(url)
        compose.runOnUiThread { browser().addFolder(browser().active.value!!.profile, "Japan", first = pinned) }
        compose.waitUntil(10_000) { browser().bookmarks.value.single { it.url == url }.folderId != null }
        val folder = browser().bookmarks.value.single { it.url == url }.folderId!!

        // On a phone, from the Tab Overview.
        if (compose.onAllNodesWithTag("tab-count").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("tab-count").performClick()
        }
        awaitNode("folder-row-$folder")
        compose.onNodeWithTag("folder-row-$folder").performTouchInput { longClick() }
        compose.onNodeWithTag("folder-delete").performClick()
        compose.waitUntil(10_000) { browser().bookmarks.value.single { it.url == url }.folderId == null }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("folder-deleted-prompt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Deleted Folder Japan") and hasAnyAncestor(hasTestTag("folder-deleted-prompt"))).assertIsDisplayed()

        tapUntil(compose, "folder-deleted-action") { browser().bookmarks.value.single { it.url == url }.folderId == folder }
        compose.onNodeWithTag("folder-deleted-prompt").assertDoesNotExist()
        assertTrue(selected().isPinned)

        // The app's data as it was.
        compose.runOnUiThread { browser().deleteBookmark(browser().bookmarks.value.single { it.url == url }) }
        compose.waitUntil(10_000) { browser().justUnpinned != null }
        compose.runOnUiThread {
            browser().dismissJustUnpinned()
            browser().pinned.value?.second.orEmpty().filterIsInstance<app.jrny.browser.library.PinnedItem.Group>().filter { it.folder.id == folder }.forEach { browser().deleteFolder(it.folder) }
        }
        compose.waitUntil(10_000) { browser().justDeletedFolder != null }
        compose.runOnUiThread { browser().dismissJustUnpinned() }
    }

    /** Bookmarks deleted together get one bar, whose "Undo" puts them all back. */
    @Test
    fun bookmarksDeletedTogetherOfferOneUndo() = TestServer(mapOf("/one" to "<title>one page</title>", "/two" to "<title>two page</title>")).use { server ->
        val urls = listOf(server.url("/one"), server.url("/two"))
        compose.runOnUiThread { urls.forEach { browser().toggleBookmark(selected(), it, it.substringAfterLast('/')) } }
        compose.waitUntil(10_000) { browser().bookmarks.value.map { it.url }.containsAll(urls) }
        val marked = browser().bookmarks.value.filter { it.url in urls }

        compose.runOnUiThread { browser().deleteBookmarks(marked) }
        compose.waitUntil(10_000) { browser().bookmarks.value.none { it.url in urls } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("bookmarks-deleted-prompt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Removed bookmarks: 2") and hasAnyAncestor(hasTestTag("bookmarks-deleted-prompt"))).assertIsDisplayed()

        tapUntil(compose, "bookmarks-deleted-action") { browser().bookmarks.value.map { it.url }.containsAll(urls) }
        compose.onNodeWithTag("bookmarks-deleted-prompt").assertDoesNotExist()

        // The app's data as it was.
        compose.runOnUiThread { browser().deleteBookmarks(browser().bookmarks.value.filter { it.url in urls }) }
        compose.waitUntil(10_000) { browser().justDeletedBookmarks.isNotEmpty() }
        compose.runOnUiThread { browser().dismissJustUnpinned() }
    }
}
