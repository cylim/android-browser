package app.jrny.browser.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The address field's suggestions, held to less room than they need, end on a whole row. */
@RunWith(AndroidJUnit4::class)
class SuggestionListUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val suggestions = (1..12).map { Suggestion("okapi suggestion $it", null, Suggestion.Kind.Search) }

    @Test
    fun theListEndsOnAWholeRowFromTheBarAtTheBottomAndFromTheTop() {
        var fromBottom by mutableStateOf(true)
        compose.setContent {
            JrnyTheme {
                Box(Modifier.height(600.dp)) {
                    SuggestionList(
                        suggestions,
                        onChoose = {},
                        fromBottom = fromBottom,
                        // Not a multiple of a row's 56dp, as the Bottom Bar's 288dp isn't.
                        modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).align(if (fromBottom) Alignment.BottomCenter else Alignment.TopCenter),
                    )
                }
            }
        }
        assertWholeRows()
        fromBottom = false
        compose.waitForIdle()
        assertWholeRows()
    }

    private fun assertWholeRows() {
        val list = compose.onNodeWithTag("suggestions").fetchSemanticsNode().boundsInRoot
        // Where each row is laid out, uncut: boundsInRoot would cut a row to the list's edge.
        val rows = compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().map { Rect(it.positionInRoot, it.size.toSize()) }
        val seen = rows.filter { it.bottom > list.top && it.top < list.bottom }
        assertTrue("no row shows", seen.isNotEmpty())
        // A row that shows at all shows whole: none is cut at the list's edge.
        seen.forEach { row -> assertTrue("row $row is cut by the list $list", row.top >= list.top - 0.5f && row.bottom <= list.bottom + 0.5f) }
        // And the list is no taller than its whole rows.
        assertTrue("room left after the rows: $list", list.height <= seen.sumOf { it.height.toDouble() }.toFloat() + 0.5f)
    }
}
