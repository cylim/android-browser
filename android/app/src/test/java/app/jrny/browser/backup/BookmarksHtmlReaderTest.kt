package app.jrny.browser.backup

import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.BookmarkFile
import app.jrny.browser.library.BookmarkImport
import app.jrny.browser.library.FileEntry
import app.jrny.browser.library.FileEntry.Folder
import app.jrny.browser.library.FolderName
import app.jrny.browser.library.PinnedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import app.jrny.browser.library.Folder as OkapiFolder

/**
 * Reading the bookmark files other browsers export (SPEC, "Bookmark files"). The files in
 * `test/resources/bookmarks` are built in the shape each browser's exporter writes: Chrome, Edge
 * and Brave from Chromium's `bookmark_html_writer.cc`, Firefox from `BookmarkHTMLUtils.sys.mjs`.
 * Safari's exporter isn't public, so its file follows the shape its exports are shown with. None
 * was exported by the browser itself.
 */
class BookmarksHtmlReaderTest {

    private val now = 1_800_000_000_000L

    private fun read(html: String): BookmarkFile = BookmarksHtmlReader.read(html.byteInputStream(Charsets.UTF_8), now)

    private fun fixture(name: String): BookmarkFile =
        BookmarksHtmlReader.read(checkNotNull(javaClass.getResourceAsStream("/bookmarks/$name")) { name }, now)

    /** A bookmark in the Folder at [folder], its path written "Work / Clients". */
    private fun bookmark(url: String, title: String, seconds: Long? = null, folder: String? = null) =
        FileEntry.Bookmark(url, title, seconds?.let { it * 1000 }, folder?.split(" / "))

    /** A Folder at [path], written "Work / Clients". */
    private fun folder(path: String, addedAt: Long? = null) = FileEntry.Folder(path.split(" / "), addedAt)

    /** What Chromium's file holds: the bar's bookmarks at the top, then the other and mobile ones, Folders within Folders inside them. */
    private val chromium = listOf(
        bookmark("https://news.example/", "News & weather", 1650000000),
        folder("Work", 1650000100_000),
        bookmark("https://mail.example/inbox", "Mail", 1650000200, "Work"),
        folder("Work / Clients", 1650000300_000),
        bookmark("https://alpha.example/", "Alpha <AG>", 1650000400, "Work / Clients"),
        bookmark("https://wiki.example/?a=1&b=2", "Wiki", 1650000500, "Work"),
        bookmark("https://recipes.example/", "Recipes", 1650000700),
        folder("Reading", 1650000800_000),
        bookmark("https://blog.example/post", "Long read", 1650000900, "Reading"),
        bookmark("https://m.example/", "From the phone", 1650001000),
    )

    @Test
    fun chromeEdgeAndBraveFilesComeInOrderWithTheirFoldersAndDates() {
        listOf("chrome.html", "edge.html", "brave.html").forEach { name ->
            val file = fixture(name)
            assertEquals(name, chromium, file.entries)
            // The bookmarklet.
            assertEquals(name, 1, file.notWeb)
        }
    }

    @Test
    fun aFirefoxFileComesInWithItsMenuToolbarAndOtherBookmarks() {
        val file = fixture("firefox.html")
        assertEquals(
            listOf(
                folder("Mozilla Firefox", 1650000000_000),
                bookmark("https://support.mozilla.org/products/firefox", "Get Help", 1650000010, "Mozilla Firefox"),
                bookmark("https://www.mozilla.org/about/", "About Us", 1650000020, "Mozilla Firefox"),
                bookmark("https://search.example/?q=%s", "Search \"quoted\" 'single'", 1650000040),
                bookmark("https://news.example/", "News", 1650000110),
                folder("Work", 1650000120_000),
                bookmark("https://mail.example/inbox", "Mail", 1650000140, "Work"),
                folder("Work / Clients", 1650000150_000),
                bookmark("https://alpha.example/", "Alpha", 1650000170, "Work / Clients"),
                folder("Other Bookmarks", 1650000300_000),
                bookmark("https://recipes.example/", "Recipes", 1650000310, "Other Bookmarks"),
            ),
            file.entries,
        )
        // The "Recent Tags" query.
        assertEquals(1, file.notWeb)
    }

