package app.jrny.browser.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Visit
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * In a right-to-left window a title keeps its own direction: "/v/p1" doesn't read "v/p1/", and an
 * Arabic title still reads right to left.
 */
@RunWith(AndroidJUnit4::class)
class TitleDirectionUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun direction(text: String): ResolvedTextDirection {
        val node = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single().getParagraphDirection(0)
    }

    private fun panel(panel: Panel, library: LibraryUi) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                JrnyTheme { LibraryPanel(panel = panel, library = library, profileName = "Personal", onOpen = {}, onClose = {}, pins = PinsUi()) }
            }
        }
    }

    @Test
    fun aHistoryTitleKeepsItsOwnDirection() {
        panel(Panel.History, LibraryUi(visits = listOf(Visit(1, "https://example.com/v/p1", "/v/p1", visitedAt = 2), Visit(2, "https://example.com/ar", "صفحة عربية", visitedAt = 1))))
        assertEquals(ResolvedTextDirection.Ltr, direction("/v/p1"))
        assertEquals(ResolvedTextDirection.Rtl, direction("صفحة عربية"))
    }

    @Test
    fun aBookmarkTitleKeepsItsOwnDirection() {
        panel(Panel.Bookmarks, LibraryUi(bookmarks = listOf(Bookmark(1, "https://example.com/v/p1", "/v/p1"))))
        assertEquals(ResolvedTextDirection.Ltr, direction("/v/p1"))
    }
}
