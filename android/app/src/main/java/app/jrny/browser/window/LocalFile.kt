package app.jrny.browser.window

import app.jrny.browser.backup.BookmarksHtmlReader

/**
 * A file another app opens in Okapi, a PDF or an HTML page (SPEC, "Files from other apps"), as
 * the engine is given it.
 *
 * GeckoView 162 reads a `content:` address only for a PDF: its `ContentInputStream` refuses any
 * file that doesn't start with `%PDF-`. So a PDF loads at its own address, in the engine's PDF
 * viewer, and an HTML page is read here and loaded as a `data:` page, which has an origin of its
 * own that reaches no file and no site. Its head gets a policy first that lets nothing load from
 * the web or run: no script, frame, form, font, image or style from any address but the page's
 * own text and `data:`, and no look-up of a link's host before a tap. A policy the page declares
 * itself can only take more away.
 */
object LocalFile {
    /** The largest HTML file read, in bytes. The engine is handed it whole, as base64. */
    const val MAX_HTML_BYTES = 8 * 1024 * 1024

    /** The types opened, as the other app names them. */
    const val PDF = "application/pdf"
    val HTML = setOf("text/html", "application/xhtml+xml")

    /** Lets the page draw itself from its own text and `data:` addresses only, and run nothing. */
    const val POLICY = "default-src 'none'; style-src 'unsafe-inline' data:; img-src data:; font-src data:; media-src data:; " +
        "script-src 'none'; object-src 'none'; frame-src 'none'; child-src 'none'; worker-src 'none'; connect-src 'none'; " +
        "form-action 'none'; base-uri 'none'"

    /** What the engine loads for an HTML file of [bytes]: a `data:` page in UTF-8 with [POLICY] first. */
    fun htmlPage(bytes: ByteArray): String {
        val (charset, bom) = BookmarksHtmlReader.encodingOf(bytes, minOf(bytes.size, 1024))
        val text = String(bytes, bom, bytes.size - bom, charset)
        // Before the page's own markup, so the parser puts it in the head whatever the file starts
        // with, but after its doctype, which keeps the page out of the engine's quirks mode.
        val doctype = DOCTYPE.find(text)?.range?.last?.plus(1) ?: 0
        // The policy doesn't cover the engine's look-up of a link's host ahead of a tap, which would tell
        // a name server the file was opened; off, as for a saved page, the page can't turn it on again.
        val page = text.substring(0, doctype) + "<meta http-equiv=\"Content-Security-Policy\" content=\"$POLICY\">" +
            "<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\">" + text.substring(doctype)
        return "data:text/html;charset=utf-8;base64," + java.util.Base64.getEncoder().encodeToString(page.toByteArray(Charsets.UTF_8))
    }

    private val DOCTYPE = Regex("^\\s*<!doctype[^>]{0,200}>", RegexOption.IGNORE_CASE)

    /** Whether [type] is a file Okapi opens, and how: true for a PDF, false for HTML, null for neither. */
    fun isPdf(type: String?): Boolean? {
        val bare = type?.substringBefore(';')?.trim()?.lowercase() ?: return null
        return when {
            bare == PDF -> true
            bare in HTML -> false
            else -> null
        }
    }
}