    @Test
    fun aSafariFileComesInWithoutDates() {
        assertEquals(
            listOf(
                folder("Favourites"),
                bookmark("https://www.apple.com/", "Apple", folder = "Favourites"),
                folder("Favourites / Work"),
                bookmark("https://mail.example/inbox", "Mail", folder = "Favourites / Work"),
                folder("Reading List"),
                bookmark("https://blog.example/post", "Long read", folder = "Reading List"),
            ),
            fixture("safari.html").entries,
        )
    }

    @Test
    fun okapisOwnFileComesBackAsItWasWritten() {
        val html = BookmarksHtml.write(
            listOf(
                PinnedItem.Page(Bookmark(1, "https://example.com/?a=1&b=\"2\"", "Tom & \"Jerry\" <3", createdAt = 1_700_000_000_123)),
                PinnedItem.Group(OkapiFolder(2, "Docs", createdAt = 1_700_000_100_000, items = listOf(Bookmark(3, "https://kotlinlang.org/", "Kotlin", 2, 1_700_000_200_000)).map { PinnedItem.Page(it) })),
                PinnedItem.Page(Bookmark(4, "https://example.org/", "", createdAt = 0)),
            ),
        )
        assertEquals(
            listOf(
                bookmark("https://example.com/?a=1&b=%222%22", "Tom & \"Jerry\" <3", 1_700_000_000),
                folder("Docs", 1_700_000_100_000),
                bookmark("https://kotlinlang.org/", "Kotlin", 1_700_000_200, "Docs"),
                // Without a title, it is named by its address; without a date, it has none.
                bookmark("https://example.org/", "https://example.org/"),
            ),
            read(html).entries,
        )
    }

    @Test
    fun foldersWithinFoldersGoOutNestedAndComeBackInTheirPlaces() {
        val alpha = Bookmark(2, "https://alpha.example/", "Alpha", 3, 1_700_000_200_000)
        val clients = OkapiFolder(3, "Clients", createdAt = 1_700_000_100_000, items = listOf(PinnedItem.Page(alpha)), parentId = 1)
        val mail = Bookmark(4, "https://mail.example/", "Mail", 1, 1_700_000_300_000)
        val html = BookmarksHtml.write(
            listOf(
                PinnedItem.Group(OkapiFolder(1, "Work", createdAt = 1_700_000_000_000, items = listOf(PinnedItem.Group(clients), PinnedItem.Page(mail)))),
                // A name with the old separator in it is one Folder's name.
                PinnedItem.Group(OkapiFolder(5, "A / B", items = listOf(PinnedItem.Page(Bookmark(6, "https://ab.example/", "AB", 5, 0))))),
            ),
        )
        assertTrue(html, html.contains("<H3 ADD_DATE=\"1700000000\">Work</H3>\n    <DL><p>\n        <DT><H3 ADD_DATE=\"1700000100\">Clients</H3>"))
        assertEquals(
            listOf(
                folder("Work", 1_700_000_000_000),
                folder("Work / Clients", 1_700_000_100_000),
                bookmark("https://alpha.example/", "Alpha", 1_700_000_200, "Work / Clients"),
                bookmark("https://mail.example/", "Mail", 1_700_000_300, "Work"),
                FileEntry.Folder(listOf("A / B")),
                FileEntry.Bookmark("https://ab.example/", "AB", null, listOf("A / B")),
            ),
            read(html).entries,
        )
    }

