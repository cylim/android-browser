package app.jrny.browser.library

import app.jrny.browser.tab.WindowSlot

import app.jrny.browser.tab.firstWindow

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileRepository
import app.jrny.browser.tab.Moving
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabRepository
import kotlinx.coroutines.flow.first
import app.jrny.browser.data.RemovedBookmark
import app.jrny.browser.data.RemovedFolder
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A Profile's bookmarks as Pinned Tabs, against a throwaway database: their order, their Folders,
 * and the Tab that shows each (SPEC, "Pinned Tabs").
 */
@RunWith(AndroidJUnit4::class)
class PinnedRepositoryTest {

    private val database = JrnyDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    private val profiles = ProfileRepository(database.profiles())
    private val tabs = TabRepository(database.tabs())
    private var clock = 1_000L
    private val bookmarks = BookmarkRepository(database.bookmarks()) { clock++ }
    private val personal = ProfileId("1")

    @Before
    fun firstProfile() = runBlocking { profiles.ensureFirstProfile("Personal") }

    @After
    fun close() = database.close()

    private suspend fun marked(profile: ProfileId = personal) = bookmarks.bookmarks(profile).first()
    private suspend fun bookmark(url: String) = marked().single { it.url == url }
    private suspend fun open(profile: ProfileId = personal): List<SavedTab> = tabs.tabs(firstWindow(profile)).first()

    /** The top level as text: a bookmark by its title, a Folder as "name[what it holds]". */
    private suspend fun shape(profile: ProfileId = personal): List<String> = bookmarks.pinned(profile).first().map(::text)

    private fun text(item: PinnedItem): String = when (item) {
        is PinnedItem.Page -> item.bookmark.title
        is PinnedItem.Group -> item.folder.name + item.folder.items.map(::text)
    }

    private suspend fun folder(id: Long): Folder = bookmarks.pinned(personal).first().folderOf(id)!!

    @Test
    fun bookmarksAndFoldersKeepTheOrderTheyWereAddedIn() = runBlocking {
        bookmarks.add(personal, "https://a.example/", "A")
        val folder = bookmarks.addFolder(personal, "Reading")!!
        bookmarks.add(personal, "https://b.example/", "B")
        assertEquals(listOf("A", "Reading[]", "B"), shape())

        // Moved into the Folder, a bookmark goes to its end, and out of it to the end of the top level.
        bookmarks.move(bookmark("https://b.example/"), Folder(folder, "Reading"))
        bookmarks.move(bookmark("https://a.example/"), Folder(folder, "Reading"))
        assertEquals(listOf("Reading[B, A]"), shape())
        bookmarks.move(bookmark("https://b.example/"), null)
        assertEquals(listOf("Reading[A]", "B"), shape())
        assertEquals(folder, bookmark("https://a.example/").folderId)
    }

    @Test
    fun theTopLevelAndAFolderCanBePutInANewOrder() = runBlocking {
        bookmarks.add(personal, "https://a.example/", "A")
        bookmarks.add(personal, "https://b.example/", "B")
        val folder = bookmarks.addFolder(personal, "Reading")!!
        bookmarks.add(personal, "https://c.example/", "C")
        bookmarks.add(personal, "https://d.example/", "D")
        bookmarks.move(bookmark("https://c.example/"), Folder(folder, "Reading"))
        bookmarks.move(bookmark("https://d.example/"), Folder(folder, "Reading"))
        assertEquals(listOf("A", "B", "Reading[C, D]"), shape())

        bookmarks.reorder(personal, bookmarks.pinned(personal).first().reversed())
        assertEquals(listOf("Reading[C, D]", "B", "A"), shape())
        bookmarks.reorder(personal, listOf(bookmark("https://d.example/"), bookmark("https://c.example/")).map { PinnedItem.Page(it) })
        assertEquals(listOf("Reading[D, C]", "B", "A"), shape())

        // What is added next still goes to the end.
        bookmarks.add(personal, "https://e.example/", "E")
        assertEquals(listOf("Reading[D, C]", "B", "A", "E"), shape())
    }

