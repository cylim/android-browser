package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.LayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.then
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import app.jrny.browser.settings.Suggestion
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.address.WebAddress
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import app.jrny.browser.TestServer
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertContentDescriptionEquals

/** The Sidebar's Tab list and the Bottom Bar's Tab count, swipe and Tab Overview. */
@RunWith(AndroidJUnit4::class)
class TabsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val selected = mutableListOf<TabId>()
    private val closed = mutableListOf<TabId>()
    private val opened = mutableListOf<Unit>()
    private var incomingLink by mutableStateOf(false)
    private val reordered = mutableListOf<List<TabId>>()

    private val news = TestTabs.tab(1, "News of the day", "https://news.example.com/today")
    private val mail = TestTabs.tab(2, "Inbox", "https://mail.example.com/", selected = true)
    private val empty = TestTabs.tab(3)

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-tabs-ui")))
            tab.load(titled("one"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(size: DpSize, all: List<SavedTab> = listOf(news, mail, empty)) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(all, selectedIds = selected, closed = closed, opened = opened, incomingLink = incomingLink, reordered = reordered),
                    TestProfiles.ui(),
                )
            }
        }
    }

    private fun row(tab: SavedTab) = compose.onNodeWithTag("tab-row-${tab.id.value}")

    @Test
    fun theSidebarListsTheTabsWithTheSelectedOneMarked() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithText("News of the day").assertExists()
        compose.onNodeWithText("news.example.com").assertExists()
        compose.onNodeWithText("New Tab").assertExists()
        row(mail).assertIsSelected()
        row(news).assertIsNotSelected()
    }

    /**
     * Five hundred Tabs: the list composes only the rows on screen, reaches the last one, and a
     * drag still moves a row past the next.
     */
    @Test
    fun fiveHundredTabsComposeOnlyTheRowsOnScreenAndStillMove() {
        val many = (1L..500L).map { TestTabs.tab(it, "Page $it", "https://site$it.example.com/", selected = it == 1L) }
        show(TABLET_LANDSCAPE, many)
        row(many[0]).assertExists()
        val rows = SemanticsMatcher("a Tab's row") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("tab-row-") == true }
        val composed = compose.onAllNodes(rows).fetchSemanticsNodes().size
        assertTrue("$composed rows composed", composed in 1..60)
        row(many[499]).assertDoesNotExist()
        compose.onNodeWithTag("tab-list").performScrollToNode(hasTestTag("tab-row-500"))
        row(many[499]).assertIsDisplayed()
        assertTrue(compose.onAllNodes(rows).fetchSemanticsNodes().size <= 60)

        compose.onNodeWithTag("tab-list").performScrollToNode(hasTestTag("tab-row-1"))
        row(many[1]).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) { moveBy(Offset(0f, 60.dp.toPx() / 10)) }
            up()
        }
        assertEquals(listOf(many[0].id, many[2].id, many[1].id), reordered.last().take(3))
        assertEquals(500, reordered.last().size)
    }

    /**
     * With another browser window open, a row's and a card's menu offers "Move to <Profile> in the other window"
     * for a Tab with an address. It asks the Move's question, with that window's Profile to choose.
     */
    @Test
    fun aTabsMenuMovesItToTheOtherWindowWhileOneIsOpen() {
        val work = TestProfiles.work
        val moved = mutableListOf<Pair<List<TabId>, app.jrny.browser.profile.Profile>>()
        var other by mutableStateOf<app.jrny.browser.profile.Profile?>(work)
        var grid by mutableStateOf(false)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(if (grid) PHONE_PORTRAIT else TABLET_LANDSCAPE)) {
                JrnyTheme {
                    BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty), grid = grid, movedTabs = moved, otherWindow = other), TestProfiles.ui())
                }
            }
        }
        row(news).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-other-window").assertTextEquals("Move to ${work.name} in the other window").performClick()
        // One Profile can take it: the question names it and keeps the Move's warning.
        compose.onNodeWithText("Move to ${work.name}?").assertExists()
        compose.onNodeWithText("Unsaved form input will be lost.", substring = true).assertExists()
        compose.onNodeWithTag("profile-picker").assertDoesNotExist()
        assertEquals(emptyList<Any>(), moved)
        compose.onNodeWithTag("move-other-window-confirm").assertTextEquals("Move").performClick()
        assertEquals(listOf(listOf(news.id) to work), moved)
        compose.onNodeWithTag("move-other-window-dialog").assertDoesNotExist()
        // A New Tab has no address to carry.
        row(empty).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-other-window").assertDoesNotExist()
        compose.onNodeWithTag("tab-close").assertExists()
        Espresso.pressBack()

        other = null
        row(news).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-other-window").assertDoesNotExist()
        Espresso.pressBack()

        other = work
        grid = true
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-card-${mail.id.value}").performTouchInput { longClick() }
        compose.onNodeWithTag("tab-other-window").performClick()
        compose.onNodeWithTag("move-other-window-confirm").performClick()
        assertEquals(listOf(mail.id) to work, moved.last())
    }

    @Test
    fun whileTheOtherWindowShowsThisProfileATabsMenuMovesItThereWithoutAsking() {
        val toWindow = mutableListOf<TabId>()
        val private = SavedTab(TabId(-4), TestProfiles.personal.id, "https://private.example/", "Private", scrollY = 0, selected = false, isPrivate = true)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty, private), otherWindow = TestProfiles.personal, movedToWindow = toWindow), TestProfiles.ui())
                }
            }
        }
        row(news).performTouchInput { longClick() }
        // The page goes as it is, so nothing is lost and nothing is asked.
        compose.onNodeWithTag("tab-other-window").assertTextEquals("Move to the other window").performClick()
        compose.onNodeWithTag("move-other-window-dialog").assertDoesNotExist()
        assertEquals(listOf(news.id), toWindow)
        // A New Tab and a Private Tab go too: neither loads again under another Profile.
        row(empty).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-other-window").performClick()
        row(private).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-other-window").performClick()
        assertEquals(listOf(news.id, empty.id, private.id), toWindow)
    }

    @Test
    fun aTabMovesDownFromItsMenuOrWhenDraggedPastTheNextOne() {
        show(TABLET_LANDSCAPE)
        row(news).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-up").assertDoesNotExist()
        compose.onNodeWithTag("tab-down").performClick()
        assertEquals(listOf(listOf(mail.id, news.id, empty.id)), reordered)

        row(mail).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) { moveBy(Offset(0f, 60.dp.toPx() / 10)) }
            up()
        }
        assertEquals(listOf(news.id, empty.id, mail.id), reordered.last())
        // The hold was a drag, so no menu opened.
        compose.onNodeWithTag("tab-down").assertDoesNotExist()
    }

    @Test
    fun tabsNotShownFor14DaysGatherUnderInactiveAndCloseTogether() {
        val old = TestTabs.tab(4, "Old news", "https://old.example.com/", shownAt = System.currentTimeMillis() - 15L * 24 * 60 * 60 * 1000)
        val closedInactive = mutableListOf<List<TabId>>()
        var inactiveOn by mutableStateOf(true)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    BrowserWindow(tab, TestTabs.ui(listOf(news, mail, old), selectedIds = selected, inactiveTabs = inactiveOn, closedInactive = closedInactive), TestProfiles.ui())
                }
            }
        }
        compose.onNodeWithText("Inactive · 1 Tab").assertExists()
        row(old).assertDoesNotExist()
        compose.onNodeWithTag("inactive-label").performClick()
        row(old).assertExists()
        row(old).performClick()
        assertEquals(listOf(old.id), selected)

        compose.onNodeWithTag("close-inactive").performClick()
        assertEquals(listOf(listOf(old.id)), closedInactive)

        // Turned off, every Tab is an ordinary one again.
        inactiveOn = false
        compose.onNodeWithTag("inactive-label").assertDoesNotExist()
        row(old).assertExists()
    }

    @Test
    fun aScreenReadersLongPressOffersMoveUpAndMoveDown() {
        show(TABLET_LANDSCAPE)
        row(empty).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("tab-down").assertDoesNotExist()
        compose.onNodeWithTag("tab-up").performClick()
        assertEquals(listOf(listOf(news.id, empty.id, mail.id)), reordered)
    }

    @Test
    fun theSidebarSelectsClosesAndOpensTabs() {
        show(TABLET_LANDSCAPE)
        row(news).performClick()
        assertEquals(listOf(news.id), selected)

        compose.onNodeWithContentDescription("Close Inbox").performClick()
        assertEquals(listOf(mail.id), closed)

        compose.onNodeWithTag("new-tab").performClick()
        assertEquals(1, opened.size)
    }

    @Test
    fun theBottomBarShowsTheTabCountAndOpensTheOverview() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithContentDescription("Show all 3 Tabs").assertExists()
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()

        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-overview").assertExists()
        compose.onNodeWithText("3 Tabs").assertExists()
        row(mail).assertIsSelected()
        // Nothing of the page or the bar is left underneath to focus or to read out.
        compose.onNodeWithTag("address").assertDoesNotExist()
        compose.onNodeWithTag("page").assertDoesNotExist()
        compose.onNodeWithTag("tab-count").assertDoesNotExist()

        // Choosing a Tab selects it and goes back to the page.
        row(news).performClick()
        assertEquals(listOf(news.id), selected)
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()
    }

    /**
     * From 8 Tabs on, the list has a field that finds Tabs by title and site, in the layout of
     * [size]: the Sidebar's list, or the Tab Overview's.
     */
    /**
     * Types [text] in the Tab list's search field, in its place, and puts the keyboard away: a
     * tablet-sized window forced onto a phone's screen has no room for the list beside it.
     */
    private fun search(text: String) {
        compose.onNodeWithTag("tab-search").performTextReplacement(text)
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
    }

    private fun searchTabs(size: DpSize) {
        val many = (11L..15L).map { TestTabs.tab(it, "Page $it", "https://site$it.example.org/") }
        var all by mutableStateOf(listOf(news, mail, empty) + many.drop(1))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(all, selectedIds = selected), TestProfiles.ui()) }
            }
        }
        if (size == PHONE_PORTRAIT) compose.onNodeWithTag("tab-count").performClick()
        // Under 8 Tabs, no field.
        compose.onNodeWithTag("tab-search").assertDoesNotExist()
        all = listOf(news, mail, empty) + many

        search("inbox")
        row(mail).assertExists()
        row(news).assertDoesNotExist()
        search("news.example")
        row(news).assertExists()
        row(mail).assertDoesNotExist()
        search("nothing like it")
        compose.onNodeWithTag("no-matching-tabs").assertExists()
        // Cleared, every Tab is back.
        compose.onNodeWithTag("tab-search-clear").performClick()
        row(news).assertExists()
        row(mail).assertExists()

        // A Tab found is chosen like any other.
        search("site13")
        row(many[2]).performClick()
        assertEquals(listOf(many[2].id), selected)
    }

    @Test
    fun anOpenTabSuggestedInTheAddressFieldIsShownNotLoadedAgain() {
        val offered = Suggestion("News of the day", news.url, Suggestion.Kind.OpenTab, news.id)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty), selectedIds = selected), TestProfiles.ui(), suggest = { _, _ -> listOf(offered) }) }
            }
        }
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("address").performTextReplacement("news")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Switch to Tab · news.example.com").assertExists()
        compose.onNodeWithTag("suggestion").performClick()
        assertEquals(listOf(news.id), selected)
        assertEquals(titled("one"), tab.url)
        compose.onNodeWithTag("suggestions").assertDoesNotExist()
    }

    @Test
    fun theSidebarsTabListCanBeSearched() = searchTabs(TABLET_LANDSCAPE)

    @Test
    fun theTabOverviewCanBeSearched() = searchTabs(PHONE_PORTRAIT)

    @Test
    fun theSidebarsTabSearchStaysWithItsProfile() = searchStaysWithItsProfile(TABLET_LANDSCAPE)

    @Test
    fun theTabOverviewsSearchStaysWithItsProfile() = searchStaysWithItsProfile(PHONE_PORTRAIT)

    /**
     * What was typed to find a Profile's Tabs stays with it, in the layout of [size]: another
     * Profile's list starts with an empty field. Back in a Profile with too few Tabs for the
     * field, it is gone.
     */
    private fun searchStaysWithItsProfile(size: DpSize) {
        val personal = listOf(news, mail, empty) + (11L..15L).map { TestTabs.tab(it, "Page $it", "https://site$it.example.org/") }
        val work = (21L..28L).map { TestTabs.tab(it, "Work $it", "https://work$it.example.org/", selected = it == 21L).copy(profileId = TestProfiles.work.id) }
        var tabs by mutableStateOf(personal)
        var active by mutableStateOf(TestProfiles.personal)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(tabs, selectedIds = selected), TestProfiles.ui(active = active)) }
            }
        }
        if (size == PHONE_PORTRAIT) compose.onNodeWithTag("tab-count").performClick()
        search("inbox")
        row(news).assertDoesNotExist()

        compose.runOnIdle { tabs = work; active = TestProfiles.work }
        compose.onNodeWithTag("tab-search").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString("")))
        // The first of Work's Tabs: on a phone forced to the tablet's size, the status bar takes more
        // of the height and the list's last rows aren't composed.
        row(work[0]).assertExists()

        compose.runOnIdle { tabs = listOf(news, mail, empty); active = TestProfiles.personal }
        compose.onNodeWithTag("tab-search").assertDoesNotExist()
        row(news).assertExists()
    }

    @Test
    fun tabSearchFindsNoPrivateTabWhileANormalTabShows() {
        // Private Tabs may be locked while a normal Tab shows: their titles stay out of the search.
        val secret = TestTabs.tab(-1, "Secret plans", "https://secret.example.org/").copy(isPrivate = true)
        val many = (11L..16L).map { TestTabs.tab(it, "Page $it", "https://site$it.example.org/") }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(news, mail, secret) + many, selectedIds = selected), TestProfiles.ui()) }
            }
        }
        search("secret")
        compose.onNodeWithTag("no-matching-tabs").assertExists()
        compose.onNodeWithText("Secret plans", substring = true).assertDoesNotExist()
    }

    @Test
    fun theOverviewClosesTabsOpensOneAndGoesBack() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("tab-count").performClick()
        row(news).onChildren().filterToOne(hasTestTag("close-tab")).performClick()
        assertEquals(listOf(news.id), closed)
        compose.onNodeWithTag("tab-overview").assertExists()

        // Back leaves the overview.
        Espresso.pressBack()
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()

        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("close-overview").performClick()
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()

        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("new-tab").performClick()
        assertEquals(1, opened.size)
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()
    }

    @Test
    fun aLinkFromAnotherAppClosesTheOverviewSoItsPageShows() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-overview").assertExists()

        incomingLink = true
        compose.onNodeWithTag("tab-overview").assertDoesNotExist()
        compose.onNodeWithTag("page").assertExists()
    }

    @Test
    fun swipingAlongTheBottomBarSwitchesTabs() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("bottom-bar").performTouchInput { swipeLeft() }
        assertEquals(listOf(empty.id), selected)
        compose.onNodeWithTag("bottom-bar").performTouchInput { swipeRight() }
        assertEquals(listOf(empty.id, news.id), selected)
    }

    @Test
    fun aSwipeThatStartsOnTheAddressFieldSwitchesTabs() {
        // Long enough that the field's text could scroll, which must not eat the swipe.
        compose.runOnUiThread { tab.load(titled("a page with a long address ".repeat(4))) }
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("address").performTouchInput { swipeLeft() }
        assertEquals(listOf(empty.id), selected)
        compose.onNodeWithTag("address").assertIsNotFocused()
    }

    @Test
    fun swipingFollowsTheListSoAPinnedTabComesBeforeTheOtherTabsAndInactiveOnesAreSkipped() {
        val first = TestTabs.tab(1, "News", "https://news.example.com/", selected = true)
        val old = TestTabs.tab(2, "Old", "https://old.example.com/", shownAt = 0)
        val last = TestTabs.tab(3, "Mail", "https://mail.example.com/")
        // Opened last, so saved last, but listed first, under "Pinned".
        val pinned = TestTabs.tab(4, "Pinned", "https://pin.example.com/", bookmarkId = 30)
        val pins = PinsUi(items = listOf(app.jrny.browser.library.PinnedItem.Page(app.jrny.browser.library.Bookmark(30, "https://pin.example.com/", "Pinned"))))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme {
                    BrowserWindow(tab, TestTabs.ui(listOf(old, first, last, pinned), selectedIds = selected, pins = pins, inactiveTabs = true), TestProfiles.ui())
                }
            }
        }
        // Toward the previous Tab: the Pinned Tab above, not the Inactive Tab saved before it.
        compose.onNodeWithTag("bottom-bar").performTouchInput { swipeRight() }
        assertEquals(listOf(pinned.id), selected)
        compose.onNodeWithTag("bottom-bar").performTouchInput { swipeLeft() }
        assertEquals(listOf(pinned.id, last.id), selected)
    }

    @Test
    fun fiveHundredTabsComposeOnlyTheRowsInViewAndOpenWithTheSelectedOneInView() {
        val many = (1L..500L).map { TestTabs.tab(it, "Page $it", "https://site$it.example.com/", selected = it == 480L) }
        var size by mutableStateOf(TABLET_LANDSCAPE)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(many, selectedIds = selected), TestProfiles.ui()) }
            }
        }
        for (each in listOf(TABLET_LANDSCAPE, PHONE_PORTRAIT)) {
            compose.runOnIdle { size = each }
            if (each == PHONE_PORTRAIT) compose.onNodeWithTag("tab-count").performClick()
            compose.onNodeWithTag("tab-row-480").assertIsDisplayed().assertIsSelected()
            val rows = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("a Tab row") { node ->
                node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null }?.startsWith("tab-row-") == true
            }).fetchSemanticsNodes().size
            assertTrue("$rows rows composed", rows in 1..60)
            compose.onNodeWithTag("tab-row-1").assertDoesNotExist()
        }
    }

    @Test
    fun swipingPastTheLastTabDoesNothing() {
        show(PHONE_PORTRAIT, all = listOf(news, mail))
        compose.onNodeWithTag("bottom-bar").performTouchInput { swipeLeft() }
        assertEquals(emptyList<TabId>(), selected)
    }

    @Test
    fun theTabCountStaysInItsSquareAtTheLargestFontSize() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT) then DeviceConfigurationOverride.FontScale(2f)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui((1L..23L).map { TestTabs.tab(it, "Tab $it", selected = it == 1L) }), TestProfiles.ui()) }
            }
        }
        val square = compose.onNodeWithTag("tab-count-number", useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        square.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        // Both digits, on one line, none cut off.
        assertEquals(2, results.single().getLineEnd(0))
        assertEquals(false, results.single().didOverflowHeight)
    }

    /** TalkBack said "Show 1 Tab. Button. 1": the label names the number, so the digit is not read again. */
    @Test
    fun theTabCountIsReadOnceByItsLabel() {
        compose.setContent { JrnyTheme { TabCountButton(1, onClick = {}) } }
        compose.onNodeWithTag("tab-count").assert(androidx.compose.ui.test.hasContentDescription("Show 1 Tab"))
        val digit = compose.onNodeWithTag("tab-count-number", useUnmergedTree = true).fetchSemanticsNode().config
        assertTrue(androidx.compose.ui.semantics.SemanticsProperties.HideFromAccessibility in digit)
    }

    @Test
    fun theSelectedRowIsRingedNotOnlyTinted() {
        show(TABLET_LANDSCAPE)
        compose.waitForIdle()
        // The ring's color differs from the card's at the row's edge.
        val bitmap = row(mail).captureToImage().asAndroidBitmap()
        val edge = bitmap.getPixel(bitmap.width / 2, 1)
        val inside = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        assertNotEquals(inside, edge)
    }

    private val many = (1L..40L).map { TestTabs.tab(it, "Tab number $it", "https://site$it.example.com/", selected = it == 35L) }

    @Test
    fun theOverviewOpensWithTheSelectedTabInView() {
        show(PHONE_PORTRAIT, all = many)
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("tab-row-35").assertIsDisplayed()
    }

    @Test
    fun theSidebarScrollsToATabSelectedOutOfView() {
        var all by mutableStateOf(many.map { it.copy(selected = it.id.value == 1L) })
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(all), TestProfiles.ui()) }
            }
        }
        compose.onNodeWithTag("tab-row-1").assertIsDisplayed()
        // A new Tab at the end of the list, as the + button opens one.
        all = many.map { it.copy(selected = false) } + TestTabs.tab(41, "The new one", selected = true)
        compose.waitForIdle()
        compose.onNodeWithTag("tab-row-41").assertIsDisplayed()
    }

    @Test
    fun aTabSwipedAwayInTheOverviewCloses() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("tab-count").performClick()
        row(news).performTouchInput { swipeLeft() }
        compose.waitUntil(5_000) { closed == listOf(news.id) }
    }

    @Test
    fun closeAllTabsAsksFirst() = closeAllTabsAsksFirst(PHONE_PORTRAIT)

    /** The Sidebar's menu beside its "Tabs" label has "Close all Tabs" too, as the Tab Overview's has. */
    @Test
    fun closeAllTabsInTheSidebarAsksFirst() = closeAllTabsAsksFirst(TABLET_LANDSCAPE)

    private fun closeAllTabsAsksFirst(size: DpSize) {
        val closedAll = mutableListOf<Unit>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty), closedAll = closedAll), TestProfiles.ui()) }
            }
        }
        if (size == PHONE_PORTRAIT) {
            compose.onNodeWithTag("tab-count").performClick()
            compose.onNodeWithTag("overview-menu").performClick()
        } else {
            compose.onNodeWithTag("sidebar-tabs-menu").assertHasClickAction().performClick()
        }
        compose.onNodeWithTag("close-all-tabs").performClick()
        compose.onNodeWithText("Close all 3 Tabs?").assertExists()
        assertEquals(0, closedAll.size)
        compose.onNodeWithTag("confirm-close-all-tabs").performClick()
        assertEquals(1, closedAll.size)
    }

    @Test
    fun closePrivateTabsClosesOnlyThemInTheTabOverview() = closePrivateTabsClosesOnlyThem(PHONE_PORTRAIT)

    @Test
    fun closePrivateTabsClosesOnlyThemInTheSidebar() = closePrivateTabsClosesOnlyThem(TABLET_LANDSCAPE)

    private fun closePrivateTabsClosesOnlyThem(size: DpSize) {
        val closedTogether = mutableListOf<List<TabId>>()
        val secret = TestTabs.tab(-7, "Secret", "https://secret.example.com/").copy(isPrivate = true)
        var all by mutableStateOf(listOf(news, mail, empty))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(all, closedInactive = closedTogether), TestProfiles.ui()) }
            }
        }
        fun openMenu() = if (size == PHONE_PORTRAIT) {
            if (compose.onAllNodesWithTag("tab-overview").fetchSemanticsNodes().isEmpty()) compose.onNodeWithTag("tab-count").performClick()
            compose.onNodeWithTag("overview-menu").performClick()
        } else {
            compose.onNodeWithTag("sidebar-tabs-menu").performClick()
        }
        // Without Private Tabs there is nothing to offer.
        openMenu()
        compose.onNodeWithTag("close-private-tabs").assertDoesNotExist()
        Espresso.pressBack()
        all = listOf(news, mail, empty, secret)
        compose.waitForIdle()
        openMenu()
        compose.onNodeWithTag("close-private-tabs").performClick()
        // Through the path of Tabs closed together, so the shown one is replaced; the others stay.
        assertEquals(listOf(listOf(secret.id)), closedTogether)
    }

    @Test
    fun inARightToLeftLanguageSwipingRightGoesToTheNextTab() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT) then DeviceConfigurationOverride.LayoutDirection(LayoutDirection.Rtl)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty), selectedIds = selected), TestProfiles.ui()) }
            }
        }
        compose.onNodeWithTag("bottom-bar").performTouchInput { swipeRight() }
        assertEquals(listOf(empty.id), selected)
    }

    @Test
    fun theGridShowsEachTabsPreviewButAPrivateTabsOnlyWhileAPrivateTabShows() {
        // A page that fills the screen with one color, so its picture can be told from a blank one.
        TestServer(mapOf("/red" to "<title>Red</title><body style=\"margin:0;background:#ff0000;height:3000px\">")).use { server ->
            val url = server.url("/red")
            compose.runOnUiThread { tab.load(url) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "Red" }
            val red = mail.copy(url = url, title = "Red")
            val secret = TestTabs.tab(-5, "Secret plans", "https://secret.example.org/").copy(isPrivate = true)
            val kept = mutableMapOf<TabId, androidx.compose.ui.graphics.ImageBitmap>()
            val taken = mutableListOf<Pair<TabId, String>>()
            val picked = mutableListOf<Boolean>()
            var shownTabs by mutableStateOf(listOf(news, red, secret))
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                    JrnyTheme {
                        BrowserWindow(
                            tab,
                            TestTabs.ui(
                                shownTabs,
                                selectedIds = selected,
                                closed = closed,
                                grid = true,
                                setGrid = { picked += it },
                                // Every Tab has the same preview here, the Private Tab too, to see which the grid shows.
                                preview = { kept[red.id] },
                                keepPreview = { saved, address, image ->
                                    taken += saved.id to address
                                    kept[saved.id] = image
                                },
                            ),
                            TestProfiles.ui(),
                        )
                    }
                }
            }
            // A second after the page has loaded, its picture is taken.
            compose.mainClock.advanceTimeBy(1_500)
            compose.waitUntil(10_000) { kept.isNotEmpty() }
            compose.onNodeWithTag("tab-count").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("tab-grid").fetchSemanticsNodes().isNotEmpty() }
            val image = kept.getValue(red.id).asAndroidBitmap()
            // Scaled to a card, and of the page: red.
            assertEquals(256, image.width)
            val pixel = image.getPixel(image.width / 2, image.height / 2)
            assertTrue("not red: ${Integer.toHexString(pixel)}", android.graphics.Color.red(pixel) > 200 && android.graphics.Color.green(pixel) < 60)
            assertEquals(red.id to url, taken.first())
            compose.onNodeWithTag("tab-card-${red.id.value}").assertIsSelected()
            // A screen reader hears the card's title, its site and its place.
            val spoken = compose.onNodeWithTag("tab-card-${red.id.value}").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
            assertTrue(spoken, spoken.contains(WebAddress.hostOf(url)) && Regex("\\d+ of \\d+").containsMatchIn(spoken))
            compose.onNode(hasTestTag("tab-preview") and hasAnyAncestor(hasTestTag("tab-card-${red.id.value}")), useUnmergedTree = true).assertExists()
            // A normal Tab shows, so the Private Tab is neither named nor pictured.
            compose.onNodeWithText("Secret plans").assertDoesNotExist()
            compose.onAllNodesWithTag("tab-preview", useUnmergedTree = true).assertCountEquals(2)

            // The toggle picks the list again, and the choice is the setting's.
            compose.onNodeWithTag("tab-grid-toggle").performClick()
            assertEquals(listOf(false), picked)

            // Its close button closes a Tab; choosing a card shows it.
            compose.onNode(hasTestTag("close-tab") and hasAnyAncestor(hasTestTag("tab-card-${news.id.value}")), useUnmergedTree = true).performClick()
            assertEquals(listOf(news.id), closed)
            compose.onNodeWithTag("tab-card-${secret.id.value}").performClick()
            assertEquals(listOf(secret.id), selected)

            // While a Private Tab shows, the window can't be captured: its card is named and pictured.
            shownTabs = listOf(red.copy(selected = false), secret.copy(selected = true))
            compose.onNodeWithTag("tab-count").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("tab-grid").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Secret plans").assertExists()
            compose.onAllNodesWithTag("tab-preview", useUnmergedTree = true).assertCountEquals(2)
        }
    }

    /** The list, too, takes the shown page's picture as it opens, so the grid turned on in it pictures that Tab. */
    @Test
    fun theListTakesTheShownPagesPictureForTheGridTurnedOnInIt() {
        TestServer(mapOf("/red" to "<title>Red</title><body style=\"margin:0;background:#ff0000;height:3000px\">")).use { server ->
            val url = server.url("/red")
            compose.runOnUiThread { tab.load(url) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "Red" }
            val red = mail.copy(url = url, title = "Red")
            val taken = mutableListOf<Pair<TabId, String>>()
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                    JrnyTheme {
                        BrowserWindow(tab, TestTabs.ui(listOf(news, red), grid = false, keepPreview = { saved, address, _ -> taken += saved.id to address }), TestProfiles.ui())
                    }
                }
            }
            // With the list chosen no picture is taken after a load.
            compose.mainClock.advanceTimeBy(1_500)
            compose.waitForIdle()
            assertEquals(emptyList<Pair<TabId, String>>(), taken)
            // The engine draws the page's first frame a moment after it loads: a picture needs one.
            Thread.sleep(2_000)
            compose.onNodeWithTag("tab-count").performClick()
            compose.waitUntil(5_000) { taken.isNotEmpty() }
            assertEquals(listOf(red.id to url), taken)
        }
    }

    /** Shows the Bottom Bar with the Tab Overview's grid chosen, in [direction]. */
    private fun showGrid(ui: TabsUi, direction: LayoutDirection = LayoutDirection.Ltr) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT) then DeviceConfigurationOverride.LayoutDirection(direction)) {
            JrnyTheme { BrowserWindow(tab, ui, TestProfiles.ui()) }
        }
    }

    private fun card(tab: SavedTab) = compose.onNodeWithTag("tab-card-${tab.id.value}")

    @Test
    fun aGridCardSwipesAwayOpensTheRowsMenuAndMovesByItsMenuOrByDragging() {
        val pinned = mutableListOf<TabId>()
        showGrid(TestTabs.ui(listOf(news, mail, empty), closed = closed, reordered = reordered, grid = true, pins = PinsUi(pin = { pinned += it.id })))
        compose.onNodeWithTag("tab-count").performClick()
        // Held, a card opens the menu a row has, with left and right for the grid.
        card(mail).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-right").assertExists()
        compose.onNodeWithTag("tab-select").assertExists()
        compose.onNodeWithTag("tab-left").performClick()
        assertEquals(listOf(mail.id, news.id, empty.id), reordered.last())
        // A screen reader's long press opens it at once.
        card(news).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("tab-left").assertDoesNotExist()
        compose.onNodeWithTag("tab-pin").performClick()
        assertEquals(listOf(news.id), pinned)

        // Held and dragged onto the first card, the third takes its place, and no menu opens.
        val from = card(empty).fetchSemanticsNode().boundsInRoot.center
        val to = card(news).fetchSemanticsNode().boundsInRoot.center
        card(empty).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy((to - from) / 20f) }
            up()
        }
        assertEquals(listOf(empty.id, news.id, mail.id), reordered.last())
        compose.onNodeWithTag("tab-select").assertDoesNotExist()

        // Swiped sideways, a card closes.
        card(mail).performTouchInput { swipeLeft() }
        compose.waitUntil(5_000) { closed == listOf(mail.id) }
    }

    @Test
    fun inARightToLeftLanguageAGridCardsMoveLeftGoesOnTowardTheEnd() {
        showGrid(TestTabs.ui(listOf(news, mail, empty), reordered = reordered, grid = true), LayoutDirection.Rtl)
        compose.onNodeWithTag("tab-count").performClick()
        // The second card sits to the left of the first, so left is onward.
        assertTrue(card(mail).fetchSemanticsNode().boundsInRoot.left < card(news).fetchSemanticsNode().boundsInRoot.left)
        card(mail).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-left").performClick()
        assertEquals(listOf(news.id, empty.id, mail.id), reordered.last())
    }

    @Test
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    fun severalTabsPickedInTheOverviewCloseTogetherAndBackStopsSelecting() {
        val closedTogether = mutableListOf<List<TabId>>()
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty), selectedIds = selected, closedInactive = closedTogether), TestProfiles.ui()) }
            }
        }
        compose.onNodeWithTag("tab-count").performClick()
        compose.onNodeWithTag("overview-menu").performClick()
        compose.onNodeWithTag("select-tabs").performClick()
        // Each row is a checkbox now, which a tap or the keyboard's Enter ticks, and nothing is shown.
        row(news).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        row(news).performClick()
        // A keyboard puts the window out of touch mode, where a row takes focus.
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        row(empty).performSemanticsAction(SemanticsActions.RequestFocus)
        row(empty).performKeyInput { pressKey(Key.Enter) }
        row(empty).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        assertEquals(emptyList<TabId>(), selected)
        compose.onNodeWithTag("tabs-selected").assertTextEquals("2 Tabs selected")
        // A Tab that is empty can't be pinned, but the news page can.
        compose.onNodeWithTag("selection-pin").assertIsEnabled()
        // Each action says what it does under its icon.
        compose.onNodeWithTag("selection-pin").assertTextEquals("Pin Tabs")
        compose.onNodeWithTag("selection-close").assertTextEquals("Close Tabs")
        compose.onNodeWithTag("selection-close").performClick()
        assertEquals(listOf(listOf(news.id, empty.id)), closedTogether)
        compose.onNodeWithTag("tab-selection-bar").assertDoesNotExist()

        // Back stops selecting and leaves the overview open.
        compose.onNodeWithTag("overview-menu").performClick()
        compose.onNodeWithTag("select-tabs").performClick()
        Espresso.pressBack()
        compose.onNodeWithTag("tab-selection-bar").assertDoesNotExist()
        compose.onNodeWithTag("tab-overview").assertExists()
        row(news).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    }

    /** A rebuilt window keeps the picked Tabs and the open Inactive section, and drops a picked Tab that closed meanwhile. */
    @Test
    fun thePickedTabsAndTheOpenInactiveSectionOutliveARebuiltWindow() {
        val old = TestTabs.tab(4, "Old news", "https://old.example.com/", shownAt = System.currentTimeMillis() - 15L * 24 * 60 * 60 * 1000)
        var listed by mutableStateOf(listOf(news, mail, empty, old))
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listed, selectedIds = selected, inactiveTabs = true), TestProfiles.ui()) }
            }
        }
        compose.onNodeWithTag("inactive-label").performClick()
        row(old).assertExists()
        compose.onNodeWithTag("sidebar-tabs-menu").performClick()
        compose.onNodeWithTag("select-tabs").performClick()
        row(news).performClick()
        row(mail).performClick()

        restoration.emulateSavedInstanceStateRestore()

        row(old).assertExists()
        row(news).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        row(mail).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        row(empty).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        compose.onNodeWithTag("tabs-selected").assertTextEquals("2 Tabs selected")
        // News closed elsewhere meanwhile: it is no longer counted.
        listed = listOf(mail, empty, old)
        compose.onNodeWithTag("tabs-selected").assertTextEquals("1 Tab selected")
    }

    /** Selecting ends when another Profile shows, by a swipe or any other way: its list starts with nothing picked (SPEC, "Select Tabs"). */
    @Test
    fun selectingEndsWhenAnotherProfileShowsInTheSidebar() = selectingEndsWithTheProfile(TABLET_LANDSCAPE)

    @Test
    fun selectingEndsWhenAnotherProfileShowsInTheOverview() = selectingEndsWithTheProfile(PHONE_PORTRAIT)

    private fun selectingEndsWithTheProfile(size: DpSize) {
        val work = (21L..23L).map { TestTabs.tab(it, "Work $it", "https://work$it.example.org/", selected = it == 21L).copy(profileId = TestProfiles.work.id) }
        var tabs by mutableStateOf(listOf(news, mail, empty))
        var active by mutableStateOf(TestProfiles.personal)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(tabs, selectedIds = selected), TestProfiles.ui(active = active)) }
            }
        }
        if (size == PHONE_PORTRAIT) compose.onNodeWithTag("tab-count").performClick()
        row(news).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-select").performClick()
        compose.onNodeWithTag("tab-selection-bar").assertExists()
        compose.runOnIdle { tabs = work; active = TestProfiles.work }
        compose.onNodeWithTag("tab-selection-bar").assertDoesNotExist()
        row(work[0]).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    }

    /** In the Sidebar, "Select all" picks every Tab, and one close takes them together. */
    @Test
    fun selectAllInTheSidebarPicksEveryTabToCloseTogether() {
        val closedTogether = mutableListOf<List<TabId>>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(news, mail, empty), closedInactive = closedTogether), TestProfiles.ui()) }
            }
        }
        row(news).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-select").performClick()
        compose.onNodeWithTag("select-all-tabs").assertIsEnabled().performClick()
        compose.onNodeWithTag("tabs-selected").assertTextEquals("3 Tabs selected")
        compose.onNodeWithTag("select-all-tabs").assertIsNotEnabled()
        compose.onNodeWithTag("selection-close").performClick()
        assertEquals(listOf(setOf(news.id, mail.id, empty.id)), closedTogether.map { it.toSet() })
    }

    @Test
    fun aSidebarRowsMenuStartsSelectingAndThePickedTabsMoveToAFolderOrAnotherProfile() {
        val trip = app.jrny.browser.library.Folder(5, "Trip")
        val grouped = mutableListOf<Pair<TabId, Long?>>()
        val moved = mutableListOf<Pair<List<TabId>, app.jrny.browser.profile.Profile>>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    BrowserWindow(
                        tab,
                        TestTabs.ui(
                            listOf(news, mail, empty),
                            movedTabs = moved,
                            pins = PinsUi(items = listOf(app.jrny.browser.library.PinnedItem.Group(trip)), moveTab = { t, folder -> grouped += t.id to folder?.id }),
                        ),
                        TestProfiles.ui(),
                    )
                }
            }
        }
        row(news).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-select").performClick()
        row(news).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        row(mail).performClick()
        compose.onNodeWithTag("selection-folder").performClick()
        compose.onNodeWithTag("move-to-folder-5").performClick()
        assertEquals(listOf(news.id to 5L, mail.id to 5L), grouped)
        compose.onNodeWithTag("tab-selection-bar").assertDoesNotExist()

        row(mail).performTouchInput { longClick() }
        compose.onNodeWithTag("tab-select").performClick()
        row(news).performClick()
        row(empty).performClick()
        compose.onNodeWithTag("selection-move").performClick()
        compose.onNodeWithText("These Tabs close here", substring = true).assertExists()
        compose.onNodeWithTag("pick-profile-${TestProfiles.work.id.value}").performClick()
        // An empty Tab has no address to carry, so only the two with a page go.
        assertEquals(listOf(listOf(news.id, mail.id) to TestProfiles.work), moved)
    }

    @Test
    fun aFoldersColorIsChosenFromItsMenuAndMarksTheRowsOfItsTabs() {
        val trip = app.jrny.browser.library.Folder(5, "Trip", color = app.jrny.browser.profile.ProfileColor.Red)
        val inTrip = TestTabs.tab(4, "Flights", "https://flights.example/").copy(folderId = 5)
        val colored = mutableListOf<Pair<Long, app.jrny.browser.profile.ProfileColor?>>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    BrowserWindow(
                        tab,
                        TestTabs.ui(
                            listOf(news, mail, inTrip),
                            pins = PinsUi(items = listOf(app.jrny.browser.library.PinnedItem.Group(trip)), setFolderColor = { folder, color -> colored += folder.id to color }),
                        ),
                        TestProfiles.ui(),
                    )
                }
            }
        }
        // The Folder's Tab is marked along its start edge with the Folder's color.
        val image = row(inTrip).captureToImage().asAndroidBitmap()
        val edge = image.getPixel(1, image.height / 2)
        assertTrue("not red: ${Integer.toHexString(edge)}", android.graphics.Color.red(edge) > 150 && android.graphics.Color.green(edge) < 80)
        val other = row(news).captureToImage().asAndroidBitmap().let { it.getPixel(1, it.height / 2) }
        assertNotEquals(edge, other)

        compose.onNodeWithTag("folder-row-5").performTouchInput { longClick() }
        compose.onNodeWithTag("folder-color").performClick()
        // The colors are one group of choices, the one it has now picked.
        compose.onNodeWithTag("folder-color-Red").assertIsSelected()
        compose.onNodeWithTag("folder-color-name").assertTextEquals("Color: Red")
        compose.onNodeWithTag("folder-color-Teal").assertContentDescriptionEquals("Color: Teal").performClick()
        assertEquals(listOf(5L to app.jrny.browser.profile.ProfileColor.Teal), colored)
        compose.onNodeWithTag("folder-color-dialog").assertDoesNotExist()
    }

    @Test
    fun oneTabIsCountedInTheSingular() {
        show(PHONE_PORTRAIT, all = listOf(mail))
        compose.onNodeWithContentDescription("Show 1 Tab").assertExists()
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
