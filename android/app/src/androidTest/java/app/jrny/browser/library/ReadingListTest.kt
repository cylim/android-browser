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
    fun anEmptyListSaysWhatItIsFor() {
        compose.setContent { JrnyTheme { ReadingListPanel(emptyList(), "Personal", {}, { _, _ -> }, {}, {}) } }
        compose.onNodeWithTag("reading-list-empty").assertExists()
    }
}
