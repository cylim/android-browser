package app.jrny.browser.backup

import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.PinnedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bookmarks as the `bookmarks.html` file other browsers import (SPEC, "Bookmark files"). */
class BookmarksHtmlTest {

    @Test
    fun foldersKeepTheirBookmarksAndEverythingKeepsItsOrder() {
        val html = BookmarksHtml.write(
            listOf(
                PinnedItem.Page(Bookmark(1, "https://example.com/", "Example")),
                PinnedItem.Group(
                    Folder(
                        2,
                        "Docs",
                        items = listOf(
                            Bookmark(3, "https://developer.android.com/", "Android", folderId = 2),
                            Bookmark(4, "https://kotlinlang.org/", "Kotlin", folderId = 2),
                        ).map { PinnedItem.Page(it) },
                    ),
                ),
                PinnedItem.Page(Bookmark(5, "https://example.org/", "Last")),
            ),
        )
        assertEquals(
            """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <!-- This is an automatically generated file.
                 It will be read and overwritten.
                 DO NOT EDIT! -->
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
                <DT><A HREF="https://example.com/">Example</A>
                <DT><H3>Docs</H3>
                <DL><p>
                    <DT><A HREF="https://developer.android.com/">Android</A>
                    <DT><A HREF="https://kotlinlang.org/">Kotlin</A>
                </DL><p>
                <DT><A HREF="https://example.org/">Last</A>
            </DL><p>

            """.trimIndent(),
            html,
        )
    }

    @Test
    fun nothingInANameOrAddressEndsATagOrAQuote() {
        val html = BookmarksHtml.write(
            listOf(
                PinnedItem.Page(Bookmark(1, "https://example.com/?a=1&b=\"2\"", "<script>alert('x')</script> & co")),
                PinnedItem.Group(Folder(2, "Tom & \"Jerry\" <3")),
            ),
        )
        assertTrue(html.contains("HREF=\"https://example.com/?a=1&b=%222%22\""))
        assertTrue(html.contains(">&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; co</A>"))
        assertTrue(html.contains("<H3>Tom &amp; &quot;Jerry&quot; &lt;3</H3>"))
        assertFalse(html.contains("<script>"))
    }

    @Test
    fun bookmarksAndFoldersCarryTheDateTheyWereMadeInSeconds() {
        val html = BookmarksHtml.write(
            listOf(
                PinnedItem.Page(Bookmark(1, "https://example.com/", "Example", createdAt = 1_700_000_000_999)),
                PinnedItem.Group(Folder(2, "Docs", createdAt = 1_650_000_000_000)),
            ),
        )
        assertTrue(html.contains("<DT><A HREF=\"https://example.com/\" ADD_DATE=\"1700000000\">Example</A>"))
        assertTrue(html.contains("<DT><H3 ADD_DATE=\"1650000000\">Docs</H3>"))
    }

    @Test
    fun aBookmarkWithoutATitleIsNamedByItsAddress() {
        val html = BookmarksHtml.write(listOf(PinnedItem.Page(Bookmark(1, "https://example.com/page", " "))))
        assertTrue(html.contains("<A HREF=\"https://example.com/page\">https://example.com/page</A>"))
    }

    @Test
    fun noBookmarksIsAnEmptyList() {
        assertTrue(BookmarksHtml.write(emptyList()).endsWith("<DL><p>\n</DL><p>\n"))
    }
}
