package app.jrny.browser.library

import app.jrny.browser.library.BookmarkImport.Step.NewBookmark
import app.jrny.browser.library.BookmarkImport.Step.NewFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a bookmark file adds to a Profile (SPEC, "Bookmark files"). */
class BookmarkImportTest {

    /** A bookmark in the Folder at [folder], its path written "Work / Clients". */
    private fun bookmark(url: String, folder: String? = null) = FileEntry.Bookmark(url, url.substringAfter("//"), 1L, folder?.split(" / "))

    /** A Folder at [path], written "Work / Clients". */
    private fun folder(path: String, addedAt: Long? = null) = FileEntry.Folder(path.split(" / "), addedAt)

    @Test
    fun theFilesBookmarksAndFoldersComeInItsOrderAndWhatIsHereStays() {
        val file = BookmarkFile(
            listOf(
                bookmark("https://a.example/"),
                folder("Work", 5L),
                bookmark("https://here.example/", "Work"),
                bookmark("https://b.example/", "Work"),
                folder("reading"),
                bookmark("https://c.example/", "reading"),
                // A Folder no new bookmark goes in isn't added.
                folder("Old"),
                bookmark("https://here.example/", "Old"),
            ),
            notWeb = 2,
        )
        val plan = BookmarkImport.plan(file, have = setOf("https://here.example/"), haveFolders = setOf("reading"))
        assertEquals(
            listOf(
                NewBookmark("https://a.example/", "a.example/", 1L, null),
                NewFolder("work", null, "Work", 5L),
                NewBookmark("https://b.example/", "b.example/", 1L, "work"),
                // The Profile's own "Reading" takes it.
                NewBookmark("https://c.example/", "c.example/", 1L, "reading"),
            ),
            plan.steps,
        )
        assertEquals(3, plan.bookmarks)
        assertEquals(1, plan.folders)
        assertEquals(2, plan.already)
        assertEquals(2, plan.notWeb)
    }

    @Test
    fun theSameFileImportedAgainAddsNothing() {
        val file = BookmarkFile(listOf(folder("Work"), bookmark("https://a.example/", "Work"), bookmark("https://b.example/")))
        val first = BookmarkImport.plan(file, emptySet(), emptySet())
        val urls = first.steps.filterIsInstance<NewBookmark>().map { it.url }.toSet()
        val folders = first.steps.filterIsInstance<NewFolder>().map { it.key }.toSet()
        val again = BookmarkImport.plan(file, urls, folders)
        assertTrue(again.steps.isEmpty())
        assertEquals(2, again.already)
    }

    @Test
    fun aProfileHoldsAtMostItsLimitOfBookmarksAndFolders() {
        val have = (1 until BookmarkImport.MAX_BOOKMARKS).map { "https://have.example/$it" }.toSet()
        val full = BookmarkImport.plan(BookmarkFile(listOf(bookmark("https://one.example/"), bookmark("https://two.example/")), overLimit = 3), have, emptySet())
        assertEquals(1, full.bookmarks)
        assertEquals(1 + 3, full.overLimit)

        val folders = (1..BookmarkImport.MAX_FOLDERS).map { "f$it" }.toSet()
        val noRoom = BookmarkImport.plan(BookmarkFile(listOf(folder("New"), bookmark("https://n.example/", "New"))), emptySet(), folders)
        // With no room for its Folder, the bookmark goes to the top level, and the Folder is counted as left out.
        assertEquals(listOf(NewBookmark("https://n.example/", "n.example/", 1L, null)), noRoom.steps)
        assertEquals(1, noRoom.overLimit)

        // Empty Folders take no room: with one place left, the Folder that gets a bookmark has it.
        val almost = folders.drop(1).toSet()
        val file = BookmarkFile(
            listOf(folder("Empty"), folder("A"), bookmark("https://a.example/", "A"), folder("B"), bookmark("https://b.example/", "B"), bookmark("https://b2.example/", "B")),
        )
        val plan = BookmarkImport.plan(file, emptySet(), almost)
        assertEquals(listOf("A"), plan.steps.filterIsInstance<NewFolder>().map { it.name })
        assertEquals(listOf("a", null, null), plan.steps.filterIsInstance<NewBookmark>().map { it.folder })
        assertEquals(1, plan.overLimit)
    }

