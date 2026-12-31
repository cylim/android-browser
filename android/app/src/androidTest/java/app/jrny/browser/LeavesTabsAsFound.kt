package app.jrny.browser

import app.jrny.browser.tab.firstWindow

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.library.Bookmark
import app.jrny.browser.tab.TabId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource

/**
 * Puts every Profile's Tabs back as a test found them, so the next class starts as this one
 * did: the Tabs the test opened close without going on Recently closed, its Private Tabs end,
 * its bookmarks go, as a bookmarked Tab is a Pinned Tab, and no "Undo" is left on offer. Give it a higher `order` than the window's rule, so it runs
 * while the window is still open.
 */
class LeavesTabsAsFound(private val scenario: () -> ActivityScenario<MainActivity>) : ExternalResource() {
    private val repositories = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as JrnyApplication).repositories
    private var found: Set<TabId> = emptySet()
    private var foundBookmarks: Set<Long> = emptySet()

    private fun open(): Set<TabId> = runBlocking {
        repositories.profiles.profiles.first().flatMap { repositories.tabs.tabs(firstWindow(it.id)).first() }.mapTo(mutableSetOf()) { it.id }
    }

    private fun bookmarks(): List<Bookmark> = runBlocking {
        repositories.profiles.profiles.first().flatMap { repositories.bookmarks.bookmarks(it.id).first() }
    }

    override fun before() {
        found = open()
        foundBookmarks = bookmarks().mapTo(mutableSetOf()) { it.id }
    }

    override fun after() {
        val opened = open() - found
        var closed = false
        runCatching {
            scenario().onActivity { activity ->
                val browser = activity.browser ?: return@onActivity
                browser.closeAllPrivateTabs()
                opened.forEach { browser.closeTab(it, remember = false) }
                browser.endUndo()
                closed = true
            }
        }
        // The test closed the window itself: the database is all that is left of its Tabs.
        if (!closed) runBlocking { opened.forEach { repositories.tabs.close(it) } }
        await("the Tabs the test opened closed") { open().none { it in opened } }
        runBlocking { repositories.bookmarks.deleteAll(bookmarks().filter { it.id !in foundBookmarks }) }
    }
}
