package app.jrny.browser.ui

import app.jrny.browser.IdleReport
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.hasEditableText
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.ProfilePages
import app.jrny.browser.library.Visit
import app.jrny.browser.profile.ProfileId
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
 * The Start Page in the place of a Tab without a web page, in the Bottom Bar and the Sidebar
 * layouts: what it shows for a Profile, for a Private Tab and before anything is pinned or
 * visited, and what choosing on it asks for. What it lists is StartPageTest's; what a Pinned Tab
 * chosen there does to the Tabs is PinnedRepositoryTest's.
 */
@RunWith(AndroidJUnit4::class)
class StartPageUiTest {

    @get:Rule
    val compose = createComposeRule()

    /** A Tab that has loaded nothing, so it shows the Start Page. */
    private lateinit var tab: Tab

    private val docs = Bookmark(1, "https://docs.example.com/", "Docs")
    private val mail = Bookmark(2, "https://mail.example.com/", "Mail")
    private val board = Bookmark(3, "https://board.example.com/", "Board", folderId = 5)
    private val work = Folder(5, "Work", items = listOf(PinnedItem.Page(board)))

    private val empty = TestTabs.tab(1, selected = true)
    private val private = SavedTab(TabId(-1), TestProfiles.personal.id, url = null, title = "", scrollY = 0, selected = true, isPrivate = true)

