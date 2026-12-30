package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.library.AddressChange
import app.jrny.browser.library.HistoryRange
import app.jrny.browser.TestPages.titled
import app.jrny.browser.TestServer
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.Visit
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The history and bookmarks panels, and bookmarking from the page menu. */
@RunWith(AndroidJUnit4::class)
class LibraryUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val server = TestServer(mapOf("/start" to "<title>Start</title>", "/news" to "<title>News</title>", "/mail" to "<title>Mail</title>"))
    private var visits by mutableStateOf(emptyList<Visit>())
    private var bookmarks by mutableStateOf(emptyList<Bookmark>())
    private val toggled = mutableListOf<Pair<String, String>>()
    private val deletedVisits = mutableListOf<Visit>()
    private val deletedBookmarks = mutableListOf<Bookmark>()
    private val cleared = mutableListOf<HistoryRange>()
    private val deletedPages = mutableListOf<Visit>()
    private val openedPinned = mutableListOf<Bookmark>()
    private var folders by mutableStateOf(emptyList<Folder>())
    private var incomingLink by mutableStateOf(false)
    private var otherTabs by mutableStateOf(emptyList<app.jrny.browser.sync.DeviceTabs>())

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-library")))
        }
        // A Tab with a page: an empty one focuses the address field, and the keyboard that opens
        // squeezes a tablet-sized window forced onto a phone's screen.
        load("/start", "Start")
        visits = listOf(
            Visit(2, server.url("/mail"), "Mail", visitedAt = 1_700_000_100_000),
            Visit(1, server.url("/news"), "", visitedAt = 1_700_000_000_000),
        )
        bookmarks = listOf(Bookmark(5, server.url("/news"), "News"))
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    private fun load(path: String, title: String) {
        compose.runOnUiThread { tab.load(server.url(path)) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
    }

    private fun show(size: DpSize) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(
                        incomingLink = incomingLink,
                        pins = PinsUi(items = folders.map { PinnedItem.Group(it) }, open = { openedPinned += it }),
                    ),
                    TestProfiles.ui(),
                    LibraryUi(
                        visits = visits,
                        bookmarks = bookmarks,
                        toggleBookmark = { url, title -> toggled += url to title },
                        deleteBookmark = { deletedBookmarks += it },
                        deleteVisits = { deletedVisits += it },
                        deletePage = { deletedPages += it },
                        clearHistory = { cleared += it },
                        otherTabs = otherTabs,
                    ),
                )
            }
        }
    }

    private fun openFromMenu(item: String) {
        compose.onNodeWithTag("page-menu").performClick()
        // The menu is longer than a phone: the item may need to be scrolled to.
        compose.onNodeWithTag(item).performScrollTo().performClick()
    }

    @Test
    fun thePageMenuBookmarksThePageAndSaysWhenItAlreadyIs() {
        load("/mail", "Mail")
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithContentDescription("Bookmark this page").assertExists()
        compose.onNodeWithTag("menu-bookmark").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf(server.url("/mail") to "Mail"), toggled)

        bookmarks = bookmarks + Bookmark(6, server.url("/mail"), "Mail")
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithContentDescription("Remove bookmark").assertExists()
    }

    @Test
    fun aPageThatIsNotAWebPageCantBeBookmarked() {
        compose.runOnUiThread { tab.load(titled("local")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "local navigate" }
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-bookmark").assertIsNotEnabled()
    }

    @Test
    fun onATabletTheHistoryTakesThePagesPlaceBesideTheSidebar() {
        show(TABLET_LANDSCAPE)
        openFromMenu("menu-history")
        compose.onNodeWithTag("panel-History").assertExists()
        compose.onNodeWithTag("sidebar").assertExists()
        compose.onNodeWithTag("page").assertDoesNotExist()
        // A visit without a title shows its site; one with a title shows both.
        compose.onNodeWithText("Mail").assertExists()
        val site = server.url("/news").removePrefix("http://").substringBefore(':')
        val inPanel = hasText(site, substring = true) and hasAnyAncestor(hasTestTag("panel-History"))
        assertEquals(2, compose.onAllNodes(inPanel).fetchSemanticsNodes().size)

        compose.onNodeWithTag("close-panel").performClick()
        compose.onNodeWithTag("panel-History").assertDoesNotExist()
        compose.onNodeWithTag("page").assertExists()
    }

    @Test
    fun onAPhoneTheHistoryFillsTheScreenAndBackClosesIt() {
        show(PHONE_PORTRAIT)
        openFromMenu("menu-history")
        compose.onNodeWithTag("panel-History").assertExists()
        compose.onNodeWithTag("bottom-bar").assertDoesNotExist()
        compose.onNodeWithTag("address").assertDoesNotExist()

        Espresso.pressBack()
        compose.onNodeWithTag("panel-History").assertDoesNotExist()
        compose.onNodeWithTag("bottom-bar").assertExists()
    }

    @Test
    fun choosingAVisitOpensItInTheTabAndClosesThePanel() {
        show(TABLET_LANDSCAPE)
        openFromMenu("menu-history")
        compose.onNodeWithText("Mail").performClick()
        compose.onNodeWithTag("panel-History").assertDoesNotExist()
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == server.url("/mail") && tab.title == "Mail" }
    }

    /** Two devices of one name, as a phone set up again beside its old file, say when each synced. */
    @Test
    fun twoDevicesOfOneNameAreToldApartByWhenTheySynced() {
        val now = System.currentTimeMillis()
        otherTabs = listOf(
            app.jrny.browser.sync.DeviceTabs("Tablet", now - 60L * 60 * 1000, listOf(app.jrny.browser.sync.OtherTab(server.url("/news"), "News"))),
            app.jrny.browser.sync.DeviceTabs("Tablet", now - 3L * 24 * 60 * 60 * 1000, listOf(app.jrny.browser.sync.OtherTab(server.url("/mail"), "Old mail"))),
        )
        show(PHONE_PORTRAIT)
        openFromMenu("menu-history")
        val headings = compose.onAllNodesWithTag("other-tabs-heading")
        headings.assertCountEquals(2)
        headings[0].assert(hasText("Tabs on Tablet, synced 1 hour ago"))
        headings[1].assert(hasText("Tabs on Tablet, synced 3 days ago"))
    }

    @Test
    fun theTabsOpenOnAnotherDeviceShowAboveTheHistoryAndOpenInTheTab() {
        otherTabs = listOf(app.jrny.browser.sync.DeviceTabs("Tablet", 1_700_000_000_000, listOf(app.jrny.browser.sync.OtherTab(server.url("/news"), "News"))))
        show(PHONE_PORTRAIT)
        openFromMenu("menu-history")
        compose.onNodeWithTag("other-tabs-heading").assert(hasText("Tabs on Tablet"))
        // Searching shows visits only.
        compose.onNodeWithTag("history-search").performTextReplacement("Mail")
        compose.onNodeWithTag("other-tabs-heading").assertDoesNotExist()
        compose.onNodeWithTag("history-search").performTextReplacement("")
        compose.onNodeWithText("News").performClick()
        compose.onNodeWithTag("panel-History").assertDoesNotExist()
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == server.url("/news") }
    }

    @Test
    fun aVisitCanBeRemovedAndClearingAsksFirst() {
        show(PHONE_PORTRAIT)
        openFromMenu("menu-history")
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Remove Mail from history").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Remove Mail from history").performClick()
        compose.onNodeWithText("Remove this visit").performClick()
        assertEquals(listOf(visits[0]), deletedVisits)
        compose.onNodeWithContentDescription("Remove Mail from history").performClick()
        compose.onNodeWithText("Remove every visit to this page").performClick()
        assertEquals(listOf(visits[0]), deletedPages)
        assertEquals(listOf(visits[0]), deletedVisits)

        // Everything at first, as before there was a choice.
        compose.onNodeWithTag("clear-history").performClick()
        compose.onNodeWithText("Clear the history of Personal?").assertExists()
        compose.onNodeWithTag("range-Everything").assertIsSelected()
        // It says what the open pages lose as they load again.
        compose.onNodeWithTag("clear-history-pages-note").performScrollTo()
            .assertTextContains("without their Back and Forward pages", substring = true)
            .assertTextContains("Sound, video, calls and uploads in them stop.", substring = true)
        assertEquals(emptyList<HistoryRange>(), cleared)
        compose.onNodeWithTag("confirm-clear-history").performClick()
        compose.onNodeWithTag("clear-history").performClick()
        compose.onNodeWithText("Today and yesterday").performClick()
        compose.onNodeWithTag("confirm-clear-history").performClick()
        assertEquals(listOf(HistoryRange.Everything, HistoryRange.TodayAndYesterday), cleared)
    }

    @Test
    fun theBookmarksPanelOpensAndRemovesBookmarks() {
        show(TABLET_LANDSCAPE)
        openFromMenu("menu-bookmarks")
        compose.onNodeWithTag("panel-Bookmarks").assertExists()
        compose.onNodeWithContentDescription("Remove the bookmark News").performClick()
        assertEquals(listOf(bookmarks[0]), deletedBookmarks)

        // A bookmark opens as its Pinned Tab. The page in the shown Tab stays.
        compose.onNodeWithText("News").performClick()
        compose.onNodeWithTag("panel-Bookmarks").assertDoesNotExist()
        assertEquals(listOf(bookmarks[0]), openedPinned)
        assertEquals(server.url("/start"), tab.url)
    }

    @Test
    fun theBookmarksPanelListsEachFolderUnderItsName() {
        val mail = Bookmark(6, server.url("/mail"), "Mail", folderId = 9)
        bookmarks = bookmarks + mail + Bookmark(7, server.url("/start"), "Start", folderId = 404)
        folders = listOf(Folder(9, "Every morning", items = listOf(PinnedItem.Page(mail))))
        show(PHONE_PORTRAIT)
        openFromMenu("menu-bookmarks")

        // The bookmarks outside a Folder come first, one whose Folder is gone among them.
        val news = compose.onNodeWithText("News").fetchSemanticsNode().boundsInRoot.top
        val start = compose.onNodeWithText("Start").fetchSemanticsNode().boundsInRoot.top
        val folder = compose.onNodeWithTag("bookmark-folder").assertTextEquals("Every morning").fetchSemanticsNode().boundsInRoot.top
        val inFolder = compose.onNodeWithText("Mail").fetchSemanticsNode().boundsInRoot.top
        assertTrue("News $news, Start $start, folder $folder, Mail $inFolder", news < start && start < folder && folder < inFolder)
    }

    @Test
    fun theBookmarksPanelListsAFolderInAFolderUnderItsPathAndMovesAFolder() {
        val mail = Bookmark(6, server.url("/mail"), "Mail", folderId = 9)
        val alpha = Bookmark(7, server.url("/start"), "Alpha", folderId = 10)
        val clients = Folder(10, "Clients", items = listOf(PinnedItem.Page(alpha)), parentId = 9)
        val morning = Folder(9, "Every morning", items = listOf(PinnedItem.Page(mail), PinnedItem.Group(clients)))
        val later = Folder(11, "Later")
        val moved = mutableListOf<Pair<Folder, Folder?>>()
        val all = bookmarks + mail + alpha
        compose.setContent {
            JrnyTheme {
                LibraryPanel(
                    panel = Panel.Bookmarks,
                    library = LibraryUi(bookmarks = all),
                    profileName = "Personal",
                    onOpen = {},
                    onClose = {},
                    pins = PinsUi(items = listOf(PinnedItem.Group(morning), PinnedItem.Group(later)), moveFolder = { f, into -> moved += f to into }),
                )
            }
        }
        // Each Folder's own bookmarks under it, then the Folders in it under their paths.
        fun topOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        assertTrue(topOf("Every morning") < topOf("Mail"))
        assertTrue(topOf("Mail") < topOf("Every morning / Clients"))
        assertTrue(topOf("Every morning / Clients") < topOf("Alpha"))
        assertTrue(topOf("Alpha") < topOf("Later"))

        compose.onNodeWithContentDescription("Edit the Folder Later").performClick()
        compose.onNodeWithTag("folder-move").performClick()
        compose.onNodeWithTag("move-to-folder-10").performClick()
        assertEquals(listOf<Pair<Folder, Folder?>>(later to clients), moved)
    }

    /** Held, a bookmark starts a selection; the picked ones move to a Folder or go together, and the picks outlive a rebuilt window. */
    @Test
    fun severalBookmarksArePickedThenMovedOrDeletedTogether() {
        val inbox = Bookmark(6, server.url("/mail"), "Inbox")
        val manual = Bookmark(7, "https://docs.example/manual", "Manual")
        val all = listOf(Bookmark(5, server.url("/news"), "News"), inbox, manual)
        val deleted = mutableListOf<List<Bookmark>>()
        val moved = mutableListOf<Pair<Bookmark, Folder?>>()
        val morning = Folder(9, "Every morning")
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            JrnyTheme {
                LibraryPanel(
                    panel = Panel.Bookmarks,
                    library = LibraryUi(bookmarks = all, deleteBookmarks = { deleted += it }),
                    profileName = "Personal",
                    onOpen = {},
                    onClose = {},
                    pins = PinsUi(items = listOf(PinnedItem.Group(morning)), move = { b, f -> moved += b to f }),
                )
            }
        }
        fun row(title: String) = compose.onNode(hasTestTag("panel-row") and hasText(title))
        val on = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On)
        val off = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off)
        row("Inbox").performTouchInput { longClick() }
        compose.onNodeWithTag("row-select-bookmarks").performClick()
        row("Inbox").assert(on)
        row("Manual").performClick()
        compose.onNodeWithTag("bookmarks-selected").assertTextEquals("Bookmarks selected: 2")

        restoration.emulateSavedInstanceStateRestore()
        row("Inbox").assert(on)
        row("Manual").assert(on)
        row("News").assert(off)

        compose.onNodeWithTag("move-selected-bookmarks").performClick()
        compose.onNodeWithTag("move-to-folder-9").performClick()
        assertEquals(listOf(inbox to morning, manual to morning), moved)
        // Moving ends the selection.
        compose.onNodeWithTag("bookmark-selection-bar").assertDoesNotExist()

        row("News").performTouchInput { longClick() }
        compose.onNodeWithTag("row-select-bookmarks").performClick()
        compose.onNodeWithTag("select-all-bookmarks").performClick()
        compose.onNodeWithTag("bookmarks-selected").assertTextEquals("Bookmarks selected: 3")
        compose.onNodeWithTag("delete-selected-bookmarks").performClick()
        assertEquals(listOf(all), deleted)
        compose.onNodeWithTag("bookmark-selection-bar").assertDoesNotExist()
    }

    @Test
    fun theBookmarksPanelFindsBookmarksByNameOrAddress() {
        bookmarks = bookmarks + Bookmark(6, server.url("/mail"), "Inbox") + Bookmark(7, "https://docs.example/manual", "Manual")
        show(PHONE_PORTRAIT)
        openFromMenu("menu-bookmarks")
        compose.onNodeWithTag("bookmark-search").performTextReplacement("INBOX")
        compose.onNodeWithText("Inbox").assertExists()
        compose.onNodeWithText("News").assertDoesNotExist()
        compose.onNodeWithTag("bookmark-search").performTextReplacement("docs.example")
        compose.onNodeWithText("Manual").assertExists()
        compose.onNodeWithText("Inbox").assertDoesNotExist()
        compose.onNodeWithTag("bookmark-search").performTextReplacement("nothing like it")
        compose.onNodeWithText("No bookmark in this Profile matches.").assertExists()
    }

    @Test
    fun aBookmarkIsRenamedAndMovedFromTheBookmarksPanel() {
        val renamed = mutableListOf<Pair<Bookmark, String>>()
        val moved = mutableListOf<Pair<Bookmark, Folder?>>()
        folders = listOf(Folder(9, "Every morning"))
        compose.setContent {
            JrnyTheme {
                LibraryPanel(
                    panel = Panel.Bookmarks,
                    library = LibraryUi(bookmarks = bookmarks),
                    profileName = "Personal",
                    onOpen = {},
                    onClose = {},
                    pins = PinsUi(items = folders.map { PinnedItem.Group(it) }, rename = { b, name -> renamed += b to name }, move = { b, f -> moved += b to f }),
                )
            }
        }
        compose.onNodeWithContentDescription("Edit the bookmark News").performClick()
        compose.onNodeWithTag("bookmark-rename").performClick()
        compose.onNodeWithTag("name-field").performTextReplacement("Morning news")
        compose.onNodeWithTag("confirm-name").performClick()
        assertEquals(listOf(bookmarks[0] to "Morning news"), renamed)

        compose.onNodeWithContentDescription("Edit the bookmark News").performClick()
        compose.onNodeWithTag("bookmark-move").performClick()
        compose.onNodeWithTag("move-to-folder-9").performClick()
        assertEquals(listOf(bookmarks[0] to folders[0]), moved)
    }

    @Test
    fun aBookmarksAddressIsEditedAndItsFolderRenamedOrDeletedFromTheBookmarksPanel() {
        val addressed = mutableListOf<Pair<Bookmark, String>>()
        val renamedFolders = mutableListOf<Pair<Folder, String>>()
        val deletedFolders = mutableListOf<Folder>()
        folders = listOf(Folder(9, "Every morning", items = listOf(PinnedItem.Page(bookmarks[0]))))
        compose.setContent {
            JrnyTheme {
                LibraryPanel(
                    panel = Panel.Bookmarks,
                    library = LibraryUi(bookmarks = bookmarks),
                    profileName = "Personal",
                    onOpen = {},
                    onClose = {},
                    pins = PinsUi(
                        items = folders.map { PinnedItem.Group(it) },
                        setAddress = { b, typed ->
                            addressed += b to typed
                            if (typed.contains("taken")) AddressChange.AlreadyBookmarked else AddressChange.Done
                        },
                        renameFolder = { f, name -> renamedFolders += f to name },
                        deleteFolder = { deletedFolders += it },
                    ),
                )
            }
        }
        compose.onNodeWithContentDescription("Edit the bookmark News").performClick()
        compose.onNodeWithTag("bookmark-address").performClick()
        // Text the address field would search for isn't taken.
        compose.onNodeWithTag("address-field").performTextReplacement("morning news")
        compose.onNodeWithText("Enter a web address, such as example.com.").assertExists()
        compose.onNodeWithTag("confirm-address").assertIsNotEnabled()
        compose.onNodeWithTag("address-field").performTextReplacement("taken.example")
        compose.onNodeWithTag("confirm-address").performClick()
        compose.onNodeWithText("This Profile already has a bookmark of this address.").assertExists()
        compose.onNodeWithTag("address-field").performTextReplacement("news.example/today")
        compose.onNodeWithTag("confirm-address").performClick()
        compose.onNodeWithTag("address-dialog").assertDoesNotExist()
        assertEquals(listOf("taken.example", "news.example/today"), addressed.map { it.second })

        compose.onNodeWithContentDescription("Edit the Folder Every morning").performClick()
        compose.onNodeWithTag("folder-rename").performClick()
        compose.onNodeWithTag("name-field").performTextReplacement("Mornings")
        compose.onNodeWithTag("confirm-name").performClick()
        assertEquals(listOf(folders[0] to "Mornings"), renamedFolders)
        compose.onNodeWithContentDescription("Edit the Folder Every morning").performClick()
        compose.onNodeWithTag("folder-delete").performClick()
        assertEquals(folders, deletedFolders)
    }

    @Test
    fun aLinkFromAnotherAppClosesThePanelSoItsPageShows() {
        show(PHONE_PORTRAIT)
        openFromMenu("menu-history")
        compose.onNodeWithTag("panel-History").assertExists()

        incomingLink = true
        compose.onNodeWithTag("panel-History").assertDoesNotExist()
        compose.onNodeWithTag("page").assertExists()
        compose.onNodeWithTag("incoming-link-prompt").assertExists()
    }

    @Test
    fun emptyListsSayWhatWillShowThere() {
        visits = emptyList()
        bookmarks = emptyList()
        show(PHONE_PORTRAIT)
        openFromMenu("menu-history")
        compose.onNodeWithText("Pages you visit in this Profile show here.").assertExists()
        compose.onNodeWithTag("clear-history").assertDoesNotExist()
        compose.onNodeWithTag("close-panel").performClick()
        openFromMenu("menu-bookmarks")
        compose.onNodeWithText("Pages you bookmark or pin in this Profile show here.").assertExists()
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