    @Test
    fun aFolderIsRenamedCollapsedAndDeletedWhileItsBookmarksStay() = runBlocking {
        val id = bookmarks.addFolder(personal, "  Reading  ")!!
        bookmarks.add(personal, "https://a.example/", "A")
        bookmarks.move(bookmark("https://a.example/"), Folder(id, "Reading"))
        fun folder() = runBlocking { (bookmarks.pinned(personal).first().single() as PinnedItem.Group).folder }
        assertEquals("Reading", folder().name)
        assertFalse(folder().collapsed)

        bookmarks.renameFolder(folder(), "Later")
        bookmarks.renameFolder(folder(), "   ")
        bookmarks.setCollapsed(folder(), true)
        assertEquals("Later" to true, folder().name to folder().collapsed)
        assertNull(bookmarks.addFolder(personal, ""))
        assertNull(bookmarks.addFolder(personal, "x".repeat(FolderName.MAX_LENGTH + 1)))

        bookmarks.deleteFolder(folder())
        assertEquals(listOf("A"), shape())
        assertNull(bookmark("https://a.example/").folderId)
    }

    @Test
    fun aBookmarkGetsAnotherNameButNeverABlankOne() = runBlocking {
        bookmarks.add(personal, "https://a.example/", "A")
        bookmarks.rename(bookmark("https://a.example/"), "  Alpha ")
        bookmarks.rename(bookmark("https://a.example/"), "  ")
        assertEquals("Alpha", bookmark("https://a.example/").title)
    }

    @Test
    fun undoingAMoveClosesWhatAPinnedTabsMoveOpenedAndKeepsItsBookmark() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        profiles.activate(personal)
        val pinned = tabs.open(firstWindow(personal), "https://a.example/")
        bookmarks.pin(pinned, "https://a.example/", "A")
        val page = tabs.open(firstWindow(personal), "https://b.example/")
        val moved = tabs.move(listOf(Moving(pinned, "https://a.example/", null), Moving(page, "https://b.example/", "B")), firstWindow(work))
        assertEquals(2, moved.count { it.undoable })

        tabs.undoMove(firstWindow(personal), moved, shown = page)
        assertEquals(emptyList<String?>(), tabs.tabs(firstWindow(work)).first().map { it.url }.filter { it != null })
        assertEquals(listOf("https://b.example/"), open().map { it.url })
        assertEquals(listOf("https://a.example/"), marked().map { it.url })

