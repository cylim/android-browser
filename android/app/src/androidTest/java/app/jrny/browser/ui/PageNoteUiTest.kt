package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The bar that tells what an action of the page menu did, and the bar's form at large text. */
@RunWith(AndroidJUnit4::class)
class PageNoteUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aBookmarkIsToldWithUndoAndASavedPageWithTheWayToTheReadingList() {
        var note: PageNote? by androidx.compose.runtime.mutableStateOf(PageNote.Bookmarked("https://example.com/", "Example"))
        val undone = mutableListOf<PageNote.Bookmarked>()
        var readingList = 0
        compose.setContent {
            JrnyTheme { note?.let { PageNotePrompt(it, onReadingList = { readingList++ }, onUndoBookmark = { undone += it }, onDismiss = { note = null }) } }
        }
        compose.onNodeWithText("Bookmarked, and the Tab is pinned").assertIsDisplayed()
        compose.onNodeWithTag("bookmarked-action").performClick()
        assertEquals(listOf(PageNote.Bookmarked("https://example.com/", "Example")), undone)
        assertEquals(null, note)

        compose.runOnUiThread { note = PageNote.PageSaved }
        compose.onNodeWithTag("page-saved-action").performClick()
        assertEquals(1, readingList)
    }

    /**
     * The bar shows as the page menu closes, and TalkBack speaks the focus that goes back to the
     * menu's button: a live region alone went unspoken in the walk with TalkBack. A pane is
     * announced as it appears, by its title, the bar's message.
     */
    @Test
    fun aScreenReaderIsToldTheNoteAsAPaneThatAppears() {
        compose.setContent { JrnyTheme { PageNotePrompt(PageNote.PageSaved, onReadingList = {}, onUndoBookmark = {}, onDismiss = {}) } }
        val bar = compose.onNodeWithTag("page-saved-prompt").fetchSemanticsNode().config
        assertEquals("Saved on the reading list, as it is shown, to read offline", bar[androidx.compose.ui.semantics.SemanticsProperties.PaneTitle])
    }

    /** A bar with nothing to do but read goes by itself; one that asks stays until answered. */
    @Test
    fun aBarWithNothingToDoGoesByItself() {
        var noApp = true
        var asked = true
        var note: PageNote? by androidx.compose.runtime.mutableStateOf(PageNote.NotWebAddress)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            JrnyTheme {
                androidx.compose.foundation.layout.Column {
                    if (noApp) HandoffPrompt(link = "nothing:open", appName = null, canOpen = false, onOpen = {}, onDismiss = { noApp = false })
                    if (asked) HandoffPrompt(link = "maps:here", appName = "Maps", canOpen = true, onOpen = {}, onDismiss = { asked = false })
                    note?.let { PageNotePrompt(it, onReadingList = {}, onUndoBookmark = {}, onDismiss = { note = null }) }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("No app on this device can open this link.").assertIsDisplayed()
        compose.onNodeWithText("Okapi opens only web pages. This address wasn't sent to the search engine.").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(30_000)
        assertEquals(false, noApp)
        assertEquals(null, note)
        assertEquals(true, asked)
    }

    @Test
    fun atLargeTextTheActionGoesUnderTheMessage() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp)) then DeviceConfigurationOverride.FontScale(2f)) {
                JrnyTheme { IncomingLinkPrompt("Personal", onMove = {}, onDismiss = {}) }
            }
        }
        val message = compose.onNodeWithText("Opened in Personal", substring = true).fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithTag("incoming-link-action").fetchSemanticsNode().boundsInRoot
        assertTrue("the action is under the message: $message $action", action.top >= message.bottom)
    }
}
