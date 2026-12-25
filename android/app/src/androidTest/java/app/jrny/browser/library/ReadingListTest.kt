package app.jrny.browser.library

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileRepository
import app.jrny.browser.ui.ReadingListPanel
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import app.jrny.browser.TestServer
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Article
import app.jrny.browser.tab.ErrorPages
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.ReaderPage
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.OfflineCopy
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The reading list (SPEC, "Reading list"): each Profile's own, unread first, and its panel. */
@RunWith(AndroidJUnit4::class)
class ReadingListTest {
    @get:Rule
    val compose = createComposeRule()

    private val database = JrnyDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    private val profiles = ProfileRepository(database.profiles())
    private var clock = 1L
    private val list = ReadingListRepository(database.readingList()) { clock++ }
    private val personal = ProfileId("1")
    private var work = ProfileId("0")

    @Before
    fun twoProfiles() = runBlocking {
        profiles.ensureFirstProfile("Personal")
        work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
    }

    @After
    fun close() = database.close()

    private suspend fun items(profile: ProfileId = personal) = list.items(profile).first()

    @Test
    fun eachProfileHasItsOwnListUnreadFirstNewestFirst() = runBlocking {
        list.add(personal, "https://a.example/", "A")
        list.add(personal, "https://b.example/", "B")
        list.add(work, "https://w.example/", "W")
        assertEquals(listOf("https://b.example/", "https://a.example/"), items().map { it.url })
        assertEquals(listOf("https://w.example/"), items(work).map { it.url })

        list.setRead(items().first { it.url == "https://b.example/" }, true)
        assertEquals(listOf("https://a.example/" to false, "https://b.example/" to true), items().map { it.url to it.isRead })

        // Saving a page again brings it back to the top, unread, once.
        list.add(personal, "https://b.example/", "B again")
        assertEquals(listOf("B again" to false, "A" to false), items().map { it.title to it.isRead })
    }

    @Test
    fun openingMarksReadAndDeletingAProfileDeletesItsList() = runBlocking {
        list.add(work, "https://w.example/", "W")
        list.setRead(items(work).single(), true)
        assertEquals(true, items(work).single().isRead)
        list.delete(items(work).single())
        assertEquals(emptyList<ReadingItem>(), items(work))

        list.add(work, "https://w.example/", "W")
        assertEquals(true, database.profiles().markPendingUnlessLast(work.value.toLong()))
        assertEquals(0, database.query("SELECT * FROM reading_list WHERE profileId = ${work.value}", null).use { it.count })
    }

    @Test
    fun thePanelListsUnreadThenReadAndItsButtonsWork() {
        val opened = mutableListOf<String>()
        val marked = mutableListOf<Pair<String, Boolean>>()
        val items = listOf(
            ReadingItem(1, "https://a.example/", "Article A", addedAt = 2),
            ReadingItem(2, "https://b.example/", "Article B", addedAt = 1, readAt = 3),
        )
        compose.setContent {
            JrnyTheme {
                ReadingListPanel(items, "Personal", onOpen = { opened += it.url }, onSetRead = { item, read -> marked += item.url to read }, onDelete = {}, onClose = {})
            }
        }
        compose.onNodeWithText("Unread").assertExists()
        compose.onNodeWithText("Read").assertExists()
        assertEquals(2, compose.onAllNodesWithTag("panel-row").fetchSemanticsNodes().size)
        compose.onNodeWithText("Article A").performClick()
        compose.onNodeWithContentDescription("Mark Article A as read").performClick()
        compose.onNodeWithContentDescription("Mark Article B as unread").performClick()
        assertEquals(listOf("https://a.example/"), opened)
        assertEquals(listOf("https://a.example/" to true, "https://b.example/" to false), marked)
    }

