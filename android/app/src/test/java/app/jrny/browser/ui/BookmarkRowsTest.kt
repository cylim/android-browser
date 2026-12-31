package app.jrny.browser.ui

import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

/** The rows of the Bookmarks panel and its search (SPEC, "Pinned Tabs"). */
class BookmarkRowsTest {

    private val work = Folder(1, "Work")
    private val clients = Folder(2, "Clients", parentId = 1)
    private val bookmarks = listOf(
        Bookmark(1, "https://loose.example/", "Loose"),
        Bookmark(2, "https://mail.example/", "Mail", folderId = 1),
        Bookmark(3, "https://alpha.example/", "Alpha", folderId = 2),
        Bookmark(4, "https://cafe.example/", "Café"),
    )

    private fun names(rows: List<Any>) = rows.map { if (it is FolderHeadingRow) "[${it.path}]" else (it as Bookmark).title }

    @Test
    fun looseBookmarksComeFirstThenEachFolderOverItsOwn() {
        assertEquals(listOf("Loose", "Café", "[Work]", "Mail", "[Work / Clients]", "Alpha"), names(BookmarkRows(bookmarks, listOf(work, clients)).all))
    }

    @Test
    fun theSearchFindsAnAccentHoweverItIsWrittenAndABookmarkByItsFolder() {
        val decomposed = bookmarks.map { if (it.id == 4L) it.copy(title = Normalizer.normalize("Café", Normalizer.Form.NFD)) else it }
        val rows = BookmarkRows(decomposed, listOf(work, clients))
        assertEquals(listOf(4L), rows.matching("CAFÉ").map { it.id })
        assertEquals(listOf(4L), rows.matching(Normalizer.normalize("café", Normalizer.Form.NFD)).map { it.id })
        // A Folder's name finds what is in it and in the Folders inside it.
        assertEquals(listOf(2L, 3L), rows.matching("work").map { it.id })
        assertEquals(listOf(3L), rows.matching("clients").map { it.id })
        // Every word, in any order: a name and its Folder.
        assertEquals(listOf(3L), rows.matching("alpha work").map { it.id })
        assertEquals(listOf(3L), rows.matching("CLIENTS  alpha").map { it.id })
        assertEquals(emptyList<Long>(), rows.matching("alpha mail").map { it.id })
    }

    @Test
    fun tenThousandBookmarksInAThousandFoldersAreListedAndSearchedQuickly() {
        val folders = (1..1_000L).map { Folder(it, "Folder $it") }
        val many = (0 until 10_000).map { Bookmark(it.toLong(), "https://site$it.example/", "Bookmark $it", folderId = it % 1_000L + 1) }
        val start = System.nanoTime()
        val rows = BookmarkRows(many, folders)
        assertEquals(11_000, rows.all.size)
        repeat(20) { rows.matching("bookmark 99") }
        val took = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $took ms", took < 2_000)
    }
}
