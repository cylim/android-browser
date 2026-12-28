package app.jrny.browser.backup

import app.jrny.browser.address.WebAddress
import app.jrny.browser.library.BookmarkFile
import app.jrny.browser.library.BookmarkImport
import app.jrny.browser.library.FileEntry
import app.jrny.browser.library.FolderName
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** The file is larger than any bookmark file Okapi reads ([BookmarksHtmlReader.MAX_BYTES]). */
class BookmarkFileTooLarge : IOException("Larger than a bookmark file")

/**
 * Reads a Netscape bookmark file, the `bookmarks.html` Chrome, Firefox, Edge, Safari and Brave
 * export (SPEC, "Bookmark files"). The file is a stranger's text: it is read as a stream, one tag
 * at a time, never as a page, so nothing in it runs and nothing is fetched, and each part is
 * bounded. Only `http` and `https` addresses come in; the rest are counted. Tags are read in
 * either case, a missing end tag ends its element where the next item starts, and entities are
 * decoded. The file's byte order mark, or else its `charset`, gives its encoding, UTF-8 when it
 * names none.
 *
 * Okapi's Folders don't nest, so a Folder inside another one comes as one Folder named by its
 * path, "Work / Clients". The bookmarks bar's own Folder (`PERSONAL_TOOLBAR_FOLDER`) at the top
 * is the top level, as Okapi's Pinned Tabs are its bar.
 */
object BookmarksHtmlReader {
    /** The largest file read: Chrome's and Firefox's files carry each site's icon, so 10,000 bookmarks can take tens of MB. */
    const val MAX_BYTES = 64 * 1024 * 1024

    /** Folders deeper than this join the Folder at this depth. Only named Folders count, not the file's own lists. */
    const val MAX_DEPTH = 32

    /** Lists deeper than this, named or not, join the one at this depth, so no file nests without end. */
    private const val MAX_LISTS = 2 * MAX_DEPTH

    /** The longest address and name kept, as a backup keeps them: a longer address is left out, a longer name cut. */
    const val MAX_URL = 64 * 1024
    const val MAX_TITLE = 1_000

    /** What joins the names of Folders within Folders. */
    const val PATH_SEPARATOR = BookmarkImport.PATH_SEPARATOR

    /** The most characters of a name read, before it is cleaned and shortened. */
    private const val MAX_TEXT = 4 * 1024

    private const val MAX_TAG_NAME = 16
    private const val MAX_ATTRIBUTE_NAME = 32

    /** No bookmark is older than the web's browsers: an earlier date is a wrong one. */
    private const val EARLIEST = 788_918_400_000L // 1995-01-01
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Reads [input], which this closes. Throws [BookmarkFileTooLarge] past [MAX_BYTES], and what the stream throws. */
    fun read(input: InputStream, now: Long = System.currentTimeMillis()): BookmarkFile =
        BufferedInputStream(Bounded(input, MAX_BYTES.toLong()), 64 * 1024).use { stream ->
            stream.mark(HEAD)
            val head = ByteArray(HEAD)
            var got = 0
            while (got < HEAD) {
                val n = stream.read(head, got, HEAD - got)
                if (n < 0) break
                got += n
            }
            stream.reset()
            val (charset, bom) = encodingOf(head, got)
            repeat(bom) { stream.read() }
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            Parser(InputStreamReader(stream, decoder), now).parse()
        }

    private const val HEAD = 1024

