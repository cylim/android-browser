package app.jrny.browser.ui

import androidx.compose.ui.test.junit4.createComposeRule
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The history panel (SPEC, "Browsing features"): days, search, and every kept visit. */
@RunWith(AndroidJUnit4::class)
class HistoryUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val hour = 60 * 60 * 1000L
    private val asked = mutableListOf<Pair<String, Int>>()

    private fun show(visits: List<Visit>) = compose.setContent {
        JrnyTheme {
            LibraryPanel(
                panel = Panel.History,
                library = LibraryUi(
                    history = { query, limit ->
                        asked += query to limit
                        flowOf(visits.filter { it.title.contains(query, ignoreCase = true) }.take(limit))
                    },
                ),
                profileName = "Personal",
                onOpen = {},
                onClose = {},
            )
        }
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
}
