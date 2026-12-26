package app.jrny.browser.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.hasEditableText
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The address field completes the start of a site the Profile has been to (SPEC, "Browsing features"). */
@RunWith(AndroidJUnit4::class)
class InlineCompletionUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val asked = mutableListOf<String>()

    /** When set, the search engine answers only once the test completes it. */
    private var engine: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    /** The window with a Tab, private or not, whose suggestions are always a page of github.com. */
    private fun show(private: Boolean) {
        compose.runOnUiThread {
            val id = ProfileId("test-inline-completion")
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id))
            tab.load(titled("one"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, tab.url, "one", 0, selected = true, isPrivate = private)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui(), suggest = { text, shown ->
                        asked += text
                        val pages = listOf(Suggestion("Okapi", "https://github.com/okapi/browser", Suggestion.Kind.History))
                        val slow = engine
                        if (slow == null) {
                            pages
                        } else {
                            shown(pages)
                            slow.await()
                            pages + Suggestion("$text one", null, Suggestion.Kind.Search)
                        }
                    })
                }
            }
        }
    }

    private fun field(text: String, selection: TextRange) = compose.onNodeWithTag("address")
        .assert(hasEditableText(text))
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, selection))

    private fun type(text: String) {
        compose.onNodeWithTag("address").performTextReplacement(text)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("suggestion").fetchSemanticsNodes().isNotEmpty() && asked.lastOrNull() == text }
        compose.waitForIdle()
    }

    @Test
    fun theStartOfAKnownSiteCompletesToItAndGoOpensIt() {
        show(private = false)
        compose.onNodeWithTag("address").performClick()
        type("git")
        field("github.com", TextRange(3, 10))
        // Suggestions are still for what was typed, not for the completion.
        assertEquals("git", asked.last())

        compose.onNodeWithTag("address").performImeAction()
        compose.waitUntil(15_000) { tab.url?.startsWith("https://github.com") == true }
    }

    @Test
    fun pagesAndTheCompletionDoNotWaitForTheSearchEngine() {
        val answer = kotlinx.coroutines.CompletableDeferred<Unit>()
        engine = answer
        show(private = false)
        compose.onNodeWithTag("address").performClick()
        type("git")
        // The engine hasn't answered: the page is offered and completes the text already.
        field("github.com", TextRange(3, 10))
        compose.onNode(hasTestTag("suggestion") and hasText("git one")).assertDoesNotExist()
        val page = compose.onNode(hasTestTag("suggestion") and hasText("Okapi")).getBoundsInRoot()

        answer.complete(Unit)
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("suggestion") and hasText("git one")).fetchSemanticsNodes().isNotEmpty() }
        // The engine's search joins at the far end, and the page's row stays where it was.
        assertEquals(page, compose.onNode(hasTestTag("suggestion") and hasText("Okapi")).getBoundsInRoot())
        field("github.com", TextRange(3, 10))
    }

    @Test
    fun aCutTakesTheCompletionAwayAndItDoesNotComeBack() {
        show(private = false)
        compose.onNodeWithTag("address").performClick()
        type("gith")
        field("github.com", TextRange(4, 10))
        // As backspace does: the completion goes, and what is left stays as it is.
        type("git")
        field("git", TextRange(3))
    }

    @Test
    fun aPrivateTabCompletesNothing() {
        show(private = true)
        compose.onNodeWithTag("address").performClick()
        type("git")
        field("git", TextRange(3))
    }
}
