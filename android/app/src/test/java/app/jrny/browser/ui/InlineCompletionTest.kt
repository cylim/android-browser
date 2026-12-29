package app.jrny.browser.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

/** The address field completing a site as it is typed (SPEC, "Browsing features"). */
class InlineCompletionTest {

    private val pages = listOf("https://www.github.com/okapi/browser", "https://gitlab.example.org/")

    private fun typed(text: String) = TextFieldValue(text, TextRange(text.length))
    private fun completed(text: String, typed: Int) = TextFieldValue(text, TextRange(typed, text.length))

    @Test
    fun theBestPagesSiteCompletesWhatIsTypedWithTheAddedPartSelected() {
        assertEquals(completed("github.com", 3), InlineCompletion.complete(typed("git"), grew = true, pages))
        // As typed, in its case, and with "www." when that was typed too.
        assertEquals(completed("GIthub.com", 2), InlineCompletion.complete(typed("GI"), grew = true, pages))
        assertEquals(completed("www.github.com", 5), InlineCompletion.complete(typed("www.g"), grew = true, pages))
        // The next page's site, when the first doesn't start so.
        assertEquals(completed("gitlab.example.org", 4), InlineCompletion.complete(typed("gitl"), grew = true, pages))
        assertEquals("git", InlineCompletion.typed(completed("github.com", 3)))
    }

    @Test
    fun nothingIsCompletedAfterACutAwayFromTheEndOrForWhatIsntASitesStart() {
        assertEquals(typed("git"), InlineCompletion.complete(typed("git"), grew = false, pages))
        val inside = TextFieldValue("git", TextRange(1))
        assertEquals(inside, InlineCompletion.complete(inside, grew = true, pages))
        // Credentials, a search with a space, an address with a path, a whole site: as typed.
        for (text in listOf("git:secret", "user@git", "git hub", "github.com/okapi", "github.com")) {
            assertEquals(typed(text), InlineCompletion.complete(typed(text), grew = true, pages))
        }
        // No page to complete from, as in a Private Tab: a completion shown goes.
        assertEquals(typed("gith"), InlineCompletion.complete(completed("github.com", 4), grew = true, emptyList()))
    }

    @Test
    fun typingTheCompletionsNextLetterKeepsTheRestAndAnythingElseDropsIt() {
        val shown = completed("github.com", 3)
        assertEquals(completed("github.com", 4), InlineCompletion.keep(shown, typed("gith")))
        assertEquals(completed("gitHub.com", 4), InlineCompletion.keep(shown, typed("gitH")))
        assertEquals(typed("gitx"), InlineCompletion.keep(shown, typed("gitx")))
        // Backspace takes the completion away, and nothing comes back by itself.
        assertEquals(typed("git"), InlineCompletion.keep(shown, typed("git")))
        // The whole address selected, as when the field is tapped, is no completion.
        val address = TextFieldValue("https://example.com/", TextRange(0, 20))
        assertEquals(typed("g"), InlineCompletion.keep(address, typed("g")))
    }

    /**
     * After text that didn't come from the keyboard, such as a paste, the keyboard marks the word
     * at the cursor as being composed. When that lands just after the completion, it was made on
     * the text from before the completion. It keeps the completion and takes only the mark.
     */
    @Test
    fun theKeyboardMarkingTheTypedWordAfterTheCompletionKeepsIt() {
        val shown = completed("github.com", 3)
        val marked = TextFieldValue("git", TextRange(3), composition = TextRange(0, 3))
        assertEquals(TextFieldValue("github.com", TextRange(3, 10), composition = TextRange(0, 3)), InlineCompletion.keep(shown, marked))
        // Backspace, which marks nothing, still takes the completion away.
        assertEquals(typed("git"), InlineCompletion.keep(shown, typed("git")))
    }
}
