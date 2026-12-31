package app.jrny.browser.ui

import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.FolderTree
import app.jrny.browser.library.SearchText

/** A Folder's heading in the Bookmarks panel, with its [path], "Work / Clients". */
internal class FolderHeadingRow(val folder: Folder, val path: String)

/**
 * The rows of the Bookmarks panel for a Profile's [bookmarks] and [folders], built once for each
 * change of either: with 10,000 bookmarks in 1,000 Folders, a keystroke in the search field only
 * looks through text folded beforehand.
 */
internal class BookmarkRows(bookmarks: List<Bookmark>, folders: List<Folder>) {
    private val byId = folders.associateBy { it.id }

    private fun pathOf(folder: Folder): String =
        generateSequence(folder) { it.parentId?.let(byId::get) }.take(FolderTree.MAX_DEPTH).toList().asReversed().joinToString(" / ") { it.name }

    private val paths = folders.associate { it.id to pathOf(it) }

    /** The bookmarks outside a Folder, then each Folder's heading over its bookmarks. */
    val all: List<Any> = run {
        val inFolder = bookmarks.groupBy { it.folderId }
        bookmarks.filter { it.folderId !in byId } +
            folders.flatMap { folder -> listOf(FolderHeadingRow(folder, paths.getValue(folder.id))) + inFolder[folder.id].orEmpty() }
    }

    /** Each bookmark with its name, address and Folder's path, folded by [SearchText]. Made only once something is searched for. */
    private val searched by lazy(LazyThreadSafetyMode.NONE) {
        bookmarks.map { it to SearchText.fold(it.title + "\n" + it.url + "\n" + it.folderId?.let(paths::get).orEmpty()) }
    }

    /**
     * The bookmarks whose name, address or Folder's path holds each word of [query], in any
     * order, ignoring case and how an accent is written, in one list.
     */
    fun matching(query: String): List<Bookmark> {
        val words = SearchText.words(query)
        return searched.filter { (_, folded) -> words.all { it in folded } }.map { it.first }
    }
}
