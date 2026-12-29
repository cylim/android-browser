package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.settings.Settings
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Pinned section of the Tab list, in the Sidebar and the Tab Overview: a Profile's bookmarks
 * as Pinned Tabs, open or closed, and its Folders. What pinning does to Tabs and bookmarks is
 * PinnedRepositoryTest's and BrowserStateTest's.
 */
@RunWith(AndroidJUnit4::class)
class PinnedUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab

    private val docs = Bookmark(1, "https://docs.example.com/", "Docs")
    private val mail = Bookmark(2, "https://mail.example.com/", "Mail")
    private val board = Bookmark(3, "https://board.example.com/", "Board", folderId = 5)
    private val later = listOf(Bookmark(4, "https://a.example.org/", "Article", folderId = 6), Bookmark(7, "https://b.example.org/", "Essay", folderId = 6))
    private val work = Folder(5, "Work", items = listOf(PinnedItem.Page(board)))
    private val reading = Folder(6, "Reading", collapsed = true, items = later.map { PinnedItem.Page(it) })
    private var items by mutableStateOf<List<PinnedItem>>(listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(work), PinnedItem.Group(reading)))

    /** Docs is open, and its Tab has moved on to another page of the site. Board is open on its own page. */
    private val docsTab = TestTabs.tab(10, "Docs: getting started", "https://docs.example.com/start", bookmarkId = 1)
    private val boardTab = TestTabs.tab(12, "Board", "https://board.example.com/", bookmarkId = 3)
    private val news = TestTabs.tab(11, "News of the day", "https://news.example.com/today", selected = true)
    private val empty = TestTabs.tab(13)

    private var compact by mutableStateOf(false)

    /** The Tabs shown, once a test changes them while the list shows. */
    private var tabsNow by mutableStateOf<List<SavedTab>?>(null)
    private val selected = mutableListOf<TabId>()
    private val closed = mutableListOf<TabId>()
    private val opened = mutableListOf<Bookmark>()
    private val pinnedTabs = mutableListOf<SavedTab>()
    private val unpinned = mutableListOf<Bookmark>()
    private val reset = mutableListOf<Bookmark>()
    private val renamed = mutableListOf<Pair<Bookmark, String>>()
    private val moved = mutableListOf<Pair<Bookmark, Folder?>>()
    private val addedFolders = mutableListOf<Pair<String, Bookmark?>>()
    private val renamedFolders = mutableListOf<Pair<Folder, String>>()
    private val collapsed = mutableListOf<Pair<Folder, Boolean>>()
    private val deletedFolders = mutableListOf<Folder>()
    private val reorderedTop = mutableListOf<List<PinnedItem>>()
    private val movedFolders = mutableListOf<Pair<Folder, Folder?>>()
    private val addedInside = mutableListOf<Pair<String, Folder>>()
    private val movedTabs = mutableListOf<Pair<TabId, Folder?>>()
    private val foldersWithTab = mutableListOf<Pair<String, TabId>>()
    private val closedTogether = mutableListOf<List<TabId>>()
    private val reorderedTabs = mutableListOf<List<TabId>>()

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-pinned-ui")))
            // With a page, so the address field doesn't take focus and open the keyboard by itself.
            tab.load(titled("one"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(size: DpSize, all: List<SavedTab> = listOf(docsTab, news, boardTab, empty)) = compose.setContent { content(size, all) }

    @androidx.compose.runtime.Composable
    private fun content(size: DpSize, all: List<SavedTab> = listOf(docsTab, news, boardTab, empty), active: app.jrny.browser.profile.Profile = TestProfiles.personal) {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(
                        tabsNow ?: all,
                        selectedIds = selected,
                        closed = closed,
                        closedInactive = closedTogether,
                        reordered = reorderedTabs,
                        pins = PinsUi(
                            items = items,
                            open = { opened += it },
                            pin = { pinnedTabs += it },
                            unpin = { unpinned += it },
                            reset = { reset += it },
                            rename = { bookmark, name -> renamed += bookmark to name },
                            move = { bookmark, folder -> moved += bookmark to folder },
                            addFolder = { name, first -> addedFolders += name to first },
                            renameFolder = { folder, name -> renamedFolders += folder to name },
                            setCollapsed = { folder, hidden -> collapsed += folder to hidden },
                            deleteFolder = { deletedFolders += it },
                            reorder = { reorderedTop += it },
                            addFolderIn = { name, parent -> addedInside += name to parent },
                            moveFolder = { folder, into -> movedFolders += folder to into },
                            moveTab = { tab, folder -> movedTabs += tab.id to folder },
                            addFolderWithTabs = { name, tabs -> foldersWithTab += name to tabs.single().id },
                        ),
                    ),
                    TestProfiles.ui(active = active),
                    settings = SettingsUi(Settings(compactTabs = compact)),
                )
            }
        }
    }

    /** Types a new Folder's name for the Tab News, then lets Android rebuild the window. */
    private fun typeANewFoldersNameAndRebuild(active: app.jrny.browser.profile.Profile, all: List<SavedTab> = listOf(docsTab, news, boardTab, empty)) {
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent { content(TABLET_LANDSCAPE, all, active = active) }
        compose.onNodeWithTag("tab-row-11").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-folder").performClick()
        compose.onNodeWithTag("move-to-new-folder").performClick()
        compose.onNodeWithTag("name-field").performTextReplacement("Research")
        restore.emulateSavedInstanceStateRestore()
    }

    @Test
    fun aNewFoldersNameOutlivesARebuiltWindow() {
        typeANewFoldersNameAndRebuild(TestProfiles.personal)
        compose.onNodeWithTag("name-field").assertTextContains("Research")
        confirmName()
        assertEquals(listOf("Research" to TabId(11)), foldersWithTab)
    }

    @Test
    fun aLockedProfilesFolderNameIsntKeptWhenTheWindowIsRebuilt() {
        typeANewFoldersNameAndRebuild(TestProfiles.personal.copy(locked = true))
        // Android would hold it outside the app, so the dialog goes with the window.
        compose.onNodeWithTag("name-dialog").assertDoesNotExist()
        assertEquals(emptyList<Pair<String, TabId>>(), foldersWithTab)
    }

    @Test
    fun aFolderNameTypedWhileAPrivateTabShowsIsntKeptWhenTheWindowIsRebuilt() {
        val private = SavedTab(TabId(-5), TestProfiles.personal.id, "https://private.example.com/", "Private", scrollY = 0, selected = true, isPrivate = true)
        typeANewFoldersNameAndRebuild(TestProfiles.personal, listOf(docsTab, news.copy(selected = false), boardTab, empty, private))
        // The dialog's ids follow the same rule as its text (DialogDraftsUiTest): neither is kept.
        compose.onNodeWithTag("name-dialog").assertDoesNotExist()
        assertEquals(emptyList<Pair<String, TabId>>(), foldersWithTab)
    }

    /**
     * Confirms the name dialog and waits for its keyboard to go. A tablet-sized window forced
     * onto a phone's screen has no room for the list while the keyboard is up, and a slow device
     * takes a moment to put it away.
     *
     * The button is pressed through its click action, not a tap at its place: on a slow device
     * the keyboard comes up a second or more after the dialog, and the dialog slides up with it,
     * so a tap can land where the button was, outside the dialog, and dismiss it. These tests
     * check what confirming does, not where the button is.
     */
    private fun confirmName() {
        compose.onNodeWithTag("confirm-name").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        Espresso.closeSoftKeyboard()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("tab-row-11").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun pin(bookmark: Bookmark) = compose.onNodeWithTag("pinned-row-${bookmark.id}")
    private fun folder(folder: Folder) = compose.onNodeWithTag("folder-row-${folder.id}")
    private fun top(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
    private fun closeButtonOf(bookmark: Bookmark) =
        compose.onNode(hasTestTag("close-pinned") and hasAnyAncestor(hasTestTag("pinned-row-${bookmark.id}")), useUnmergedTree = true)

    @Test
    fun withNothingPinnedThereIsNoPinnedSection() {
        items = emptyList()
        show(TABLET_LANDSCAPE, all = listOf(news, empty))
        compose.onNodeWithText("Pinned").assertDoesNotExist()
        compose.onNodeWithTag("new-folder").assertDoesNotExist()
        compose.onNodeWithText("Tabs").assertExists()
        compose.onNodeWithTag("tab-row-11").assertIsSelected()
    }

    @Test
    fun pinnedTabsAreListedAboveTheOtherTabsOpenOrClosed() {
        show(TABLET_LANDSCAPE)
        // An open Pinned Tab can be closed. A closed one is only there to be opened.
        pin(docs).assert(state("Open")).assertTextContains("Docs")
        closeButtonOf(docs).assertExists()
        pin(mail).assert(state("Closed"))
        closeButtonOf(mail).assertDoesNotExist()

        // A bookmark's open Tab is listed in its row, not once more among the Tabs.
        compose.onNodeWithTag("tab-row-10").assertDoesNotExist()
        compose.onNodeWithTag("tab-row-12").assertDoesNotExist()
        compose.onNodeWithTag("tab-row-11").assertIsSelected()
        compose.onNodeWithTag("tab-row-13").assertExists()
        pin(docs).assertIsNotSelected()

        // An open Folder shows its bookmarks. A closed one says how many it holds.
        folder(work).assert(state("Showing its Tabs"))
        pin(board).assertExists()
        folder(reading).assert(state("Hiding its Tabs")).assertTextContains("2")
        pin(later[0]).assertDoesNotExist()

        val order = listOf(
            compose.onNodeWithText("Pinned").getUnclippedBoundsInRoot().top,
            top("pinned-row-1"), top("pinned-row-2"), top("folder-row-5"), top("pinned-row-3"), top("folder-row-6"),
            compose.onNodeWithText("Tabs").getUnclippedBoundsInRoot().top,
            top("tab-row-11"), top("tab-row-13"),
        )
        assertEquals(order.sorted(), order)
    }

    @Test
    fun aPinnedTabIsOpenedShownAndClosedFromItsRow() {
        show(TABLET_LANDSCAPE)
        pin(mail).performClick()
        assertEquals(listOf(mail), opened)

        pin(docs).performClick()
        assertEquals(listOf(TabId(10)), selected)
        assertEquals(listOf(mail), opened)

        closeButtonOf(docs).performClick()
        assertEquals(listOf(TabId(10)), closed)
        assertEquals(emptyList<Bookmark>(), unpinned)
    }

    @Test
    fun theSelectedPinnedTabIsMarked() {
        show(TABLET_LANDSCAPE, all = listOf(docsTab, news.copy(selected = false), boardTab.copy(selected = true)))
        pin(board).assertIsSelected()
        pin(docs).assertIsNotSelected()
        compose.onNodeWithTag("tab-row-11").assertIsNotSelected()
    }

    @Test
    fun aLongPressUnpinsRenamesAndMovesAPinnedTab() {
        show(TABLET_LANDSCAPE)
        pin(mail).performTouchInput { longClick() }
        // Its own page shows, or it is closed: there is no page to go back to.
        compose.onNodeWithTag("pinned-reset").assertDoesNotExist()
        compose.onNodeWithTag("pinned-unpin").performClick()
        assertEquals(listOf(mail), unpinned)

        pin(mail).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-rename").performClick()
        compose.onNodeWithText("Rename Pinned Tab").assertExists()
        compose.onNodeWithTag("name-field").assertTextContains("Mail")
        compose.onNodeWithTag("name-field").performTextReplacement("   ")
        compose.onNodeWithTag("confirm-name").assertIsNotEnabled()
        compose.onNodeWithTag("name-field").performTextReplacement(" Inbox ")
        compose.onNodeWithTag("confirm-name").assertIsEnabled()
        confirmName()
        compose.onNodeWithTag("name-dialog").assertDoesNotExist()
        assertEquals(listOf(mail to "Inbox"), renamed)

        // At the top level, it can go into either Folder, or a new one.
        pin(mail).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-move").performClick()
        compose.onNodeWithTag("move-to-top").assertDoesNotExist()
        compose.onNodeWithTag("move-to-folder-6").assertExists()
        compose.onNodeWithTag("move-to-folder-5").performClick()
        compose.onNodeWithTag("move-to-folder").assertDoesNotExist()
        assertEquals(listOf<Pair<Bookmark, Folder?>>(mail to work), moved)

        // In a Folder, it can go out of it, or into another one, but not into its own again:
        // that one shows, so a Folder inside it isn't set in under nothing, and can't be chosen.
        pin(board).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-move").performClick()
        compose.onNodeWithTag("move-to-folder-5").assertIsNotEnabled()
        // TalkBack reads the dialog's title, then each Folder in the order shown.
        compose.assertSpokenInOrder("Move to Folder", "Work", "Reading")
        compose.onNodeWithTag("move-to-folder-5").performClick()
        compose.onNodeWithTag("move-to-folder").assertExists()
        compose.onNodeWithTag("move-to-top").performClick()
        assertEquals(listOf<Pair<Bookmark, Folder?>>(mail to work, board to null), moved)

        // A new Folder takes the Pinned Tab along.
        pin(board).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-move").performClick()
        compose.onNodeWithTag("move-to-new-folder").performClick()
        compose.onNodeWithText("New Folder").assertExists()
        compose.onNodeWithTag("name-field").performTextReplacement("Trips")
        confirmName()
        assertEquals(listOf<Pair<String, Bookmark?>>("Trips" to board), addedFolders)
    }

    @Test
    fun aPinnedTabThatMovedOnOffersTheWayBackToItsPage() {
        show(TABLET_LANDSCAPE)
        pin(docs).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-reset").performClick()
        assertEquals(listOf(docs), reset)

        // Board still shows the page that was pinned.
        pin(board).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-reset").assertDoesNotExist()
    }

    @Test
    fun aFolderIsCollapsedRenamedDeletedAndAdded() {
        show(TABLET_LANDSCAPE)
        folder(work).performClick()
        folder(reading).performClick()
        assertEquals(listOf(work to true, reading to false), collapsed)

        folder(work).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-rename").performClick()
        compose.onNodeWithText("Rename Folder").assertExists()
        compose.onNodeWithTag("name-field").assertTextContains("Work")
        compose.onNodeWithTag("name-field").performTextReplacement("Projects")
        confirmName()
        assertEquals(listOf(work to "Projects"), renamedFolders)

        folder(work).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-delete").performClick()
        assertEquals(listOf(work), deletedFolders)

        compose.onNodeWithTag("new-folder").performClick()
        compose.onNodeWithTag("confirm-name").assertIsNotEnabled()
        compose.onNodeWithTag("name-field").performTextReplacement("Trips")
        confirmName()
        assertEquals(listOf<Pair<String, Bookmark?>>("Trips" to null), addedFolders)
    }

    @Test
    fun pinnedTabsAndFoldersMoveUpAndDownWithinTheirList() {
        // Board gets company in its Folder.
        val notes = Bookmark(9, "https://notes.example.com/", "Notes", folderId = 5)
        val both = work.copy(items = listOf(PinnedItem.Page(board), PinnedItem.Page(notes)))
        items = listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(both), PinnedItem.Group(reading))
        show(TABLET_LANDSCAPE)

        // The first can only go down, the last only up.
        pin(docs).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-up").assertDoesNotExist()
        compose.onNodeWithTag("pinned-down").performClick()
        assertEquals(listOf(listOf(items[1], items[0], items[2], items[3])), reorderedTop)

        folder(reading).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-down").assertDoesNotExist()
        compose.onNodeWithTag("folder-up").performClick()
        assertEquals(listOf(items[0], items[1], items[3], items[2]), reorderedTop.last())

        // Inside a Folder, the order is the Folder's own.
        pin(notes).performTouchInput { longClick() }
        compose.onNodeWithTag("pinned-down").assertDoesNotExist()
        compose.onNodeWithTag("pinned-up").performClick()
        assertEquals(listOf(PinnedItem.Page(notes), PinnedItem.Page(board)), reorderedTop.last())
        assertEquals(3, reorderedTop.size)
    }

    /** Holds the row until it lifts, drags it [by] down (or up, when negative) in small steps, and lets go. */
    private fun SemanticsNodeInteraction.holdAndDrag(by: Dp) = performTouchInput {
        down(center)
        advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        repeat(10) { moveBy(Offset(0f, by.toPx() / 10)) }
        up()
    }

    @Test
    fun aHeldPinnedTabIsDraggedToAnotherPlace() {
        show(TABLET_LANDSCAPE)
        // Once its middle is past the middle of the row below, the two change places.
        pin(docs).holdAndDrag(60.dp)
        assertEquals(listOf(listOf(items[1], items[0], items[2], items[3])), reorderedTop)
        // No menu: the hold was a drag.
        compose.onNodeWithTag("pinned-unpin").assertDoesNotExist()
        // The list shows the new order at once, before the saved one arrives.
        assertTrue(top("pinned-row-2") < top("pinned-row-1"))

        // Dragged, but not past its neighbor: nothing changes, and there is still no menu.
        pin(docs).holdAndDrag(36.dp)
        assertEquals(1, reorderedTop.size)
        compose.onNodeWithTag("pinned-unpin").assertDoesNotExist()
    }

    @Test
    fun aPinnedTabHeldAtTheListsEdgeScrollsTheListAndGoesPastWhatWasInView() {
        val many = (101L..140L).map { Bookmark(it, "https://site$it.example.com/", "Site $it") }
        items = many.map { PinnedItem.Page(it) }
        show(TABLET_LANDSCAPE, all = listOf(news))
        // The list opens at the selected Tab, after the Pinned Tabs: to the top first.
        compose.onNodeWithTag("tab-list").performScrollToIndex(0)
        val list = compose.onNodeWithTag("tab-list").getUnclippedBoundsInRoot()
        compose.onNodeWithTag("pinned-row-140").assertDoesNotExist()
        val rowTop = top("pinned-row-101")
        // Held, and taken to the bottom of the list, where the finger stays.
        pin(many.first()).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            val by = (list.bottom - 16.dp - rowTop).toPx() - centerY
            repeat(10) { moveBy(Offset(0f, by / 10)) }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("pinned-row-140").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("tab-list").performTouchInput { up() }
        compose.waitForIdle()
        // It went past the 40th row's neighbors, which were out of view when it was picked up.
        val order = reorderedTop.single().map { (it as PinnedItem.Page).bookmark.id }
        assertTrue("dropped at ${order.indexOf(101L)}", order.indexOf(101L) > 30)
    }

    @Test
    fun aScreenReadersLongPressOpensTheMenuWithoutAFinger() {
        show(TABLET_LANDSCAPE)
        pin(mail).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("pinned-unpin").performClick()
        assertEquals(listOf(mail), unpinned)

        folder(work).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("folder-delete").performClick()
        assertEquals(listOf(work), deletedFolders)
    }

    @Test
    fun aPinnedTabDroppedOnAFolderGoesIntoIt() {
        show(TABLET_LANDSCAPE)
        // Mail sits right above the Work Folder: one row down puts it on the Folder's row.
        pin(mail).holdAndDrag(48.dp)
        assertEquals(listOf<Pair<Bookmark, Folder?>>(mail to work), moved)
        assertEquals(emptyList<List<PinnedItem>>(), reorderedTop)
    }

    @Test
    fun aPinnedTabDraggedOutOfItsFolderLeavesIt() {
        show(TABLET_LANDSCAPE)
        pin(board).holdAndDrag(70.dp)
        assertEquals(listOf<Pair<Bookmark, Folder?>>(board to null), moved)
        assertEquals(emptyList<List<PinnedItem>>(), reorderedTop)
    }

    @Test
    fun rowsOfAFolderAreDraggedWithinItAndAFolderAmongTheTopLevel() {
        val notes = Bookmark(9, "https://notes.example.com/", "Notes", folderId = 5)
        val both = work.copy(items = listOf(PinnedItem.Page(board), PinnedItem.Page(notes)))
        items = listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(both), PinnedItem.Group(reading))
        show(TABLET_LANDSCAPE)

        pin(board).holdAndDrag(60.dp)
        assertEquals("moved instead: $moved", listOf(listOf(PinnedItem.Page(notes), PinnedItem.Page(board))), reorderedTop)
        assertEquals(emptyList<Pair<Bookmark, Folder?>>(), moved)

        // The closed Folder at the end goes up past the open one: past that Folder's own row,
        // which is above its two Pinned Tabs.
        folder(reading).holdAndDrag((-180).dp)
        assertEquals(listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(reading)), reorderedTop.last().take(3))
    }

    /** Work holds Board and the Folder Clients, which holds Alpha. */
    private val alpha = Bookmark(21, "https://alpha.example.com/", "Alpha", folderId = 20)
    private val clients = Folder(20, "Clients", items = listOf(PinnedItem.Page(alpha)), parentId = 5)
    private val nested = work.copy(items = listOf(PinnedItem.Page(board), PinnedItem.Group(clients)))

    private val brief = TestTabs.tab(17, "Brief", "https://brief.example.com/").copy(folderId = 20)

    private fun showNested() {
        items = listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(nested), PinnedItem.Group(reading))
        show(TABLET_LANDSCAPE, all = listOf(docsTab, news, boardTab, brief))
    }

    private fun leftOf(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot().left

    @Test
    fun aFolderInAFolderIsListedUnderItOneStepInAndSaysItsLevel() {
        showNested()
        assertTrue(top("folder-row-5") < top("pinned-row-3"))
        assertTrue(top("pinned-row-3") < top("folder-row-20"))
        assertTrue(top("folder-row-20") < top("pinned-row-21"))
        assertTrue(top("pinned-row-21") < top("folder-row-6"))
        // One indent, two steps of the 8dp grid, in at each level. The forced tablet size scales
        // the density a little on a phone, so each step is checked to within 1.5dp.
        val step = leftOf("Clients") - leftOf("Work")
        assertEquals(FOLDER_INDENT.value, step.value, 1.5f)
        assertEquals(FOLDER_INDENT.value, (leftOf("Alpha") - leftOf("Board")).value, 1.5f)
        // TalkBack hears the level below the top.
        folder(work).assert(state("Showing its Tabs"))
        folder(clients).assert(state("Showing its Tabs, level 2"))
        pin(board).assert(state("Open, level 2"))
        pin(alpha).assert(state("Closed, level 3"))
        // A Tab in Clients is listed after Alpha, at Alpha's level.
        assertTrue(top("pinned-row-21") < top("tab-row-17"))
        assertTrue(top("tab-row-17") < top("folder-row-6"))
        compose.onNodeWithTag("tab-row-17").assert(state("Level 3"))
        // TalkBack reads the tree as it shows: each Folder, then what it holds, level by level.
        compose.assertSpokenInOrder("Work", "Board", "Clients", "Alpha", "Brief", "Reading")
        assertEquals(leftOf("Alpha").value, leftOf("Brief").value, 1.5f)
        // Collapsed, the outer Folder counts every Pinned Tab in it, at every level, and its Folders' Tabs.
        items = listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(nested.copy(collapsed = true)), PinnedItem.Group(reading))
        compose.waitForIdle()
        folder(work).assertTextContains("3")
    }

    @Test
    fun aFolderMovesIntoAnotherAndGetsAFolderInsideFromItsMenu() {
        showNested()
        folder(reading).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-move").performClick()
        // Folders in Folders are offered by their path.
        compose.onNodeWithContentDescription("Work, Clients").performClick()
        assertEquals(listOf<Pair<Folder, Folder?>>(reading to clients), movedFolders)

        // A Folder is never offered a place in itself or under itself.
        folder(work).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-move").performClick()
        compose.onNodeWithContentDescription("Work, Clients").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()

        folder(clients).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-new-inside").performClick()
        compose.onNodeWithTag("name-field").performTextReplacement("Alpha Co")
        compose.onNodeWithTag("confirm-name").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        Espresso.closeSoftKeyboard()
        compose.waitUntil(10_000) { addedInside.isNotEmpty() }
        assertEquals(listOf("Alpha Co" to clients), addedInside)
    }

    @Test
    fun aFolderDroppedOnAFolderGoesInAndOneDraggedOutGoesUpALevel() {
        showNested()
        // Reading sits right below Work's last row, the Tab Brief: taken up to Work's row.
        folder(reading).holdAndDrag(top("folder-row-5") - top("folder-row-6"))
        assertEquals(listOf<Pair<Folder, Folder?>>(reading to nested), movedFolders)

        // Clients, with Alpha and Brief under it, dragged below Work's last row leaves Work for the top level.
        folder(clients).holdAndDrag(top("folder-row-6") - top("folder-row-20") + 12.dp)
        assertEquals(clients to null, movedFolders.last())
        assertEquals(emptyList<List<PinnedItem>>(), reorderedTop)
    }

    @Test
    fun anOpenFolderWithNothingInItSaysHowToFillIt() {
        items = listOf(PinnedItem.Group(Folder(8, "Empty one")))
        show(TABLET_LANDSCAPE, all = listOf(news))
        // Any Tab goes into a Folder, not only a Pinned Tab, so the hint names any Tab.
        compose.onNodeWithText("Nothing here yet. Hold a Tab and choose \"Move to Folder…\".").assertExists()
    }

    @Test
    fun aTabWithAWebPageIsPinnedFromItsRow() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("tab-row-11").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-pin").performClick()
        assertEquals(listOf(news), pinnedTabs)

        compose.onNodeWithTag("tab-row-11").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-close").performClick()
        assertEquals(listOf(TabId(11)), closed)

        // A new Tab has no page to pin.
        compose.onNodeWithTag("tab-row-13").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-pin").assertDoesNotExist()
    }

    @Test
    fun onAPhoneTheTabOverviewListsThePinnedTabsAndOpeningOneLeavesIt() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-overview").assertExists()
        compose.onNodeWithText("Pinned").assertExists()
        // The other Tabs get their label once there is a Pinned section above them.
        compose.onNodeWithText("Tabs").assertExists()
        assertTrue(top("pinned-row-2") < top("tab-row-11"))

        pin(mail).performClick()
        assertEquals(listOf(mail), opened)
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()
    }

    @Test
    fun everyRowSharesTheListsLines() {
        show(TABLET_LANDSCAPE)
        // A tablet-sized window forced onto a phone's screen has pixels wider than 1dp.
        val pixel = 1.5f
        fun iconOf(row: String) =
            compose.onNode(hasTestTag("site-icon") and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val label = compose.onNodeWithText("Pinned").getUnclippedBoundsInRoot()
        val pinned = iconOf("pinned-row-1")
        val inFolder = iconOf("pinned-row-3")
        val ordinary = iconOf("tab-row-11")

        // Site marks start where the labels' text does, 16dp into the list. A Folder's are set in 16dp more.
        val list = compose.onNodeWithTag("tab-list").getUnclippedBoundsInRoot()
        assertEquals(16f, (pinned.left - list.left).value, pixel)
        assertEquals(pinned.left.value, label.left.value, pixel)
        assertEquals(pinned.left.value, ordinary.left.value, pixel)
        assertEquals(16f, (inFolder.left - pinned.left).value, pixel)
        assertEquals(20f, (pinned.right - pinned.left).value, pixel)

        // Close buttons, the new-Folder button and the new-Tab button share one column.
        val closePinned = closeButtonOf(docs).getUnclippedBoundsInRoot()
        val closeTab = compose.onNode(hasTestTag("close-tab") and hasAnyAncestor(hasTestTag("tab-row-11")), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val newFolder = compose.onNodeWithTag("new-folder").getUnclippedBoundsInRoot()
        val newTab = compose.onNodeWithTag("new-tab").getUnclippedBoundsInRoot()
        assertEquals(closeTab.right.value, closePinned.right.value, pixel)
        assertEquals(closeTab.right.value, newFolder.right.value, pixel)
        assertEquals(closeTab.right.value, newTab.right.value, pixel)

        // A Pinned Tab and a Folder take one line of text, a Tab two.
        fun height(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
        assertEquals(48f, height("pinned-row-1"), pixel)
        assertEquals(48f, height("folder-row-5"), pixel)
        assertEquals(56f, height("tab-row-11"), pixel)
    }

    @Test
    fun withCompactRowsEveryRowTakesOneLine() {
        compact = true
        show(TABLET_LANDSCAPE)
        fun height(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
        // A tablet-sized window forced onto a phone's screen has pixels wider than 1dp.
        val pixel = 1.5f
        assertEquals(32f, height("pinned-row-1"), pixel)
        assertEquals(32f, height("folder-row-5"), pixel)
        assertEquals(32f, height("tab-row-11"), pixel)
        // The site marks are smaller, and the section labels' buttons as low as the rows.
        val mark = compose.onNode(hasTestTag("site-icon") and hasAnyAncestor(hasTestTag("tab-row-11")), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(16f, (mark.bottom - mark.top).value, pixel)
        assertEquals(32f, compose.onNodeWithTag("new-tab").getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }, pixel)
        // A Tab says its title, and its site only with roomy rows.
        compose.onNodeWithText("News of the day").assertExists()
        compose.onNodeWithText("news.example.com").assertDoesNotExist()
        // The close buttons are still there, and still in one column.
        val closePinned = closeButtonOf(docs).getUnclippedBoundsInRoot()
        val closeTab = compose.onNode(hasTestTag("close-tab") and hasAnyAncestor(hasTestTag("tab-row-11")), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(closeTab.right.value, closePinned.right.value, pixel)
        // Each still a target WCAG 2.2 allows (2.5.8: 24dp at least), and as wide as Android's 48dp.
        assertTrue((closeTab.bottom - closeTab.top).value >= 24f && (closeTab.right - closeTab.left).value >= 48f - pixel)
        // Lower buttons, but their icons stay under the new-Tab button's: same center.
        val newTab = compose.onNodeWithTag("new-tab").getUnclippedBoundsInRoot()
        assertEquals((newTab.left + newTab.right).value / 2, (closeTab.left + closeTab.right).value / 2, pixel)
        closeButtonOf(docs).performClick()
        assertEquals(listOf(TabId(10)), closed)

        // Back to roomy rows, live.
        compact = false
        compose.waitForIdle()
        assertEquals(56f, height("tab-row-11"), pixel)
        compose.onNodeWithText("news.example.com").assertExists()
    }

    /** 2,000 bookmarks a browser's file brought, in a closed Folder as the import puts them at first, or loose at the top level. */
    private val imported = (0 until 2_000).map { Bookmark(1_000L + it, "https://site$it.example/", "Site $it", folderId = 99) }
    private val importedFolder = Folder(99, "Imported bookmarks", collapsed = true, items = imported.map { PinnedItem.Page(it) })

    /** Shows the 2,000 bookmarks as [shown] and says, in ms, how long the list took to show them. */
    private fun timed(label: String, shown: List<PinnedItem>): Long {
        val started = System.nanoTime()
        items = shown
        compose.waitForIdle()
        val ms = (System.nanoTime() - started) / 1_000_000
        android.util.Log.i("PinnedUiTest", "$label: $ms ms")
        return ms
    }

    private fun anImportInAClosedFolderLeavesTheTabsInView(size: DpSize, openList: () -> Unit) {
        items = emptyList()
        show(size)
        openList()
        val inFolder = timed("2000 bookmarks in a closed Folder, ${size.width}", listOf(PinnedItem.Group(importedFolder)))
        folder(importedFolder).assertExists()
        // The Tabs are right under it: no bookmark row is listed.
        compose.onNodeWithTag("tab-row-11").assertExists()
        compose.onNodeWithTag("pinned-row-1000").assertDoesNotExist()
        // Loose, they would push the Tabs out of the list's view.
        val loose = timed("2000 bookmarks loose, ${size.width}", imported.map { PinnedItem.Page(it.copy(folderId = null)) })
        compose.onNodeWithTag("pinned-row-1000").assertExists()
        compose.onNodeWithTag("tab-row-11").assertDoesNotExist()
        // A lazy list composes only what shows, so neither waits on the 2,000.
        assertTrue("$inFolder ms", inFolder < 2_000)
        assertTrue("$loose ms", loose < 2_000)
    }

    @Test
    fun twoThousandImportedBookmarksInAClosedFolderLeaveTheTabsInViewInTheSidebar() =
        anImportInAClosedFolderLeavesTheTabsInView(TABLET_LANDSCAPE) {}

    @Test
    fun twoThousandImportedBookmarksInAClosedFolderLeaveTheTabsInViewInTheTabOverview() =
        anImportInAClosedFolderLeavesTheTabsInView(PHONE_PORTRAIT) {
            compose.onNodeWithTag("tab-count").performClick()
            compose.onNodeWithTag("tab-overview").assertExists()
        }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }

    /** Shop is grouped in the open Work Folder, Essays in the collapsed Reading one (SPEC, "Tabs in Folders"). */
    private val shop = TestTabs.tab(14, "Shop", "https://shop.example.com/").copy(folderId = 5)
    private val essays = TestTabs.tab(15, "Essays", "https://essays.example.org/").copy(folderId = 6)
    private val withGrouped = listOf(docsTab, news, boardTab, empty, shop, essays)

    @Test
    fun aFoldersTabsAreListedUnderItAndClosedTogether() {
        show(TABLET_LANDSCAPE, all = withGrouped)
        assertTrue(top("folder-row-5") < top("tab-row-14"))
        assertTrue(top("pinned-row-3") < top("tab-row-14"))
        assertTrue(top("tab-row-14") < top("folder-row-6"))
        // A collapsed Folder hides its Tab and counts it with its Pinned Tabs.
        compose.onNodeWithTag("tab-row-15").assertDoesNotExist()
        folder(reading).assertTextContains("3")

        folder(work).performTouchInput { longClick() }
        compose.onNodeWithTag("folder-close-tabs").performClick()
        // Its own Tab and its Pinned Tab's open Tab; the bookmark stays.
        assertEquals(listOf(listOf(TabId(14), TabId(12))), closedTogether)
        assertEquals(emptyList<Folder>(), deletedFolders)

        // A Folder with no open Tab has nothing to close.
        items = listOf(PinnedItem.Group(Folder(8, "Empty one")))
        compose.onNodeWithTag("folder-row-8").performTouchInput { longClick() }
        compose.onNodeWithTag("folder-delete").assertExists()
        compose.onNodeWithTag("folder-close-tabs").assertDoesNotExist()
    }

    @Test
    fun aFoldersTabsMoveUpAndDownAmongThemselves() {
        val hotel = TestTabs.tab(16, "Hotel", "https://hotel.example.com/").copy(folderId = 5)
        show(TABLET_LANDSCAPE, all = withGrouped + hotel)
        assertTrue(top("tab-row-14") < top("tab-row-16"))
        // The first of the Folder's Tabs can only go down, the last only up.
        compose.onNodeWithTag("tab-row-14").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-up").assertDoesNotExist()
        Espresso.pressBack()
        compose.onNodeWithTag("tab-row-16").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-down").assertDoesNotExist()
        compose.onNodeWithTag("tab-up").performClick()
        assertEquals(listOf(listOf(TabId(16), TabId(14))), reorderedTabs)
    }

    @Test
    fun theShownTabStaysListedUnderItsCollapsedFolder() {
        show(TABLET_LANDSCAPE, all = listOf(docsTab, news.copy(selected = false), boardTab, empty, shop, essays.copy(selected = true)))
        // Collapsing hides a Folder's other rows, never the Tab on screen.
        compose.onNodeWithTag("tab-row-15").assertExists()
        assertTrue(top("folder-row-6") < top("tab-row-15"))
        compose.onNodeWithTag("pinned-row-${later.first().id}").assertDoesNotExist()
    }

    @Test
    fun theShownPinnedTabStaysListedUnderItsCollapsedFolderInTheSidebar() {
        // Article, in the collapsed Reading Folder, is open and on screen.
        val article = TestTabs.tab(17, "Article", "https://a.example.org/", selected = true, bookmarkId = 4)
        show(TABLET_LANDSCAPE, all = listOf(docsTab, news.copy(selected = false), boardTab, empty, article))
        pin(later[0]).assertExists().assertIsSelected()
        assertTrue(top("folder-row-6") < top("pinned-row-4"))
        // The Folder's other Pinned Tab stays hidden.
        compose.onNodeWithTag("pinned-row-7").assertDoesNotExist()
    }

    @Test
    fun theShownPinnedTabStaysListedUnderItsCollapsedFolderInTheTabOverview() {
        val article = TestTabs.tab(17, "Article", "https://a.example.org/", selected = true, bookmarkId = 4)
        show(PHONE_PORTRAIT, all = listOf(docsTab, news.copy(selected = false), boardTab, empty, article))
        compose.onNodeWithTag("tab-count").performClick()
        pin(later[0]).assertExists().assertIsSelected()
        assertTrue(top("folder-row-6") < top("pinned-row-4"))
        compose.onNodeWithTag("pinned-row-7").assertDoesNotExist()
    }

    @Test
    fun aTabGoesIntoAFolderAndOutOfItFromItsRow() {
        show(TABLET_LANDSCAPE, all = withGrouped)
        compose.onNodeWithTag("tab-row-11").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-folder").performClick()
        compose.onNodeWithTag("move-to-top").assertDoesNotExist()
        compose.onNodeWithTag("move-to-folder-5").performClick()
        assertEquals(listOf<Pair<TabId, Folder?>>(TabId(11) to work), movedTabs)

        compose.onNodeWithTag("tab-row-14").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-folder").performClick()
        compose.onNodeWithTag("move-to-folder-5").assertIsNotEnabled()
        compose.onNodeWithTag("move-to-top").performClick()
        assertEquals(TabId(14) to null, movedTabs.last())

        compose.onNodeWithTag("tab-row-11").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-folder").performClick()
        compose.onNodeWithTag("move-to-new-folder").performClick()
        compose.onNodeWithTag("name-field").performTextReplacement("Shopping")
        confirmName()
        assertEquals(listOf("Shopping" to TabId(11)), foldersWithTab)

        // A Pinned Tab's open Tab is in its bookmark's Folder already, and a Private Tab is never grouped.
        compose.onNodeWithTag("pinned-row-3").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-folder").assertDoesNotExist()
    }

    @Test
    fun aTabDroppedOnAFolderGoesInAndDraggedOutLeavesIt() {
        show(TABLET_LANDSCAPE, all = withGrouped)
        val toReading = top("folder-row-6") - top("tab-row-11")
        compose.onNodeWithTag("tab-row-11").holdAndDrag(toReading)
        assertEquals(listOf<Pair<TabId, Folder?>>(TabId(11) to reading), movedTabs)

        // Shop is the Work Folder's last row: two rows down is past the Folder.
        compose.onNodeWithTag("tab-row-14").holdAndDrag(110.dp)
        assertEquals(TabId(14) to null, movedTabs.last())
    }

    @Test
    fun aFoldersTabDroppedOnATabThatJoinedItSinceStaysInIt() {
        show(TABLET_LANDSCAPE, all = withGrouped)
        // Touched first, so its drag is already listening when the Folder changes.
        compose.onNodeWithTag("tab-row-14").performClick()
        val joined = TestTabs.tab(16, "Cart", "https://cart.example.com/").copy(folderId = 5)
        tabsNow = withGrouped + joined
        compose.waitForIdle()
        assertTrue(top("tab-row-14") < top("tab-row-16"))
        // Onto the Tab that joined: still inside the Folder.
        compose.onNodeWithTag("tab-row-14").holdAndDrag(50.dp)
        assertEquals(emptyList<Pair<TabId, Folder?>>(), movedTabs)
    }

    @Test
    fun onAPhoneTheTabOverviewListsAFoldersTabsUnderIt() {
        show(PHONE_PORTRAIT, all = withGrouped)
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-overview").assertExists()
        assertTrue(top("folder-row-5") < top("tab-row-14"))
        assertTrue(top("tab-row-14") < top("folder-row-6"))
        compose.onNodeWithTag("tab-row-15").assertDoesNotExist()
    }

    /** Trip holds only the open Tab Flights: it is listed with the Tabs, not under "Pinned" (SPEC, "Tabs in Folders"). */
    private val trip = Folder(9, "Trip")
    private val flights = TestTabs.tab(16, "Flights", "https://flights.example.com/").copy(folderId = 9)

    @Test
    fun aFolderOfOnlyTabsIsListedWithTheTabsInBothLayouts() {
        items = listOf(PinnedItem.Group(trip))
        show(TABLET_LANDSCAPE, all = listOf(news, empty, flights))
        compose.onNodeWithText("Pinned").assertDoesNotExist()
        assertTrue(top("new-tab") < top("folder-row-9"))
        assertTrue(top("folder-row-9") < top("tab-row-16"))
        assertTrue(top("tab-row-16") < top("tab-row-11"))

        // Beside Pinned Tabs it comes after them, below the Tabs label.
        items = listOf(PinnedItem.Group(trip), PinnedItem.Page(docs))
        compose.waitForIdle()
        compose.onNodeWithText("Pinned").assertExists()
        assertTrue(top("pinned-row-${docs.id}") < top("new-tab"))
        assertTrue(top("new-tab") < top("folder-row-9"))
    }

    @Test
    fun onAPhoneAFolderOfOnlyTabsIsListedWithTheTabs() {
        items = listOf(PinnedItem.Page(docs), PinnedItem.Group(trip))
        show(PHONE_PORTRAIT, all = listOf(docsTab, news, empty, flights))
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-overview").assertExists()
        assertTrue(top("pinned-row-${docs.id}") < compose.onNodeWithText("Tabs").getUnclippedBoundsInRoot().top)
        assertTrue(compose.onNodeWithText("Tabs").getUnclippedBoundsInRoot().top < top("folder-row-9"))
        assertTrue(top("folder-row-9") < top("tab-row-16"))
    }
}