        // A bookmark deleted while "Undo" shows leaves the moved Tab where it went.
        val again = tabs.open(firstWindow(personal), "https://a.example/")
        bookmarks.pin(again, "https://a.example/", "A")
        val second = tabs.move(listOf(Moving(again, "https://a.example/", null)), firstWindow(work))
        bookmarks.delete(bookmark("https://a.example/"))
        tabs.undoMove(firstWindow(personal), second, shown = again)
        assertEquals(listOf("https://a.example/"), tabs.tabs(firstWindow(work)).first().mapNotNull { it.url })
    }

    @Test
    fun pinningATabBookmarksItsPageAndMakesItThatBookmarksOnlyPinnedTab() = runBlocking {
        val first = tabs.open(firstWindow(personal), "https://a.example/")
        assertTrue(bookmarks.pin(first, "https://a.example/", "A"))
        val pin = bookmark("https://a.example/")
        assertEquals(pin.id, open().single { it.id == first }.bookmarkId)
        assertTrue(open().single { it.id == first }.isPinned)

        // Another Tab on the same page takes the pin over: the first is an ordinary Tab again.
        val second = tabs.open(firstWindow(personal), "https://a.example/")
        assertTrue(bookmarks.pin(second, "https://a.example/", "A again"))
        assertEquals(listOf(pin), marked())
        assertEquals(mapOf(first to null, second to pin.id), open().associate { it.id to it.bookmarkId })

        // Pinned to another page, the Tab leaves the first bookmark closed.
        assertTrue(bookmarks.pin(second, "https://b.example/", "B"))
        assertEquals(bookmark("https://b.example/").id, open().single { it.id == second }.bookmarkId)
        assertEquals(1, open().count { it.isPinned })

        assertFalse(bookmarks.pin(second, "data:text/html,<p>no</p>", "Not a web page"))
        tabs.close(first)
        assertFalse(bookmarks.pin(first, "https://c.example/", "Gone"))
        assertEquals(listOf("A", "B"), shape())
    }

    @Test
    fun anUnpinnedTabComesBackInItsPlaceAndFolderWithItsTab() = runBlocking {
        bookmarks.add(personal, "https://a.example/", "A")
        val folder = bookmarks.addFolder(personal, "Reading")!!
        bookmarks.add(personal, "https://c.example/", "C")
        val tab = tabs.open(firstWindow(personal), "https://b.example/")
        bookmarks.pin(tab, "https://b.example/", "Bee")
        bookmarks.move(bookmark("https://b.example/"), Folder(folder, "Reading"))
        bookmarks.move(bookmark("https://c.example/"), Folder(folder, "Reading"))
        val before = bookmark("https://b.example/")
        assertEquals(listOf("A", "Reading[Bee, C]"), shape())

        val removed = bookmarks.delete(before)!!
        assertEquals(listOf("A", "Reading[C]"), shape())
        assertNull(open().single { it.id == tab }.bookmarkId)

        assertTrue(bookmarks.restore(removed))
        assertEquals(listOf("A", "Reading[Bee, C]"), shape())
        assertEquals(before, bookmark("https://b.example/"))
        assertEquals(before.id, open().single { it.id == tab }.bookmarkId)
        // Once only.
        assertFalse(bookmarks.restore(removed))
    }

    @Test
    fun anUnpinnedTabWhoseFolderOrAddressChangedSinceComesBackAsWellAsItCan() = runBlocking {
        val folder = bookmarks.addFolder(personal, "Reading")!!
        bookmarks.add(personal, "https://a.example/", "A")
        bookmarks.add(personal, "https://b.example/", "B")
        bookmarks.move(bookmark("https://a.example/"), Folder(folder, "Reading"))
        val a = bookmarks.delete(bookmark("https://a.example/"))!!
        val b = bookmarks.delete(bookmark("https://b.example/"))!!
        // Its Folder is gone: it comes back at the top level.
        bookmarks.deleteFolder(Folder(folder, "Reading"))
        assertTrue(bookmarks.restore(a))
        assertEquals(listOf("A"), shape())
        // Its address was bookmarked again: the new bookmark stays, and the old one doesn't come back.
        bookmarks.add(personal, "https://b.example/", "B again")
        assertFalse(bookmarks.restore(b))
        assertEquals(listOf("A", "B again"), shape())
    }

    @Test
    fun aClosedPinnedTabOpensInANewTabAndAnOpenOneIsOnlyShown() = runBlocking {
        val other = tabs.open(firstWindow(personal), "https://other.example/")
        bookmarks.add(personal, "https://a.example/", "A")
        val pin = bookmark("https://a.example/")

        val opened = tabs.openPinned(pin.id, firstWindow(personal))!!.id
        val tab = open().single { it.id == opened }
        assertEquals(Triple("https://a.example/", "A", pin.id), Triple(tab.url, tab.title, tab.bookmarkId))
        assertTrue(tab.selected)

        tabs.select(other, WindowSlot.First)
        assertEquals(opened, tabs.openPinned(pin.id, firstWindow(personal))?.id)
        assertEquals(2, open().size)
        assertTrue(open().single { it.id == opened }.selected)

        // Closing its Tab keeps the bookmark, and it opens again later.
        tabs.close(opened)
        assertEquals(listOf(pin), marked())
        assertTrue(tabs.openPinned(pin.id, firstWindow(personal))?.id != opened)

        bookmarks.delete(pin)
        assertNull(tabs.openPinned(pin.id, firstWindow(personal))?.id)
        assertTrue(open().none { it.isPinned })
    }

    @Test
    fun aPinnedTabChosenOnTheStartPageTakesThatTabOrShowsItsOpenOne() = runBlocking {
        bookmarks.add(personal, "https://a.example/", "A")
        val pin = bookmark("https://a.example/")
        val other = tabs.open(firstWindow(personal), "https://other.example/")

        // Closed: the empty Tab becomes its Pinned Tab, and no other Tab opens.
        val empty = tabs.open(firstWindow(personal))
        assertEquals(empty, tabs.openPinnedIn(empty, pin.id, firstWindow(personal))?.id)
        val pinnedTab = open().single { it.id == empty }
        assertEquals(Triple("https://a.example/", "A", pin.id), Triple(pinnedTab.url, pinnedTab.title, pinnedTab.bookmarkId))
        assertTrue(pinnedTab.selected)
        assertEquals(2, open().size)

        // Open already: that Tab is shown, and the empty one closes.
        tabs.select(other, WindowSlot.First)
        val another = tabs.open(firstWindow(personal))
        assertEquals(empty, tabs.openPinnedIn(another, pin.id, firstWindow(personal))?.id)
        assertTrue(open().single { it.id == empty }.selected)
        assertTrue(open().none { it.id == another })

        // A bookmark of another Profile is never taken.
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        bookmarks.add(work, "https://w.example/", "W")
        val workPin = marked(work).single()
        val third = tabs.open(firstWindow(personal))
        assertNull(tabs.openPinnedIn(third, workPin.id, firstWindow(personal))?.id)
        assertNull(open().single { it.id == third }.url)

        bookmarks.delete(pin)
        assertNull(tabs.openPinnedIn(third, pin.id, firstWindow(personal))?.id)
    }

    @Test
    fun removingABookmarkLeavesItsTabOpenAsAnOrdinaryTab() = runBlocking {
        val tab = tabs.open(firstWindow(personal), "https://a.example/")
        bookmarks.pin(tab, "https://a.example/", "A")
        assertFalse(bookmarks.toggle(personal, "https://a.example/", "A"))
        assertEquals(listOf<Long?>(null), open().map { it.bookmarkId })

        bookmarks.pin(tab, "https://a.example/", "A")
        bookmarks.remove(personal, "https://a.example/")
        assertEquals(listOf<Long?>(null), open().map { it.bookmarkId })
        assertEquals(emptyList<Bookmark>(), marked())
    }

    @Test
    fun aToggleBookmarksAndPinsInOneStepAndTheNextToggleUndoesBoth() = runBlocking {
        val tab = tabs.open(firstWindow(personal), "https://a.example/")
        assertTrue(bookmarks.toggle(personal, "https://a.example/", "A", pinTab = tab))
        assertEquals(bookmark("https://a.example/").id, open().single().bookmarkId)

        // The second toggle removes the bookmark and leaves nothing pinned.
        assertFalse(bookmarks.toggle(personal, "https://a.example/", "A", pinTab = tab))
        assertEquals(emptyList<Bookmark>(), marked())
        assertEquals(listOf<Long?>(null), open().map { it.bookmarkId })

        // A Tab of another Profile is never taken.
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        assertTrue(bookmarks.toggle(work, "https://w.example/", "W", pinTab = tab))
        assertEquals(listOf<Long?>(null), open().map { it.bookmarkId })
        assertEquals(1, marked(work).size)
    }

    @Test
    fun foldersAndPinsBelongToTheirProfileAndGoWithIt() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val reading = bookmarks.addFolder(personal, "Reading")!!
        bookmarks.add(work, "https://w.example/", "W")
        val atWork = marked(work).single()

        // A bookmark can't be moved into another Profile's Folder.
        bookmarks.move(atWork, Folder(reading, "Reading"))
        assertEquals(listOf("W"), shape(work))
        assertEquals(listOf("Reading[]"), shape())
        // Nor put in order from another Profile.
        bookmarks.reorder(personal, listOf(PinnedItem.Page(atWork)))
        assertEquals(atWork, marked(work).single())

        bookmarks.addFolder(work, "Projects")
        assertTrue(profiles.delete(work))
        assertEquals(emptyList<String>(), shape(work))
        assertNull(bookmarks.addFolder(work, "Late"))
        assertEquals(listOf("Reading[]"), shape())
    }

    @Test
    fun aTabIsGroupedInAFolderOfItsOwnProfileAndLeftOutWhenTheFolderGoes() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val reading = bookmarks.addFolder(personal, "Reading")!!
        val projects = bookmarks.addFolder(work, "Projects")!!
        val news = tabs.open(firstWindow(personal), "https://news.example/")
        fun folderOf(id: app.jrny.browser.tab.TabId) = runBlocking { open().single { it.id == id }.folderId }

        tabs.setFolder(news, reading)
        assertEquals(reading, folderOf(news))
        // Another Profile's Folder takes it out instead of holding it.
        tabs.setFolder(news, projects)
        assertNull(folderOf(news))

        tabs.setFolder(news, reading)
        tabs.setFolder(news, null)
        assertNull(folderOf(news))

        // Reopened, a closed Tab goes back in its Folder.
        tabs.setFolder(news, reading)
        val back = tabs.reopen(tabs.closeRemembering(news, "https://news.example/", "News")!!, atEnd = false, firstWindow(personal))!!
        assertEquals(reading, folderOf(back))

        // Deleting the Folder leaves its Tab open, in no Folder, and one reopened after comes back in none.
        val other = tabs.open(firstWindow(personal), "https://other.example/")
        tabs.setFolder(other, reading)
        val closed = tabs.closeRemembering(other, "https://other.example/", "Other")!!
        bookmarks.deleteFolder(Folder(reading, "Reading"))
        assertEquals("https://news.example/" to null, open().single { it.id == back }.let { it.url to it.folderId })
        assertNull(folderOf(tabs.reopen(closed, atEnd = true, firstWindow(closed.profileId))!!))
    }

    @Test
    fun foldersGoInFoldersInOneOrderAndNeverIntoThemselves() = runBlocking {
        val work = bookmarks.addFolder(personal, "Work")!!
        bookmarks.add(personal, "https://mail.example/", "Mail")
        bookmarks.move(bookmark("https://mail.example/"), folder(work))
        val clients = bookmarks.addFolder(personal, "Clients", folder(work))!!
        bookmarks.add(personal, "https://acme.example/", "Acme")
        bookmarks.move(bookmark("https://acme.example/"), folder(clients))
        // What a Folder holds keeps one order, its Folders among its bookmarks.
        assertEquals(listOf("Work[Mail, Clients[Acme]]"), shape())

        // Work can't go into itself or into Clients; Clients goes out and back in.
        assertFalse(bookmarks.moveFolder(folder(work), folder(work)))
        assertFalse(bookmarks.moveFolder(folder(work), folder(clients)))
        assertTrue(bookmarks.moveFolder(folder(clients), null))
        assertEquals(listOf("Work[Mail]", "Clients[Acme]"), shape())
        assertTrue(bookmarks.moveFolder(folder(clients), folder(work)))
        assertEquals(listOf("Work[Mail, Clients[Acme]]"), shape())

        // Deleting Work gives Mail and Clients to the top level, in their places.
        bookmarks.deleteFolder(folder(work))
        assertEquals(listOf("Mail", "Clients[Acme]"), shape())
    }

    @Test
    fun aFolderIsAtMostEightDeepAndAnotherProfilesFolderTakesNothing() = runBlocking {
        var parent: Folder? = null
        repeat(FolderTree.MAX_DEPTH) { parent = folder(bookmarks.addFolder(personal, "Level $it", parent)!!) }
        // The 8th level holds no Folder.
        assertNull(bookmarks.addFolder(personal, "Too deep", parent))
        val loose = folder(bookmarks.addFolder(personal, "Loose")!!)
        assertFalse(bookmarks.moveFolder(loose, parent))

        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val theirs = Folder(bookmarks.addFolder(work, "Theirs")!!, "Theirs")
        assertFalse(bookmarks.moveFolder(loose, theirs))
        assertNull(bookmarks.addFolder(personal, "Across", theirs))
    }

    @Test
    fun aRemovedBookmarkComesBackInItsInnerFolderOrAtTheTopWhenThatWent() = runBlocking {
        val work = bookmarks.addFolder(personal, "Work")!!
        val clients = bookmarks.addFolder(personal, "Clients", folder(work))!!
        bookmarks.add(personal, "https://acme.example/", "Acme")
        bookmarks.move(bookmark("https://acme.example/"), folder(clients))
        val removed = bookmarks.delete(bookmark("https://acme.example/"))!!
        assertTrue(bookmarks.restore(removed))
        assertEquals(listOf("Work[Clients[Acme]]"), shape())

        val again = bookmarks.delete(bookmark("https://acme.example/"))!!
        bookmarks.deleteFolder(folder(clients))
        assertTrue(bookmarks.restore(again))
        assertEquals(listOf("Work[]", "Acme"), shape())
    }

    /** Bookmarks deleted together come back together, each in its Folder and place, with its Pinned Tab. */
    @Test
    fun bookmarksDeletedTogetherComeBackInTheirPlaces() = runBlocking {
        val travel = bookmarks.addFolder(personal, "Travel")!!
        bookmarks.add(personal, "https://a.example/", "A")
        bookmarks.add(personal, "https://b.example/", "B")
        bookmarks.move(bookmark("https://b.example/"), folder(travel))
        bookmarks.add(personal, "https://c.example/", "C")
        bookmarks.move(bookmark("https://c.example/"), folder(travel))
        val pinned = tabs.open(firstWindow(personal), "https://d.example/")
        bookmarks.pin(pinned, "https://d.example/", "D")
        val before = shape()
        assertEquals(listOf("Travel[B, C]", "A", "D"), before)

        val removed = bookmarks.deleteAll(listOf(bookmark("https://b.example/"), bookmark("https://a.example/"), bookmark("https://d.example/")))
        assertEquals(3, removed.size)
        assertEquals(listOf("Travel[C]"), shape())
        assertEquals(null, open().single { it.id == pinned }.bookmarkId)

        assertEquals(3, bookmarks.restoreAll(removed))
        assertEquals(before, shape())
        assertEquals(bookmark("https://d.example/").id, open().single { it.id == pinned }.bookmarkId)
        // Only once: what is back isn't added again.
        assertEquals(0, bookmarks.restoreAll(removed))
        assertEquals(before, shape())
    }

    @Test
    fun aDeletedFolderComesBackInItsPlaceWithItsLookAndWhatItHeld() = runBlocking {
        val travel = bookmarks.addFolder(personal, "Travel")!!
        val japan = bookmarks.addFolder(personal, "Japan", folder(travel))!!
        val kyoto = bookmarks.addFolder(personal, "Kyoto", folder(japan))!!
        bookmarks.add(personal, "https://tokyo.example/", "Tokyo")
        bookmarks.move(bookmark("https://tokyo.example/"), folder(japan))
        bookmarks.add(personal, "https://temple.example/", "Temple")
        bookmarks.move(bookmark("https://temple.example/"), folder(kyoto))
        bookmarks.add(personal, "https://rome.example/", "Rome")
        bookmarks.move(bookmark("https://rome.example/"), folder(travel))
        bookmarks.setFolderColor(folder(japan), ProfileColor.Teal)
        bookmarks.setCollapsed(folder(japan), true)
        val trains = tabs.open(firstWindow(personal), "https://trains.example/")
        tabs.setFolder(trains, japan)
        val before = shape()
        assertEquals(listOf("Travel[Japan[Kyoto[Temple], Tokyo], Rome]"), before)

        val removed = bookmarks.deleteFolder(folder(japan))!!
        assertEquals(listOf("Travel[Kyoto[Temple], Tokyo, Rome]"), shape())
        assertEquals(travel, open().single { it.id == trains }.folderId)
        assertTrue(bookmarks.restoreFolder(removed))
        assertEquals(before, shape())
        val back = folder(japan)
        assertEquals(ProfileColor.Teal, back.color)
        assertTrue(back.collapsed)
        assertEquals(travel, back.parentId)
        assertEquals(japan, open().single { it.id == trains }.folderId)
        // Only once.
        assertFalse(bookmarks.restoreFolder(removed))

        // What the person moved meanwhile stays where they put it.
        val again = bookmarks.deleteFolder(folder(japan))!!
        bookmarks.move(bookmark("https://tokyo.example/"), null)
        assertTrue(bookmarks.restoreFolder(again))
        assertEquals(listOf("Travel[Japan[Kyoto[Temple]], Rome]", "Tokyo"), shape())

        // Its parent gone meanwhile, it comes back at the top level, with what is still where the delete put it.
        val third = bookmarks.deleteFolder(folder(japan))!!
        bookmarks.deleteFolder(folder(travel))
        assertTrue(bookmarks.restoreFolder(third))
        assertEquals(listOf("Japan[]", "Kyoto[Temple]", "Rome", "Tokyo"), shape().sorted())

        // Kept on disk while its Undo is offered, it reads back the same.
        val kept = bookmarks.deleteFolder(folder(kyoto))!!
        val row = bookmarks.keepRemovedFolder(kept)
        assertEquals(kept, bookmarks.removedFolder(row))
        bookmarks.forgetRemovedFolder(row)
        assertNull(bookmarks.removedFolder(row))
    }

    /**
     * Hundreds of random adds, moves, deletes and Undos against the database: every Folder stays
     * listed once, in a parent of its own Profile that is there, never within itself and never
     * deeper than 8, and every bookmark in a Folder that is there.
     */
    @Test
    fun noOrderOfMovesDeletesAndUndosBreaksTheTree() = runBlocking {
        val random = Random(31)
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        bookmarks.addFolder(work, "Theirs")
        var url = 0
        val removed = ArrayList<RemovedBookmark>()
        val removedFolders = ArrayList<RemovedFolder>()
        repeat(600) {
            val tree = bookmarks.pinned(personal).first()
            val folders = tree.allFolders()
            val marks = marked()
            val someFolder = folders.randomOrNull(random)?.takeIf { random.nextInt(4) > 0 }
            when (random.nextInt(9)) {
                0 -> bookmarks.addFolder(personal, "F$it", someFolder)
                1 -> folders.randomOrNull(random)?.let { bookmarks.moveFolder(it, someFolder) }
                2 -> folders.randomOrNull(random)?.let { bookmarks.deleteFolder(it) }?.let(removedFolders::add)
                7 -> removedFolders.removeLastOrNull()?.let { bookmarks.restoreFolder(it) }
                // An older delete's Undo, after other changes: whatever it finds, the tree holds.
                8 -> removedFolders.removeFirstOrNull()?.let { bookmarks.restoreFolder(it) }
                3 -> {
                    bookmarks.add(personal, "https://site${url++}.example/", "S$url")
                    bookmarks.move(bookmark("https://site${url - 1}.example/"), someFolder)
                }
                4 -> marks.randomOrNull(random)?.let { bookmarks.move(it, someFolder) }
                5 -> marks.randomOrNull(random)?.let { bookmarks.delete(it) }?.let(removed::add)
                else -> removed.removeLastOrNull()?.let { bookmarks.restore(it) }
            }
            checkTree()
        }
    }

    private suspend fun checkTree() {
        val rows = database.query("SELECT id, profileId, parentId FROM folders", null).use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getLong(0), c.getLong(1), if (c.isNull(2)) null else c.getLong(2))) }
        }
        val byId = rows.associateBy { it.first }
        rows.forEach { (id, profile, parent) ->
            if (parent != null) assertEquals("$id's parent is of its Profile and there", profile, byId[parent]?.second)
            var at: Long? = id
            var depth = 0
            while (at != null) {
                depth++
                assertTrue("$id is within itself or too deep", depth <= FolderTree.MAX_DEPTH)
                at = byId[at]?.third
            }
        }
        val listed = bookmarks.pinned(personal).first().allFolders().map { it.id }
        assertEquals("each Folder listed once", rows.filter { it.second == personal.value.toLong() }.map { it.first }.sorted(), listed.sorted())
        val folderIds = byId.keys
        marked().forEach { assertTrue("${it.url} is in a Folder that is there", it.folderId == null || it.folderId in folderIds) }
    }
}