    @Test
    fun aPagesCopyIsKeptBoundedAndGoesWithItsPageAndItsProfile() = runBlocking {
        list.add(personal, "https://a.example/", "A", copy = "{\"html\":\"<p>A</p>\"}")
        list.add(personal, "https://b.example/", "B")
        assertEquals("{\"html\":\"<p>A</p>\"}", list.copyOf(personal, "https://a.example/"))
        assertEquals(listOf("https://b.example/" to false, "https://a.example/" to true), items().map { it.url to it.savedCopy })
        // Only the Profile that saved it has it.
        assertEquals(null, list.copyOf(work, "https://a.example/"))
        // Too long to keep: the page is saved without one.
        list.add(personal, "https://long.example/", "Long", copy = "x".repeat(ReadingListRepository.MAX_COPY + 1))
        assertEquals(null, list.copyOf(personal, "https://long.example/"))
        // Within the characters, but three bytes each, as a long Japanese novel's text is: a row
        // that size can't be read back through Android's 2 MB cursor window, so it isn't kept.
        list.add(personal, "https://novel.example/", "Novel", copy = "{\"html\":\"" + "語".repeat(900_000) + "\"}")
        assertEquals(null, list.copyOf(personal, "https://novel.example/"))
        // The longest copy kept reads back whole.
        val longest = "{\"html\":\"" + "語".repeat(ReadingListRepository.MAX_COPY_BYTES / 3 - 20) + "\"}"
        list.add(personal, "https://longest.example/", "Longest", copy = longest)
        assertEquals(longest, list.copyOf(personal, "https://longest.example/"))
        list.delete(items().first { it.url == "https://longest.example/" })

        // Removing the page removes its copy.
        list.delete(items().first { it.url == "https://a.example/" })
        assertEquals(0, copies())

        // A Profile keeps the copies of the pages it added last.
        repeat(ReadingListRepository.MAX_COPIES + 5) { list.add(work, "https://w$it.example/", "W$it", copy = "{}") }
        assertEquals(ReadingListRepository.MAX_COPIES, copies())
        assertEquals(null, list.copyOf(work, "https://w0.example/"))
        assertEquals("{}", list.copyOf(work, "https://w${ReadingListRepository.MAX_COPIES + 4}.example/"))

        // Deleting the Profile deletes them.
        assertEquals(true, database.profiles().markPendingUnlessLast(work.value.toLong()))
        assertEquals(0, copies())
    }

    private fun copies() = database.query("SELECT * FROM reading_copies", null).use { it.count }

    @Test
    fun aPageThatCantLoadShowsItsCopyInReaderViewSayingWhatItIs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val words = "Okapis live in the rainforest of the Congo, and they eat leaves, fruit and fungi. ".repeat(12)
        val server = TestServer(mapOf("/story" to "<title>Okapis</title><article><h1>Okapis</h1><p>$words</p><p>$words</p></article>"))
        val url = server.url("/story")
        lateinit var tab: Tab
        compose.runOnUiThread { tab = Tab(context, WebProfile.of(ProfileId("test-reading-copy-${System.nanoTime()}"))) }
        try {
            compose.runOnUiThread { tab.load(url) }
            compose.waitUntil(20_000) { tab.readerable }
            val article = runBlocking(Dispatchers.Main) { tab.articleOf(url) }!!
            runBlocking { list.add(personal, url, "Okapis", article.toJson()) }

            // The site is gone now, as for a device that is offline.
            server.close()
            compose.setContent { JrnyTheme { OfflineCopy(tab, copyOf = { address -> list.copyOf(personal, address)?.let(Article::parse) }) } }
            compose.runOnUiThread { tab.reload() }
            compose.waitUntil(20_000) { tab.reader != null }
            val reader = tab.reader!!
            assertEquals(url, reader.address)
            assertEquals(url, tab.url)
            assertTrue(reader.article!!.html.contains("rainforest"))
            // Closing Reader view shows the error page, with its Retry.
            compose.runOnUiThread { tab.closeReader() }
            assertEquals(ErrorPages.Kind.Refused, tab.loadError)
        } finally {
            server.close()
            compose.runOnUiThread { tab.destroy() }
        }
    }

    @Test
    fun theReaderPageSaysItIsTheKeptCopy() {
        val page = ReaderPage.html(Article(title = "Okapis", html = "<p>Text</p>"), "https://a.example/", ReaderLook("#ffffff", "#000000", "#444444", "#0000ff"), note = "This is the copy <kept>")
        assertTrue(page.contains("<p class=\"note\" id=\"okapi-note\">This is the copy &lt;kept&gt;</p>"))
        assertFalse(ReaderPage.html(Article(html = "<p>Text</p>"), "https://a.example/", ReaderLook("#ffffff", "#000000", "#444444", "#0000ff")).contains("okapi-note"))
    }

    @Test
    fun anEmptyListSaysWhatItIsFor() {
        compose.setContent { JrnyTheme { ReadingListPanel(emptyList(), "Personal", {}, { _, _ -> }, {}, {}) } }
        compose.onNodeWithTag("reading-list-empty").assertExists()
    }
}