    private var pinned by mutableStateOf<List<PinnedItem>>(emptyList())
    private var visits by mutableStateOf<List<Visit>>(emptyList())
    /** The Start Page's pages as the browser hands them over; by default the shown Profile's [pinned] and [visits]. */
    private var pages by mutableStateOf<(() -> ProfilePages?)>({ ProfilePages(TestProfiles.personal.id, pinned, visits) })
    private val openedHere = mutableListOf<Bookmark>()
    /** How the person answered the offer to hide cookie notices, while it is made. */
    private var cookieOffer by mutableStateOf<((Boolean) -> Unit)?>(null)
    private val cookieAnswers = mutableListOf<Boolean>()
    /** How the person answered the offer to turn on "Check for new versions", while it is made. */
    private var updateOffer by mutableStateOf<((Boolean) -> Unit)?>(null)
    private val updateAnswers = mutableListOf<Boolean>()
    private val opened = mutableListOf<Bookmark>()
    private val unpinned = mutableListOf<Bookmark>()
    private val renamed = mutableListOf<Pair<Bookmark, String>>()
    private val removed = mutableListOf<Visit>()
    private val collapsed = mutableListOf<Pair<Folder, Boolean>>()

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-start-page-ui")))
        }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private var windowSize by mutableStateOf(PHONE_PORTRAIT)
    private var shown by mutableStateOf(empty)
    private var appDensity = 1f

    /**
     * Shows the window at [size] with [selected] as the shown Tab. An empty Tab puts the keyboard
     * up for an address, which a tablet-sized window forced onto a phone's screen has no room
     * for, so it is put away.
     */
    /** The person's Profiles. */
    private var profiles = listOf(TestProfiles.personal, TestProfiles.work)

    private fun show(size: DpSize, selected: SavedTab = empty) {
        windowSize = size
        shown = selected
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(windowSize)) {
                // A forced size larger than the screen lowers the density, so sizes are checked in this one.
                appDensity = LocalDensity.current.density
                JrnyTheme {
                    BrowserWindow(
                        tab,
                        TestTabs.ui(
                            all = listOf(shown),
                            selected = shown,
                            pins = PinsUi(
                                items = pinned,
                                open = { opened += it },
                                openHere = { openedHere += it },
                                unpin = { unpinned += it },
                                rename = { bookmark, name -> renamed += bookmark to name },
                                setCollapsed = { folder, hidden -> collapsed += folder to hidden },
                            ),
                        ),
                        TestProfiles.ui(all = profiles),
                        library = LibraryUi(visits = visits, deletePage = { removed += it }),
                        settings = SettingsUi(cookieOffer = cookieOffer, updateOffer = updateOffer),
                        startPagePages = pages(),
                    )
                }
            }
        }
        putKeyboardAway()
    }

    /**
     * Puts the keyboard away and waits for Compose. On Android 10 this wait sometimes never ends
     * after other classes ran, so a timeout reports what the window, the
     * keyboard and Compose were doing ([IdleReport]).
     */
    private fun putKeyboardAway() {
        try {
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
        } catch (e: androidx.test.espresso.IdlingResourceTimeoutException) {
            throw AssertionError(IdleReport.now(), e)
        }
    }

    private fun visit(id: Long, url: String, title: String) = Visit(id, url, title, visitedAt = 1_000 - id)

    private fun contains(text: String) = hasText(text, substring = true)

    @Test
    fun anEmptyTabShowsTheStartPageWithItsProfileAndAnEmptyAddressField() {
        show(PHONE_PORTRAIT)
        listOf(PHONE_PORTRAIT, TABLET_LANDSCAPE).forEach { size ->
            windowSize = size
            putKeyboardAway()
            compose.onNodeWithTag("start-page").assertIsDisplayed()
            compose.onNodeWithTag("start-page-profile").assert(contains("Personal"))
            compose.onNodeWithTag("address").assert(hasEditableText(""))
        }
    }

    @Test
    fun withNothingPinnedAndNoHistoryItSaysHowToStart() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-page-first-run").assertIsDisplayed()
        compose.onNodeWithTag("start-page-first-run").assert(contains("Pin Tab"))
        compose.onNodeWithTag("start-page-pinned").assertDoesNotExist()
        compose.onNodeWithTag("start-page-recent").assertDoesNotExist()
        // A second Profile already exists, so how to add one isn't news.
        compose.onNodeWithTag("start-page-first-run").assert(contains("Personal is a Profile"))
        compose.onNodeWithTag("start-page-first-run").assert(!contains("add another Profile"))
    }

    @Test
    fun withOneProfileTheFirstNoteSaysHowToAddAnother() {
        profiles = listOf(TestProfiles.personal)
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-page-first-run").assert(contains("add another Profile"))
    }

    @Test
    fun pinnedTabsShowAsTilesWithEachFolderUnderItsName() {
        pinned = listOf(PinnedItem.Page(docs), PinnedItem.Page(mail), PinnedItem.Group(work))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-page-first-run").assertDoesNotExist()
        compose.onNodeWithTag("start-tile-1").assert(contains("Docs"))
        compose.onNodeWithTag("start-tile-2").assert(contains("Mail"))
        compose.onNodeWithTag("start-page-folder-5").assert(contains("Work"))
        // A heading, as "Pinned" is, so TalkBack's headings reach each Folder.
        compose.onNodeWithTag("start-page-folder-5").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        // The Folder's name sits above its tiles.
        val folderLabel = compose.onNodeWithTag("start-page-folder-5").getUnclippedBoundsInRoot()
        assertTrue(compose.onNodeWithTag("start-tile-3").getUnclippedBoundsInRoot().top >= folderLabel.bottom)
        // Each tile has its site's mark: the letter, until the Profile keeps the site's icon.
        val tile = SemanticsMatcher("a tile") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("start-tile-") == true }
        assertEquals(3, compose.onAllNodes(hasTestTag("site-icon") and hasAnyAncestor(tile), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** A closed Folder of 300 imported bookmarks shows one row, so "Recent" stays in view; "Show all" opens it. */
    @Test
    fun aClosedFolderShowsOneRowAndShowAllOpensIt() {
        val imported = Folder(50, "Imported bookmarks", collapsed = true, items = (100L until 400L).map { PinnedItem.Page(Bookmark(it, "https://site$it.example.com/", "Site $it", folderId = 50)) })
        pinned = listOf(PinnedItem.Page(docs), PinnedItem.Group(imported))
        visits = listOf(visit(1, "https://a.example/", "A"))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-page-folder-50").assert(contains("Imported bookmarks"))
        val tile = SemanticsMatcher("a tile of the Folder") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.let { tag -> tag.startsWith("start-tile-") && tag.removePrefix("start-tile-").toLong() >= 100 } == true }
        val shownTiles = compose.onAllNodes(tile).fetchSemanticsNodes().size
        assertTrue("one row: $shownTiles", shownTiles in 2..8)
        compose.onNodeWithTag("start-page-recent").assertIsDisplayed()
        compose.onNodeWithTag("start-page-open-folder-50").assertIsDisplayed().performClick()
        assertEquals(listOf(imported to false), collapsed)
    }

    @Test
    fun hundredsOfPinnedTabsComposeOnlyTheRowsOnScreen() {
        pinned = (1L..400L).map { PinnedItem.Page(Bookmark(it, "https://site$it.example.com/", "Site $it")) }
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-tile-1").assertIsDisplayed()
        val tile = SemanticsMatcher("a tile") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("start-tile-") == true }
        assertTrue(compose.onAllNodes(tile).fetchSemanticsNodes().size < 100)
        compose.onNodeWithTag("start-tile-400").assertDoesNotExist()
        compose.onNodeWithTag("start-page-list").performScrollToNode(hasTestTag("start-tile-400"))
        compose.onNodeWithTag("start-tile-400").assertIsDisplayed()
    }

    @Test
    fun choosingATileOpensThePinnedTabFromThisTab() {
        pinned = listOf(PinnedItem.Page(docs), PinnedItem.Group(work))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-tile-3").performScrollTo().performClick()
        assertEquals(listOf(board), openedHere)
        // Not as a new Tab, which would leave this empty one behind.
        assertEquals(emptyList<Bookmark>(), opened)
    }

    @Test
    fun recentListsEachPageOnceAndChoosingOneLoadsItHere() {
        val page = titled("recent")
        visits = listOf(visit(1, page, "Recent page"), visit(2, "https://news.example.com/", "News"), visit(3, page, "Recent page"))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-page-recent").assertIsDisplayed()
        compose.onNodeWithTag("start-recent-1").assertExists()
        compose.onNodeWithTag("start-recent-2").assertExists()
        compose.onNodeWithTag("start-recent-3").assertDoesNotExist()

        compose.onNodeWithTag("start-recent-1").performScrollTo().performClick()
        compose.waitUntil(15_000) { tab.url == page }
        compose.onNodeWithTag("start-page").assertDoesNotExist()
        compose.onNodeWithTag("page").assertExists()
    }

    @Test
    fun aHeldTileOffersItsPinnedTabsActionsAndAHeldRecentPageCanBeRemoved() {
        pinned = listOf(PinnedItem.Page(docs), PinnedItem.Page(mail))
        val news = visit(7, "https://news.example.com/", "News")
        visits = listOf(news)
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-tile-1").performTouchInput { longClick() }
        compose.onNodeWithTag("tile-unpin").performClick()
        assertEquals(listOf(docs), unpinned)
        // A hold opens the menu, not the bookmark.
        assertEquals(emptyList<Bookmark>(), openedHere)

        // A screen reader's long press opens it at once, named as more actions.
        compose.onNodeWithTag("start-tile-2").assert(SemanticsMatcher("names its menu") { it.config.getOrElseNullable(SemanticsActions.OnLongClick) { null }?.label == "More actions" })
        compose.onNodeWithTag("start-tile-2").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("tile-rename").performClick()
        compose.onNodeWithTag("name-field").performTextReplacement("Post")
        compose.onNodeWithTag("confirm-name").performClick()
        assertEquals(listOf(mail to "Post"), renamed)

        compose.onNodeWithTag("start-recent-7").performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithTag("recent-remove").performClick()
        assertEquals(listOf(news), removed)
        // Held, the page wasn't loaded.
        compose.onNodeWithTag("start-page").assertIsDisplayed()
    }

    @Test
    fun showAllOpensTheHistory() {
        visits = listOf(visit(1, "https://news.example.com/", "News"))
        show(PHONE_PORTRAIT)
        listOf(PHONE_PORTRAIT, TABLET_LANDSCAPE).forEach { size ->
            windowSize = size
            putKeyboardAway()
            compose.onNodeWithTag("start-page-show-history").performScrollTo().performClick()
            compose.onNodeWithTag("panel-History").assertIsDisplayed()
            compose.onNodeWithTag("close-panel").performClick()
            compose.onNodeWithTag("start-page").assertIsDisplayed()
        }
    }

    @Test
    fun theOfferToHideCookieNoticesGivesBothAnswersTheSameWeightAndGoesOnceAnswered() {
        cookieOffer = { cookieAnswers += it; cookieOffer = null }
        show(PHONE_PORTRAIT)
        listOf(PHONE_PORTRAIT, TABLET_LANDSCAPE).forEach { size ->
            windowSize = size
            putKeyboardAway()
            compose.onNodeWithTag("start-page-cookie-offer").assertIsDisplayed()
            compose.onNodeWithText("Hide cookie notices?").assertIsDisplayed()
            // Neither answer is the one the page leans to: the same kind of button, the same size.
            val hide = compose.onNodeWithTag("cookie-offer-hide").assertIsDisplayed().getUnclippedBoundsInRoot()
            val keep = compose.onNodeWithTag("cookie-offer-keep").assertIsDisplayed().getUnclippedBoundsInRoot()
            // Within a pixel, which the layout rounds one way or the other.
            assertEquals((hide.right - hide.left).value, (keep.right - keep.left).value, 1.5f)
            assertEquals((hide.bottom - hide.top).value, (keep.bottom - keep.top).value, 1.5f)
            // In whole pixels, which the layout rounds 48dp to at that density.
            val height = compose.onNodeWithTag("cookie-offer-hide").fetchSemanticsNode().size.height
            assertTrue("a 48dp target, not ${height / appDensity}dp", height >= 48f * appDensity - 1f)
        }
        compose.onNodeWithTag("cookie-offer-keep").performClick()
        compose.onNodeWithTag("start-page-cookie-offer").assertDoesNotExist()
        assertEquals(listOf(false), cookieAnswers)

        cookieOffer = { cookieAnswers += it; cookieOffer = null }
        compose.onNodeWithTag("cookie-offer-hide").performClick()
        assertEquals(listOf(false, true), cookieAnswers)
    }

    @Test
    fun theOfferToCheckForNewVersionsWaitsForTheCookieOfferAndGivesBothAnswersTheSameWeight() {
        cookieOffer = { cookieAnswers += it; cookieOffer = null }
        updateOffer = { updateAnswers += it; updateOffer = null }
        show(PHONE_PORTRAIT)
        // One question at a time: the cookie offer first.
        compose.onNodeWithTag("start-page-cookie-offer").assertIsDisplayed()
        compose.onNodeWithTag("start-page-update-offer").assertDoesNotExist()
        compose.onNodeWithTag("cookie-offer-keep").performClick()
        compose.onNodeWithTag("start-page-update-offer").assertIsDisplayed()
        compose.onNodeWithText("Hear of new versions?").assertIsDisplayed()
        compose.onNodeWithText("nothing about you or your pages", substring = true).assertIsDisplayed()
        // What "Don't check" costs: an old engine is told from its build date, after 3 weeks.
        compose.onNodeWithText("Without checks, Okapi tells you of security fixes only once its engine is over 3 weeks old.", substring = true).assertIsDisplayed()
        val no = compose.onNodeWithTag("update-offer-no").assertIsDisplayed().getUnclippedBoundsInRoot()
        val yes = compose.onNodeWithTag("update-offer-yes").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals((no.right - no.left).value, (yes.right - yes.left).value, 1.5f)
        assertEquals((no.bottom - no.top).value, (yes.bottom - yes.top).value, 1.5f)
        val height = compose.onNodeWithTag("update-offer-yes").fetchSemanticsNode().size.height
        assertTrue("a 48dp target, not ${height / appDensity}dp", height >= 48f * appDensity - 1f)
        compose.onNodeWithTag("update-offer-yes").performClick()
        compose.onNodeWithTag("start-page-update-offer").assertDoesNotExist()
        assertEquals(listOf(true), updateAnswers)
    }

    @Test
    fun aPrivateTabMakesNoOfferToCheckForNewVersions() {
        updateOffer = { updateAnswers += it }
        show(PHONE_PORTRAIT, selected = private)
        compose.onNodeWithTag("start-page-private").assertIsDisplayed()
        compose.onNodeWithTag("start-page-update-offer").assertDoesNotExist()
    }

    @Test
    fun aPrivateTabMakesNoOfferToHideCookieNotices() {
        cookieOffer = { cookieAnswers += it }
        show(PHONE_PORTRAIT, selected = private)
        compose.onNodeWithTag("start-page-private").assertIsDisplayed()
        compose.onNodeWithTag("start-page-cookie-offer").assertDoesNotExist()
    }

    @Test
    fun aPrivateTabSaysWhatItKeepsAndShowsNoneOfTheProfilesPages() {
        pinned = listOf(PinnedItem.Page(docs))
        visits = listOf(visit(1, "https://news.example.com/", "News"))
        show(PHONE_PORTRAIT, selected = private)
        compose.onNodeWithTag("start-page-private").assertIsDisplayed()
        compose.onNodeWithTag("start-page-private").assert(contains("history"))
        // A Private Tab's fields never reach the password manager, and the person is told before they need it.
        compose.onNodeWithTag("start-page-private").assert(contains("password manager doesn't fill"))
        compose.onNodeWithTag("start-page-private-mark", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("start-page-pinned").assertDoesNotExist()
        compose.onNodeWithTag("start-page-recent").assertDoesNotExist()
        compose.onNodeWithText("News").assertDoesNotExist()
    }

    @Test
    fun inTheSidebarLayoutTheStartPageTakesThePagesPlaceBesideTheSidebar() {
        pinned = listOf(PinnedItem.Page(docs))
        show(TABLET_LANDSCAPE)
        val sidebar = compose.onNodeWithTag("sidebar").getUnclippedBoundsInRoot()
        val start = compose.onNodeWithTag("start-page").getUnclippedBoundsInRoot()
        assertTrue("the Start Page starts at ${start.left}, the Sidebar ends at ${sidebar.right}", start.left >= sidebar.right)
        compose.onNodeWithTag("start-tile-1").assertIsDisplayed()
    }

    @Test
    fun anotherProfilesPagesAreNotShownAndNothingFlashesWhileTheyLoad() {
        pinned = listOf(PinnedItem.Page(docs))
        visits = listOf(visit(1, "https://news.example.com/", "News"))
        // Still the Work Profile's, a moment after switching to Personal.
        pages = { ProfilePages(TestProfiles.work.id, pinned, visits) }
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("start-page-profile").assert(contains("Personal"))
        compose.onNodeWithTag("start-page-pinned").assertDoesNotExist()
        compose.onNodeWithTag("start-page-recent").assertDoesNotExist()
        compose.onNodeWithTag("start-page-first-run").assertDoesNotExist()

        // Not loaded yet: no first-run note either.
        pages = { null }
        compose.waitForIdle()
        compose.onNodeWithTag("start-page-first-run").assertDoesNotExist()

        pages = { ProfilePages(TestProfiles.personal.id, pinned, visits) }
        compose.onNodeWithTag("start-tile-1").assertExists()
        compose.onNodeWithTag("start-recent-1").assertExists()
    }

    @Test
    fun thePageUnderTheStartPageIsHiddenFromAScreenReader() {
        show(PHONE_PORTRAIT)
        compose.runOnIdle { assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, SessionViews.viewOf(tab.session)!!.importantForAccessibility) }
        compose.runOnUiThread { tab.load(titled("one")) }
        compose.waitUntil(15_000) { tab.url == titled("one") }
        compose.onNodeWithTag("start-page").assertDoesNotExist()
        compose.runOnIdle { assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, SessionViews.viewOf(tab.session)!!.importantForAccessibility) }
    }

    @Test
    fun aTabWithAPageShowsThePageNotTheStartPage() {
        compose.runOnUiThread { tab.load(titled("one")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" }
        show(PHONE_PORTRAIT, selected = TestTabs.one)
        compose.onNodeWithTag("start-page").assertDoesNotExist()
        compose.onNodeWithTag("page").assertExists()
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
