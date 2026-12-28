package app.jrny.browser.library

import app.jrny.browser.library.BookmarkImport.Step.NewBookmark
import app.jrny.browser.library.BookmarkImport.Step.NewFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a bookmark file adds to a Profile (SPEC, "Bookmark files"). */
class BookmarkImportTest {

    private fun bookmark(url: String, folder: String? = null) = FileEntry.Bookmark(url, url.substringAfter("//"), 1L, folder)

    @Test
    fun theFilesBookmarksAndFoldersComeInItsOrderAndWhatIsHereStays() {
        val file = BookmarkFile(
            listOf(
                bookmark("https://a.example/"),
                FileEntry.Folder("Work", 5L),
                bookmark("https://here.example/", "Work"),
                bookmark("https://b.example/", "Work"),
                FileEntry.Folder("reading"),
                bookmark("https://c.example/", "reading"),
                // A Folder no new bookmark goes in isn't added.
                FileEntry.Folder("Old"),
                bookmark("https://here.example/", "Old"),
            ),
            notWeb = 2,
        )
        val plan = BookmarkImport.plan(file, have = setOf("https://here.example/"), haveFolders = setOf("reading"))
        assertEquals(
            listOf(
                NewBookmark("https://a.example/", "a.example/", 1L, null),
                NewFolder("work", "Work", 5L),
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
        val file = BookmarkFile(listOf(FileEntry.Folder("Work"), bookmark("https://a.example/", "Work"), bookmark("https://b.example/")))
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
        val noRoom = BookmarkImport.plan(BookmarkFile(listOf(FileEntry.Folder("New"), bookmark("https://n.example/", "New"))), emptySet(), folders)
        // With no room for its Folder, the bookmark goes to the top level.
        assertEquals(listOf(NewBookmark("https://n.example/", "n.example/", 1L, null)), noRoom.steps)
    }
}