    @Test
    fun onlyWebAddressesComeInAndTheRestAreCounted() {
        val file = read(
            listOf(
                "javascript:alert(1)", "data:text/html,<b>x</b>", "file:///etc/hosts", "ftp://files.example/",
                "chrome://settings", "about:blank", "http://", "https://user:pass@bank.example/", "", "  ",
                "HTTPS://Upper.example/", " https://spaced.example/a b ", "https://tabbed\n.example/",
            ).joinToString("\n") { "<DT><A HREF=\"$it\">x</A>" } + "\n<DT><A NAME=\"anchor\">not a bookmark</A>",
        )
        assertEquals(listOf("https://Upper.example/", "https://spaced.example/a%20b", "https://tabbed.example/"), file.entries.map { (it as FileEntry.Bookmark).url })
        assertEquals(10, file.notWeb)
    }

    @Test
    fun nothingInTheFileRunsOrJoinsANameButItsText() {
        val file = read(
            """
            <script>document.write('<DT><A HREF="https://injected.example/">x</A>')</script>
            <style>a { color: red }</style>
            <!-- <DT><A HREF="https://commented.example/">x</A> -->
            <DT><A HREF="https://a.example/" onclick="steal()" ICON="data:image/png;base64,AAAA">Ti<script>alert(1)</script>tle <b>bold</b> a &lt; b, 1 < 2</A>
            <DD>A description, which isn't the title
            """.trimIndent(),
        )
        assertEquals(listOf(bookmark("https://a.example/", "Title bold a < b, 1 < 2")), file.entries)
    }

    @Test
    fun entitiesAreDecodedAndUnknownOnesStay() {
        val file = read("<DT><A HREF=\"https://a.example/?x=1&amp;y=2&copy=3\">&#65;&#x42;&#0;&#xD800;&bogus; &amp &auml;&nbsp;&mdash;</A>")
        val only = file.entries.single() as FileEntry.Bookmark
        assertEquals("https://a.example/?x=1&y=2&copy=3", only.url)
        assertEquals("AB\uFFFD\uFFFD&bogus; &amp ä —", only.title)
    }

    @Test
    fun tagsInEitherCaseAndAttributesWithoutQuotesAreRead() {
        val file = read(
            """
            <dl><p>
            <dt><h3 add_date='1650000000' personal_toolbar_folder='TRUE'>bar</h3>
            <dl><p>
              <dt><a href='https://single.example/' add_date=1650000001>Single</a>
              <Dt><A Href=https://bare.example/ >Bare</A>
            </dl><p>
            </dl>
            """.trimIndent(),
        )
        assertEquals(listOf(bookmark("https://single.example/", "Single", 1650000001), bookmark("https://bare.example/", "Bare")), file.entries)
    }