    /** The encoding a byte order mark names, with its length, or else the `charset` the file's head declares. */
    internal fun encodingOf(head: ByteArray, size: Int): Pair<Charset, Int> {
        fun at(i: Int) = if (i < size) head[i].toInt() and 0xFF else -1
        if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) return Charsets.UTF_8 to 3
        if (at(0) == 0xFF && at(1) == 0xFE) return Charsets.UTF_16LE to 2
        if (at(0) == 0xFE && at(1) == 0xFF) return Charsets.UTF_16BE to 2
        val ascii = String(head, 0, size, Charsets.ISO_8859_1).lowercase()
        val declared = CHARSET.find(ascii)?.groupValues?.get(1) ?: return Charsets.UTF_8 to 0
        return when {
            // A file whose head reads as ASCII isn't UTF-16, whatever it says, as browsers read it.
            declared.startsWith("utf-16") -> Charsets.UTF_8
            declared in LATIN -> charsetOrNull("windows-1252") ?: Charsets.ISO_8859_1
            else -> charsetOrNull(declared) ?: Charsets.UTF_8
        } to 0
    }

    private val CHARSET = Regex("charset\\s*=\\s*[\"']?([a-z0-9_.:-]{1,40})")

    /** Names browsers read as windows-1252, which they are in practice. */
    private val LATIN = setOf("iso-8859-1", "iso8859-1", "latin1", "l1", "us-ascii", "ascii", "cp1252", "windows-1252")

    private fun charsetOrNull(name: String): Charset? = try {
        Charset.forName(name)
    } catch (_: Exception) {
        null
    }

    /** Throws [BookmarkFileTooLarge] once more than [max] bytes have been read. */
    private class Bounded(input: InputStream, private val max: Long) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) counted(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) counted(it) }

        override fun skip(n: Long): Long = super.skip(n).also { counted(it.toInt()) }

        private fun counted(n: Int) {
            count += n
            if (count > max) throw BookmarkFileTooLarge()
        }
    }

    /** One pass over the file's characters. */
    private class Parser(private val reader: Reader, private val now: Long) {
        private val buffer = CharArray(8 * 1024)
        private var pos = 0
        private var len = 0
        private var pushed = -1

        private val entries = ArrayList<FileEntry>()
        private val urls = HashSet<String>()
        private val folders = HashSet<String>()
        private var bookmarks = 0
        private var notWeb = 0
        private var overLimit = 0

        /** The open Folders' names, null for a list without one, each one's path, and the Folder name that path gets. */
        private val names = ArrayList<String?>()
        private val paths = ArrayList<String?>()
        private val folderNames = ArrayList<String?>()
        private var named = 0
        private var tooDeep = 0

        /** The Folders past the most a Profile keeps that a bookmark would have gone in, by key: counted once each. */
        private val droppedFolders = HashSet<String>()

        /** The heading of the Folder whose list comes next. */
        private var pending: Heading? = null
        private var capture: Capture? = null

        private class Heading(val name: String, val toolbar: Boolean, val addedAt: Long?)

        private sealed class Capture {
            val text = StringBuilder()

            class Link(val href: String?, val addedAt: Long?) : Capture()
            class Title(val toolbar: Boolean, val addedAt: Long?) : Capture()
        }

        fun parse(): BookmarkFile {
            while (true) {
                val c = next()
                if (c < 0) break
                if (c == '<'.code) tag() else text(c)
            }
            commit()
            return BookmarkFile(entries, notWeb, overLimit)
        }

        private fun next(): Int {
            if (pushed >= 0) return pushed.also { pushed = -1 }
            if (pos == len) {
                len = reader.read(buffer)
                pos = 0
                if (len <= 0) {
                    len = 0
                    return -1
                }
            }
            return buffer[pos++].code
        }

        private fun text(c: Int) {
            val open = capture ?: return
            if (open.text.length < MAX_TEXT) open.text.append(c.toChar())
        }

        private fun tag() {
            val c = next()
            when {
                c == '!'.code -> {
                    val a = next()
                    if (a == '-'.code) {
                        val b = next()
                        if (b == '-'.code) skipComment() else skipTo('>')
                    } else if (a != '>'.code) {
                        skipTo('>')
                    }
                }
                c == '?'.code -> skipTo('>')
                c == '/'.code -> {
                    val name = name(next())
                    skipTo('>')
                    end(name)
                }
                c.isLetter() -> start(name(c), attributes())
                else -> {
                    // Not a tag: a "<" in text.
                    text('<'.code)
                    if (c >= 0) pushed = c
                }
            }
        }

        private fun Int.isLetter() = this in 'a'.code..'z'.code || this in 'A'.code..'Z'.code

        /** A tag's name in lower case, from [first] on. Leaves the character after it to read next. */
        private fun name(first: Int): String {
            val name = StringBuilder()
            var c = first
            while (c >= 0 && (c.isLetter() || c in '0'.code..'9'.code)) {
                if (name.length < MAX_TAG_NAME) name.append(c.toChar().lowercaseChar())
                c = next()
            }
            if (c >= 0) pushed = c
            return name.toString()
        }

        private fun skipTo(end: Char) {
            while (true) {
                val c = next()
                if (c < 0 || c == end.code) return
            }
        }

        private fun skipComment() {
            var dashes = 0
            while (true) {
                val c = next()
                if (c < 0) return
                if (c == '>'.code && dashes >= 2) return
                dashes = if (c == '-'.code) dashes + 1 else 0
            }
        }

        /** Skips what a `script` or `style` element holds, up to its end tag. */
        private fun skipRaw(element: String) {
            val end = "</$element"
            var matched = 0
            while (true) {
                val c = next()
                if (c < 0) return
                matched = when {
                    c.toChar().lowercaseChar() == end[matched] -> matched + 1
                    c == '<'.code -> 1
                    else -> 0
                }
                if (matched == end.length) {
                    skipTo('>')
                    return
                }
            }
        }

        /** The attributes Okapi reads, by lower-case name, up to the tag's end. Others are passed over unstored. */
        private fun attributes(): Map<String, String?> {
            val found = HashMap<String, String?>()
            while (true) {
                var c = next()
                while (c >= 0 && (c.toChar().isWhitespace() || c == '/'.code)) c = next()
                if (c < 0 || c == '>'.code) return found
                val name = StringBuilder()
                while (c >= 0 && !c.toChar().isWhitespace() && c != '='.code && c != '>'.code && c != '/'.code) {
                    if (name.length < MAX_ATTRIBUTE_NAME) name.append(c.toChar().lowercaseChar())
                    c = next()
                }
                while (c >= 0 && c.toChar().isWhitespace()) c = next()
                if (c != '='.code) {
                    if (c >= 0) pushed = c
                    found[name.toString()] = ""
                    continue
                }
                c = next()
                while (c >= 0 && c.toChar().isWhitespace()) c = next()
                val keep = name.toString() in WANTED
                // Null marks a value too long to be kept.
                var value: StringBuilder? = if (keep) StringBuilder() else null
                fun add(ch: Int) {
                    val v = value ?: return
                    if (v.length < MAX_URL) v.append(ch.toChar()) else value = null
                }
                if (c == '"'.code || c == '\''.code) {
                    val quote = c
                    while (true) {
                        c = next()
                        if (c < 0 || c == quote) break
                        add(c)
                    }
                } else {
                    while (c >= 0 && !c.toChar().isWhitespace() && c != '>'.code) {
                        add(c)
                        c = next()
                    }
                    if (c == '>'.code) pushed = c
                }
                if (keep) found[name.toString()] = value?.toString()
                if (c < 0) return found
            }
        }

        private fun start(name: String, attributes: Map<String, String?>) {
            when (name) {
                "a" -> {
                    commit()
                    pending = null
                    // A missing HREF is an anchor, not a bookmark; a value too long is left out.
                    val href = if ("href" in attributes) attributes["href"] ?: TOO_LONG else null
                    capture = Capture.Link(href, date(attributes["add_date"]))
                }
                "h3" -> {
                    commit()
                    pending = null
                    capture = Capture.Title(attributes["personal_toolbar_folder"].equals("true", ignoreCase = true), date(attributes["add_date"]))
                }
                "dl" -> {
                    commit()
                    open(pending)
                    pending = null
                }
                // An item, a description or a line ends the item before it, closed or not.
                "dt", "dd", "hr", "h1", "h2", "h4", "h5", "h6", "li", "ul", "ol" -> commit()
                // Their text is never a name, and a name goes on after them.
                "script", "style" -> skipRaw(name)
            }
        }

        private fun end(name: String) {
            when (name) {
                "a" -> if (capture is Capture.Link) commit()
                "h3" -> if (capture is Capture.Title) commit()
                "dl" -> {
                    commit()
                    pending = null
                    close()
                }
            }
        }

        private fun commit() {
            when (val open = capture) {
                is Capture.Link -> bookmark(open)
                is Capture.Title -> pending = Heading(clean(open.text), open.toolbar, open.addedAt)
                null -> {}
            }
            capture = null
        }

        private fun open(heading: Heading?) {
            if (names.size >= MAX_LISTS || (named >= MAX_DEPTH && heading?.name?.isNotEmpty() == true)) {
                tooDeep++
                return
            }
            val parent = paths.lastOrNull()
            // The bookmarks bar at the top is Okapi's top level; a heading without a name adds none.
            // No part of a path is longer than a whole Folder's name, so a path stays short.
            val name = heading?.name?.takeIf { it.isNotEmpty() && !(heading.toolbar && parent == null) }?.take(FolderName.MAX_LENGTH)?.trimEnd()
            val path = if (name == null) parent else listOfNotNull(parent, name).joinToString(PATH_SEPARATOR)
            names += name
            if (name != null) named++
            paths += path
            folderNames += if (name == null) folderNames.lastOrNull() else folderName(path!!)
            if (name != null) folder(folderNames.last()!!, heading?.addedAt)
        }

        private fun close() {
            if (tooDeep > 0) {
                tooDeep--
            } else if (names.isNotEmpty()) {
                if (names.removeAt(names.lastIndex) != null) named--
                paths.removeAt(paths.lastIndex)
                folderNames.removeAt(folderNames.lastIndex)
            }
        }

        private fun folder(name: String, addedAt: Long?) {
            val key = BookmarkImport.key(name)
            // A Folder past the most a Profile keeps isn't listed, so its bookmarks go to the top level.
            if (key in folders || folders.size >= BookmarkImport.MAX_FOLDERS) return
            folders += key
            entries += FileEntry.Folder(name, addedAt)
        }

        private fun bookmark(link: Capture.Link) {
            val href = link.href ?: return
            val url = webAddress(href)
            if (url == null) {
                notWeb++
                return
            }
            if (url in urls) return
            if (bookmarks >= BookmarkImport.MAX_BOOKMARKS) {
                overLimit++
                return
            }
            urls += url
            bookmarks++
            val title = clean(link.text).take(MAX_TITLE)
            // A Folder past the most a Profile keeps is left out, and counted so, and its bookmarks go to the top level.
            val folder = folderNames.lastOrNull()?.takeIf { name ->
                val key = BookmarkImport.key(name)
                (key in folders).also { listed -> if (!listed && droppedFolders.add(key)) overLimit++ }
            }
            entries += FileEntry.Bookmark(url, title, link.addedAt, folder)
        }

        /** A date in seconds, as the browsers write it, or in milliseconds or microseconds, as some tools do. */
        private fun date(value: String?): Long? {
            val number = value?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val ms = when {
                number >= 100_000_000_000_000L -> number / 1000
                number >= 100_000_000_000L -> number
                else -> number * 1000
            }
            return ms.takeIf { it in EARLIEST..now + DAY_MS }
        }
    }

    private val WANTED = setOf("href", "add_date", "personal_toolbar_folder")

    /** Marks an address longer than any Okapi keeps, which is left out as one that isn't a web address. */
    private const val TOO_LONG = ""

    /**
     * The name a Folder at [path] gets: the path whole when it fits, or else its last Folders,
     * after "… / ", and a last Folder's own name cut short when even that doesn't fit.
     */
    internal fun folderName(path: String): String {
        if (path.length <= FolderName.MAX_LENGTH) return path
        val parts = path.split(PATH_SEPARATOR)
        val last = parts.last()
        if (last.length + ELLIPSIS.length + PATH_SEPARATOR.length > FolderName.MAX_LENGTH) {
            return last.take(FolderName.MAX_LENGTH - ELLIPSIS.length).trimEnd() + ELLIPSIS
        }
        var name = last
        for (part in parts.dropLast(1).asReversed()) {
            val longer = part + PATH_SEPARATOR + name
            if (ELLIPSIS.length + PATH_SEPARATOR.length + longer.length > FolderName.MAX_LENGTH) break
            name = longer
        }
        return ELLIPSIS + PATH_SEPARATOR + name
    }

    private const val ELLIPSIS = "…"

    /** Text as a person reads it: entities decoded, controls and runs of white space made one space. */
    internal fun clean(raw: CharSequence): String {
        val decoded = decode(raw)
        val out = StringBuilder(decoded.length)
        var space = false
        decoded.forEach { c ->
            if (c.isWhitespace() || c.isISOControl()) {
                space = out.isNotEmpty()
            } else {
                if (space) out.append(' ')
                space = false
                out.append(c)
            }
        }
        return out.toString()
    }

    /**
     * The web address [raw] names, or null for one that isn't `http` or `https`, has no host,
     * carries a password, or holds a control character. Tabs and line breaks in it are dropped and
     * spaces escaped, as a browser reads a link.
     */
    internal fun webAddress(raw: String): String? {
        val text = decode(raw).filterNot { it == '\t' || it == '\n' || it == '\r' }.trim()
        if (text.isEmpty() || text.length > MAX_URL) return null
        if (text.any { it.isISOControl() }) return null
        // Measured once escaped, as it is kept: a backup keeps no longer address.
        val url = text.replace(" ", "%20").takeIf { it.length <= MAX_URL } ?: return null
        val scheme = WebAddress.schemeOf(url) ?: return null
        if (!WebAddress.isWebScheme(scheme)) return null
        val normal = scheme.lowercase() + url.substring(scheme.length)
        if (WebAddress.hostOf(normal).isEmpty()) return null
        if (WebAddress.hasCredentials(normal.substringAfter("://"))) return null
        return normal
    }

    /** Decodes HTML entities that end in ";": named ones the browsers write, and numeric ones. Others stay as they are. */
    internal fun decode(text: CharSequence): String {
        if (text.indexOf('&') < 0) return text.toString()
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            val semi = (i + 1 until minOf(text.length, i + 12)).firstOrNull { text[it] == ';' }
            val entity = semi?.let { text.substring(i + 1, it) }
            val decoded = entity?.let(::entity)
            if (decoded == null) {
                out.append(c)
                i++
            } else {
                out.append(decoded)
                i = semi + 1
            }
        }
        return out.toString()
    }

    private fun entity(name: String): String? {
        if (name.startsWith("#")) {
            val number = if (name.startsWith("#x") || name.startsWith("#X")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            number ?: return null
            // Nothing that can't be a character: NUL, a lone surrogate or beyond Unicode.
            val valid = number in 1..0x10FFFF && number !in 0xD800..0xDFFF
            return if (valid) String(Character.toChars(number)) else "\uFFFD"
        }
        return NAMED[name]
    }

    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "AMP" to "&", "LT" to "<", "GT" to ">", "QUOT" to "\"",
        "copy" to "©", "reg" to "®", "trade" to "™", "hellip" to "…", "ndash" to "–", "mdash" to "—",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "laquo" to "«", "raquo" to "»",
        "middot" to "·", "bull" to "•", "euro" to "€", "pound" to "£", "yen" to "¥", "cent" to "¢",
        "deg" to "°", "times" to "×", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä",
        "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "eacute" to "é", "egrave" to "è", "agrave" to "à",
        "ccedil" to "ç", "ntilde" to "ñ",
    )
}
