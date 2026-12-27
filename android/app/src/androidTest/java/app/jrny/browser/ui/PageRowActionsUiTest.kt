package app.jrny.browser.ui

import android.content.ClipboardManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.ReadingItem
import app.jrny.browser.library.Visit
import app.jrny.browser.sync.DeviceTabs
import app.jrny.browser.sync.OtherTab
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Holding a page's row in the history, the bookmarks or the reading list opens it elsewhere, copies or shares it (SPEC, "History"). */
@RunWith(AndroidJUnit4::class)
class PageRowActionsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val inNewTab = mutableListOf<String>()
    private val inPrivate = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private var closed = 0

    private fun actions(privateTabs: Boolean = true) = PageActions(
        openInNewTab = { inNewTab += it },
        openInPrivateTab = if (privateTabs) ({ inPrivate += it }) else null,
    )

    private fun showHistory(privateTabs: Boolean = true) = compose.setContent {
        JrnyTheme {
            LibraryPanel(
                panel = Panel.History,
                library = LibraryUi(
                    history = { _, _ -> flowOf(listOf(Visit(1, "https://news.example/today", "News", System.currentTimeMillis()))) },
                    otherTabs = listOf(DeviceTabs("Laptop", 0, listOf(OtherTab("https://laptop.example/doc", "Doc")))),
                    pageActions = actions(privateTabs),
                ),
                profileName = "Personal",
                onOpen = { opened += it },
                onClose = { closed++ },
            )
        }
    }

    private fun row(title: String) = compose.onNode(hasTestTag("panel-row") and hasText(title, substring = true))

    @Test
    fun aHeldVisitOpensInANewTabAndTheShownTabKeepsItsPage() {
        showHistory()
        row("News").performTouchInput { longClick() }
        compose.onNodeWithTag("row-new-tab").performClick()
        assertEquals(listOf("https://news.example/today"), inNewTab)
        assertEquals(emptyList<String>(), opened)
        assertEquals(0, closed)
    }

    @Test
    fun aHeldVisitOpensInAPrivateTabWhichClosesThePanel() {
        showHistory()
        row("News").performTouchInput { longClick() }
        compose.onNodeWithTag("row-private-tab").performClick()
        assertEquals(listOf("https://news.example/today"), inPrivate)
        assertEquals(1, closed)
    }

    @Test
    fun fromAPrivateTabNoOtherPrivateTabIsOffered() {
        showHistory(privateTabs = false)
        row("News").performTouchInput { longClick() }
        compose.onNodeWithTag("row-new-tab").assertExists()
        compose.onNodeWithTag("row-private-tab").assertDoesNotExist()
    }

    @Test
    fun copyLinkPutsTheAddressOnTheClipboard() {
        showHistory()
        row("News").performTouchInput { longClick() }
        compose.onNodeWithTag("row-copy-link").performClick()
        compose.waitForIdle()
        val clip = InstrumentationRegistry.getInstrumentation().run {
            var text: String? = null
            runOnMainSync { text = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() }
            text
        }
        assertEquals("https://news.example/today", clip)
    }

    @Test
    fun aScreenReaderGetsTheSameItemsAsTheRowsActions() {
        showHistory()
        val labels = row("News").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        // A visit can also start picking several visits.
        assertEquals(listOf("Open in new Tab", "Open in Private Tab", "Copy link", "Share", "Select visits"), labels)
        // A Tab open on another device offers them too.
        val other = row("Doc").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        // A screen reader runs an action on the main thread.
        compose.runOnUiThread { other.first { it.label == "Open in new Tab" }.action() }
        assertEquals(listOf("https://laptop.example/doc"), inNewTab)
    }

    @Test
    fun aHeldBookmarkAndAHeldPageOfTheReadingListOfferTheSame() {
        var show by mutableStateOf(Panel.Bookmarks)
        compose.setContent {
            JrnyTheme {
                if (show == Panel.Bookmarks) {
                    LibraryPanel(
                        panel = Panel.Bookmarks,
                        library = LibraryUi(bookmarks = listOf(Bookmark(1, "https://bank.example/", "Bank")), pageActions = actions()),
                        profileName = "Personal",
                        onOpen = {},
                        onClose = { closed++ },
                    )
                } else {
                    ReadingListPanel(
                        listOf(ReadingItem(2, "https://blog.example/post", "Post", 0)),
                        profileName = "Personal",
                        onOpen = {},
                        onSetRead = { _, _ -> },
                        onDelete = {},
                        onClose = { closed++ },
                        actions = actions(),
                    )
                }
            }
        }
        row("Bank").performTouchInput { longClick() }
        compose.onNodeWithTag("row-new-tab").performClick()
        assertEquals(listOf("https://bank.example/"), inNewTab)

        show = Panel.ReadingList
        compose.waitForIdle()
        row("Post").performTouchInput { longClick() }
        compose.onNodeWithTag("row-private-tab").performClick()
        assertEquals(listOf("https://blog.example/post"), inPrivate)
        // The Private Tab shows: the panel closes.
        assertEquals(1, closed)
    }
}