    @Test
    fun missingEndTagsEndWhereTheNextItemStarts() {
        val file = read(
            """
            <TITLE>Bookmarks
            <DT><A HREF="https://a.example/">A
            <DT><A HREF="https://b.example/">B
            <DT><H3>F
            <DL><p>
            <DT><A HREF="https://c.example/">C
            <DT><H3>Empty</H3>
            <DT><A HREF="https://d.example/">D
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                bookmark("https://a.example/", "A"),
                bookmark("https://b.example/", "B"),
                folder("F"),
                bookmark("https://c.example/", "C", folder = "F"),
                // A heading without a list after it is no Folder: what follows stays where it is.
                bookmark("https://d.example/", "D", folder = "F"),
            ),
            file.entries,
        )
    }

    @Test
    fun theFilesEncodingComesFromItsByteOrderMarkOrItsCharset() {
        val body = "<DT><A HREF=\"https://a.example/\">Café 東京</A>"
        fun entriesOf(bytes: ByteArray) = BookmarksHtmlReader.read(ByteArrayInputStream(bytes), now).entries.map { (it as FileEntry.Bookmark).title }

        assertEquals(listOf("Café 東京"), entriesOf(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body.toByteArray(Charsets.UTF_8)))
        assertEquals(listOf("Café 東京"), entriesOf(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body.toByteArray(Charsets.UTF_16LE)))
        assertEquals(listOf("Café 東京"), entriesOf(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + body.toByteArray(Charsets.UTF_16BE)))
        val latin = "<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=ISO-8859-1\">\n<DT><A HREF=\"https://a.example/\">Café – €</A>"
        assertEquals(listOf("Café – €"), entriesOf(latin.toByteArray(charset("windows-1252"))))
        val japanese = "<meta charset=\"Shift_JIS\">\n<DT><A HREF=\"https://a.example/\">東京</A>"
        assertEquals(listOf("東京"), entriesOf(japanese.toByteArray(charset("Shift_JIS"))))
        // Bytes that aren't UTF-8 become a replacement character, not an error.
        assertEquals(listOf("Caf\uFFFD"), entriesOf("<DT><A HREF=\"https://a.example/\">Caf".toByteArray() + byteArrayOf(0xE9.toByte()) + "</A>".toByteArray()))
    }

    @Test
    fun aNameIsBounded() {
        val long = "x".repeat(100_000)
        val file = read("<DT><A HREF=\"https://a.example/\" ICON=\"data:image/png;base64,${"A".repeat(1_000_000)}\">$long</A><DT><A HREF=\"https://b.example/${"p".repeat(70_000)}\">too long</A>")
        assertEquals(BookmarksHtmlReader.MAX_TITLE, (file.entries.single() as FileEntry.Bookmark).title.length)
        assertEquals(1, file.notWeb)

        // A Folder's name keeps its first 40 characters.
        val folder = read("<DT><H3>${"y".repeat(60)}</H3><DL><p><DT><A HREF=\"https://c.example/\">C</A></DL>").entries.first() as FileEntry.Folder
        assertEquals(listOf("y".repeat(FolderName.MAX_LENGTH)), folder.path)
    }

    @Test
    fun folderDepthIsBoundedAndDeeperFoldersJoinTheDeepest() {
        val depth = 10_000
        val html = buildString {
            repeat(depth) { append("<DT><H3>L$it</H3>\n<DL><p>\n") }
            append("<DT><A HREF=\"https://deep.example/\">Deep</A>\n")
            repeat(depth) { append("</DL><p>\n") }
            append("<DT><A HREF=\"https://top.example/\">Top</A>\n")
        }
        val file = read(html)
        val deep = file.entries.filterIsInstance<FileEntry.Bookmark>()
        assertEquals((0 until BookmarksHtmlReader.MAX_DEPTH).map { "L$it" }, deep[0].folder)
        assertEquals(BookmarksHtmlReader.MAX_DEPTH, file.entries.count { it is FileEntry.Folder })
        // Every list closed, the last bookmark is at the top level again.
        assertNull(deep[1].folder)
    }

    @Test
    fun theDepthCountsNamedFoldersOnlyAsInAChromeFile() {
        // Chrome, Edge and Brave put every Folder in the file's own list and the bookmarks bar's.
        val html = buildString {
            append("<DL><p>\n<DT><H3 PERSONAL_TOOLBAR_FOLDER=\"true\">Bookmarks bar</H3>\n<DL><p>\n")
            repeat(40) { append("<DT><H3>L$it</H3>\n<DL><p>\n") }
            append("<DT><A HREF=\"https://deep.example/\">Deep</A>\n")
            repeat(42) { append("</DL><p>\n") }
        }
        val deep = read(html).entries.filterIsInstance<FileEntry.Bookmark>().single()
        assertEquals("L${BookmarksHtmlReader.MAX_DEPTH - 1}", deep.folder!!.last())
        assertEquals(BookmarksHtmlReader.MAX_DEPTH, deep.folder!!.size)
        // Lists without a name nest only so far, too.
        val bare = buildString {
            repeat(10_000) { append("<DL><p>\n") }
            append("<DT><A HREF=\"https://bare.example/\">Bare</A>\n")
        }
        assertNull(read(bare).entries.filterIsInstance<FileEntry.Bookmark>().single().folder)
    }

    @Test
    fun foldersPastAProfilesLimitAreCountedAndTheirBookmarksGoToTheTop() {
        val html = buildString {
            repeat(BookmarkImport.MAX_FOLDERS + 2) { append("<DT><H3>F$it</H3>\n<DL><p>\n<DT><A HREF=\"https://f.example/$it\">$it</A>\n<DT><A HREF=\"https://g.example/$it\">$it</A>\n</DL><p>\n") }
        }
        val file = read(html)
        assertEquals(BookmarkImport.MAX_FOLDERS, file.entries.count { it is Folder })
        // Two Folders left out, each counted once, and their four bookmarks kept at the top level.
        assertEquals(2, file.overLimit)
        assertEquals(4, file.entries.filterIsInstance<FileEntry.Bookmark>().count { it.folder == null })
    }

    @Test
    fun anAddressIsMeasuredAsItIsKept() {
        // Half spaces, each kept as %20: within the limit as written, past it as kept.
        val spaced = "https://a.example/" + "x ".repeat(BookmarksHtmlReader.MAX_URL / 2 - 20)
        assertTrue(spaced.length <= BookmarksHtmlReader.MAX_URL)
        assertNull(BookmarksHtmlReader.webAddress(spaced))
        val fits = "https://a.example/" + "x ".repeat(BookmarksHtmlReader.MAX_URL / 8)
        assertTrue(BookmarksHtmlReader.webAddress(fits)!!.length <= BookmarksHtmlReader.MAX_URL)
    }

    @Test
    fun aFileHoldsAtMostAProfilesBookmarksAndEachAddressOnce() {
        val extra = 5
        val html = buildString {
            append("<DT><A HREF=\"https://twice.example/\">First</A>\n<DT><A HREF=\"https://twice.example/\">Second</A>\n")
            repeat(BookmarkImport.MAX_BOOKMARKS - 1 + extra) { append("<DT><A HREF=\"https://e.example/$it\">$it</A>\n") }
        }
        val file = read(html)
        assertEquals(BookmarkImport.MAX_BOOKMARKS, file.entries.size)
        assertEquals("First", (file.entries.first() as FileEntry.Bookmark).title)
        assertEquals(extra, file.overLimit)
    }

    @Test
    fun aFileLargerThanAnyBookmarkFileIsRefusedWithoutBeingHeld() {
        // An endless file: only the bound stops it.
        val endless = object : InputStream() {
            override fun read(): Int = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill('a'.code.toByte(), off, off + len)
                return len
            }
        }
        assertThrows(BookmarkFileTooLarge::class.java) { BookmarksHtmlReader.read(endless, now) }
    }

    @Test
    fun datesInMillisecondsOrMicrosecondsAreReadAndWrongOnesDropped() {
        val file = read(
            listOf("1650000000", "1650000000000", "1650000000000000", "0", "-5", "99999999999999999999", "1900000000", "nope", "100")
                .mapIndexed { i, date -> "<DT><A HREF=\"https://d.example/$i\" ADD_DATE=\"$date\">$i</A>" }.joinToString("\n"),
        )
        assertEquals(
            listOf(1650000000_000, 1650000000_000, 1650000000_000, null, null, null, null, null, null),
            file.entries.map { (it as FileEntry.Bookmark).addedAt },
        )
    }

    @Test
    fun aFileThatIsntABookmarkFileHoldsNothing() {
        assertEquals(BookmarkFile(emptyList()), read("{\"format\":\"okapi-backup\",\"version\":1}"))
        assertEquals(BookmarkFile(emptyList()), BookmarksHtmlReader.read(ByteArrayInputStream(ByteArray(4096) { (it * 31).toByte() }), now))
    }
}
