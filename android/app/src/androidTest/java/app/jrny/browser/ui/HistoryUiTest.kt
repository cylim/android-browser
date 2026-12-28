package app.jrny.browser.ui

import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.library.Visit
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The history panel (SPEC, "Browsing features"): days, search, and every kept visit. */
@RunWith(AndroidJUnit4::class)
class HistoryUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val hour = 60 * 60 * 1000L
    private val asked = mutableListOf<Pair<String, Int>>()

    private val removed = mutableListOf<List<Visit>>()
    private val removedSites = mutableListOf<String>()
    private lateinit var inputMode: androidx.compose.ui.input.InputModeManager

    private fun show(visits: List<Visit>) = compose.setContent {
        inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
        JrnyTheme {
            LibraryPanel(
                panel = Panel.History,
                library = LibraryUi(
                    history = { query, wanted ->
                        wanted.map { limit ->
                            asked += query to limit
                            visits.filter { it.title.contains(query, ignoreCase = true) }.take(limit)
                        }
                    },
                    deleteVisits = { removed += it },
                    deleteSite = { removedSites += it },
                ),
                profileName = "Personal",
                onOpen = {},
                onClose = {},
            )
        }
    }

    @Test
    fun everyVisitToASiteGoesAfterOneQuestion() {
        show(listOf(Visit(2, "https://www.news.example/today", "News", 2 * hour), Visit(1, "https://maps.example/", "Maps", hour)))
        compose.onNodeWithContentDescription("Remove News from history").performClick()
        compose.onNodeWithTag("remove-site-visits").assertTextEquals("Remove every visit to this site").performClick()
        // The site without its www., as the Tab list names it.
        compose.onNodeWithText("Remove every visit to news.example?").assertExists()
        compose.onNodeWithText("Every visit to news.example and its subdomains leaves this Profile's history for good. Its open Tabs, bookmarks and cookies stay.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), removedSites)
        compose.onNodeWithContentDescription("Remove News from history").performClick()
        compose.onNodeWithTag("remove-site-visits").performClick()
        compose.onNodeWithTag("confirm-remove-site").performClick()
        assertEquals(listOf("news.example"), removedSites)
        compose.onNodeWithTag("remove-site-dialog").assertDoesNotExist()
        assertEquals(emptyList<List<Visit>>(), removed)
    }

    @Test
    fun anAddresssQuestionNamesNoSubdomains() {
        show(listOf(Visit(1, "http://192.168.1.1/", "Router", hour)))
        compose.onNodeWithContentDescription("Remove Router from history").performClick()
        compose.onNodeWithTag("remove-site-visits").performClick()
        compose.onNodeWithText("Every visit to 192.168.1.1 leaves this Profile's history for good. Its open Tabs, bookmarks and cookies stay.").assertExists()
    }

    @Test
    fun visitsAreGroupedUnderTodayAndYesterday() {
        val now = System.currentTimeMillis()
        val startOfToday = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        show(
            listOf(
                Visit(2, "https://mail.example/", "Mail", now),
                Visit(1, "https://news.example/", "News", startOfToday - 2 * hour),
            ),
        )
        compose.onNodeWithText("Today").assertExists()
        compose.onNodeWithText("Yesterday").assertExists()
        assertEquals(2, compose.onAllNodesWithTag("history-heading").fetchSemanticsNodes().size)
        // Each visit starts with its site's icon, or its letter until the Profile has the icon, as a Tab's row does.
        assertEquals(2, compose.onAllNodes(hasTestTag("site-icon") and hasAnyAncestor(hasTestTag("panel-row")), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun searchingShowsOnlyMatchingVisitsAndSaysWhenNoneMatch() {
        show(listOf(Visit(2, "https://mail.example/", "Mail", 2 * hour), Visit(1, "https://news.example/", "News", hour)))
        compose.onNodeWithTag("history-search").performTextReplacement("news")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("panel-row").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("News").assertExists()
        compose.onNodeWithTag("history-search").performTextReplacement("nowhere")
        compose.onNodeWithText("No page in this Profile's history matches.").assertExists()
        // A search that matches nothing still offers Clear history, and the field clears.
        compose.onNodeWithTag("clear-history").assertExists()
        compose.onNodeWithTag("history-search-clear").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("panel-row").fetchSemanticsNodes().size == 2 }
    }

    @Test
    fun scrollingToTheEndReadsTheNextVisitsUntilAllAreShown() {
        val visits = List(450) { Visit(it + 1L, "https://example.com/$it", "Page $it", 450L - it) }
        show(visits)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("panel-row").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("" to HISTORY_PAGE, asked.last())
        // One day heading, then the visits: each page's last row is at the index of its size.
        listOf(HISTORY_PAGE, 2 * HISTORY_PAGE).forEach { end ->
            compose.onNodeWithTag("panel-list").performScrollToIndex(end)
            compose.waitUntil(5_000) { asked.last().second > end }
        }
        compose.onNodeWithTag("panel-list").performScrollToIndex(visits.size)
        compose.onNodeWithText("Page 449").assertExists()
        assertTrue(asked.toString(), asked.last().second >= visits.size)
    }

    private fun row(title: String) = compose.onNode(hasTestTag("panel-row") and hasText(title))

    private val off = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off)
    private val on = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On)

    @Test
    fun severalVisitsPickedWithTheKeyboardAreRemovedTogetherAfterOneQuestion() {
        val mail = Visit(3, "https://mail.example/", "Mail", 3 * hour)
        val news = Visit(2, "https://news.example/", "News", 2 * hour)
        val maps = Visit(1, "https://maps.example/", "Maps", hour)
        show(listOf(mail, news, maps))
        // The row's remove button, which the keyboard reaches, offers to pick several visits.
        compose.onNodeWithContentDescription("Remove Mail from history").performClick()
        compose.onNodeWithTag("select-visits").performClick()
        compose.onNodeWithTag("visits-selected").assertTextEquals("1 visit selected")
        // Each visit is a checkbox now: a tap or Enter ticks it, and nothing opens.
        row("News").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).assert(off)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        row("News").performSemanticsAction(SemanticsActions.RequestFocus)
        row("News").performKeyInput { pressKey(Key.Enter) }
        row("News").assert(on)
        row("Maps").assert(off)
        compose.onNodeWithTag("visits-selected").assertTextEquals("2 visits selected")
        // One question first, as removed visits can't come back. Cancel keeps them.
        compose.onNodeWithTag("remove-selected-visits").performClick()
        compose.onNodeWithText("Remove 2 visits from history?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<List<Visit>>(), removed)
        compose.onNodeWithTag("remove-selected-visits").performClick()
        compose.onNodeWithTag("confirm-remove-visits").performClick()
        assertEquals(listOf(listOf(mail, news)), removed)
        // Removing ends the selection.
        compose.onNodeWithTag("visit-selection-bar").assertDoesNotExist()
    }

    @Test
    fun aScreenReaderPicksVisitsFromTheRowsActionsAndSelectAllTakesWhatTheSearchShows() {
        val mail = Visit(3, "https://mail.example/", "Mail", 3 * hour)
        val news = Visit(2, "https://news.example/a", "News one", 2 * hour)
        val other = Visit(1, "https://news.example/b", "News two", hour)
        show(listOf(mail, news, other))
        compose.onNodeWithTag("history-search").performTextReplacement("news")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("panel-row").fetchSemanticsNodes().size == 2 }
        val action = row("News one").fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Select visits" }
        compose.runOnIdle { action.action() }
        compose.onNodeWithTag("visits-selected").assertTextEquals("1 visit selected")
        compose.onNodeWithTag("select-all-visits").performClick()
        compose.onNodeWithTag("visits-selected").assertTextEquals("2 visits selected")
        compose.onNodeWithTag("select-all-visits").assertIsNotEnabled()
        // Back ends it, and a tap opens a page again.
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("visit-selection-bar").assertDoesNotExist()
    }
}