    @Test
    fun foldersWithinFoldersComeInsideTheFolderHereAtTheirPath() {
        val file = BookmarkFile(
            listOf(
                folder("work"),
                bookmark("https://mail.example/", "work"),
                folder("work / Clients"),
                // A Folder that holds only a Folder comes, since that one gets a bookmark.
                folder("work / Clients / Alpha"),
                bookmark("https://beta.example/", "work / Clients / Alpha"),
                folder("Home"),
                folder("Home / Clients"),
                bookmark("https://family.example/", "Home / Clients"),
            ),
        )
        val plan = BookmarkImport.plan(file, emptySet(), setOf("work"))
        assertEquals(
            listOf(
                NewFolder("work\nclients", "work", "Clients", null),
                NewFolder("work\nclients\nalpha", "work\nclients", "Alpha", null),
                NewFolder("home", null, "Home", null),
                NewFolder("home\nclients", "home", "Clients", null),
            ),
            plan.steps.filterIsInstance<NewFolder>(),
        )
        assertEquals(listOf("work", "work\nclients\nalpha", "home\nclients"), plan.steps.filterIsInstance<NewBookmark>().map { it.folder })
    }

    @Test
    fun aFoldersBookmarksGoToTheFolderItIsInWhenThereIsNoRoomForIt() {
        val folders = (1 until BookmarkImport.MAX_FOLDERS).map { "f$it" }.toSet()
        val file = BookmarkFile(listOf(folder("Work"), folder("Work / Clients"), bookmark("https://a.example/", "Work / Clients")))
        val plan = BookmarkImport.plan(file, emptySet(), folders)
        assertEquals(listOf("work"), plan.steps.filterIsInstance<NewFolder>().map { it.key })
        assertEquals(listOf("work"), plan.steps.filterIsInstance<NewBookmark>().map { it.folder })
        assertEquals(1, plan.overLimit)
    }

    @Test
    fun inANewFolderEverythingGoesInOneClosedTopLevelFolderWithTheFilesTreeInside() {
        val file = BookmarkFile(listOf(bookmark("https://a.example/"), folder("Work"), bookmark("https://b.example/", "Work"), bookmark("https://here.example/")))
        val plan = BookmarkImport.plan(file, have = setOf("https://here.example/"), haveFolders = setOf("work"), into = "Imported bookmarks")
        assertEquals("Imported bookmarks", plan.into)
        assertEquals(
            listOf(
                NewFolder("imported bookmarks", null, "Imported bookmarks", null, collapsed = true),
                NewBookmark("https://a.example/", "a.example/", 1L, "imported bookmarks"),
                // The file's Work goes inside it, not into the Profile's own Work.
                NewFolder("imported bookmarks\nwork", "imported bookmarks", "Work", null),
                NewBookmark("https://b.example/", "b.example/", 1L, "imported bookmarks\nwork"),
            ),
            plan.steps,
        )
        assertEquals(1, plan.already)
        // Without the choice the file keeps its places.
        assertEquals(null, BookmarkImport.plan(file, setOf("https://here.example/"), setOf("work"), into = null).into)
    }

    @Test
    fun aProfileWithTheMostFoldersGetsNoNewFolderAndTheQuestionOffersNone() {
        val folders = (1..BookmarkImport.MAX_FOLDERS).map { "f$it" }.toSet()
        val file = BookmarkFile(listOf(bookmark("https://a.example/"), bookmark("https://b.example/")))
        val plan = BookmarkImport.plan(file, emptySet(), folders, into = "Imported bookmarks")
        // No switch for a Folder that can't come: the bookmarks keep the file's places, as without it.
        assertEquals(null, plan.into)
        assertEquals(BookmarkImport.plan(file, emptySet(), folders), plan)
    }

    @Test
    fun theNewFoldersNameIsOneTheTopLevelDoesntHaveAndFitsAName() {
        assertEquals("Imported bookmarks", BookmarkImport.freeName("Imported bookmarks", setOf("imported bookmarks\nwork")))
        assertEquals("Imported bookmarks 2", BookmarkImport.freeName("Imported bookmarks", setOf("imported bookmarks")))
        assertEquals("Imported bookmarks 3", BookmarkImport.freeName("Imported bookmarks", setOf("IMPORTED BOOKMARKS".lowercase(), "imported bookmarks 2")))
        val long = "x".repeat(50)
        assertEquals("x".repeat(40), BookmarkImport.freeName(long, emptySet()))
        assertEquals("x".repeat(38) + " 2", BookmarkImport.freeName(long, setOf("x".repeat(40))))
    }

    @Test
    fun inANewFolderTheFilesDeepestFolderJoinsTheOneItIsIn() {
        val deep = (1..FolderTree.MAX_DEPTH).joinToString(" / ") { "L$it" }
        val file = BookmarkFile((1..FolderTree.MAX_DEPTH).map { folder((1..it).joinToString(" / ") { n -> "L$n" }) } + bookmark("https://deep.example/", deep))
        val plan = BookmarkImport.plan(file, emptySet(), emptySet(), into = "In")
        val placed = plan.steps.filterIsInstance<NewBookmark>().single().folder!!
        assertEquals(FolderTree.MAX_DEPTH, placed.split("\n").size)
        assertEquals(FolderTree.MAX_DEPTH, plan.folders)
    }
}
