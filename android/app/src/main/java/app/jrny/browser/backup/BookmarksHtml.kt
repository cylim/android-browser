package app.jrny.browser.backup

import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.PinnedItem

/**
 * A Profile's bookmarks as a Netscape bookmark file, the `bookmarks.html` other browsers import
 * (SPEC, "Bookmark files"), in the shape Firefox writes it. Folders keep their bookmarks and the
 * Folders inside them, and everything keeps its order and the date it was made.
 */
object BookmarksHtml {

    fun write(pinned: List<PinnedItem>): String = buildString {
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        append("<!-- This is an automatically generated file.\n     It will be read and overwritten.\n     DO NOT EDIT! -->\n")
        append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        append("<TITLE>Bookmarks</TITLE>\n")
        append("<H1>Bookmarks</H1>\n")
        append("<DL><p>\n")
        items(pinned, INDENT)
        append("</DL><p>\n")
    }

    private fun StringBuilder.items(items: List<PinnedItem>, indent: String) {
        items.forEach { item ->
            when (item) {
                is PinnedItem.Page -> bookmark(item.bookmark, indent)
                is PinnedItem.Group -> {
                    val folder = item.folder
                    append(indent).append("<DT><H3").append(date(folder.createdAt)).append(">").append(escape(folder.name)).append("</H3>\n")
                    append(indent).append("<DL><p>\n")
                    items(folder.items, indent + INDENT)
                    append(indent).append("</DL><p>\n")
                }
            }
        }
    }

    private fun StringBuilder.bookmark(bookmark: Bookmark, indent: String) {
        // A bookmark without a title shows its address, as it does in Okapi.
        val title = bookmark.title.ifBlank { bookmark.url }
        append(indent).append("<DT><A HREF=\"").append(address(bookmark.url)).append("\"").append(date(bookmark.createdAt)).append(">")
            .append(escape(title)).append("</A>\n")
    }

    /** ADD_DATE in seconds, as Chrome and Firefox write it, or nothing for an unknown date. */
    private fun date(ms: Long): String = if (ms > 0) " ADD_DATE=\"${ms / 1000}\"" else ""

    /**
     * An address as Firefox writes one: a quote escaped as `%22`, which every reader takes as the
     * same address, whether it decodes entities in it or not.
     */
    private fun address(url: String): String = url.replace("\"", "%22")

    /** Text as HTML reads it back: nothing in it can end a tag or a quote. */
    private fun escape(text: String): String = buildString(text.length) {
        text.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    private const val INDENT = "    "
}
