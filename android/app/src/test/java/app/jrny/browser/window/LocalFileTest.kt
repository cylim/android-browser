package app.jrny.browser.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A file another app opens in Okapi, as the engine is given it (SPEC, "Files from other apps"). */
class LocalFileTest {
    private fun decoded(page: String): String {
        val prefix = "data:text/html;charset=utf-8;base64,"
        assertTrue(page.startsWith(prefix))
        return String(java.util.Base64.getDecoder().decode(page.removePrefix(prefix)), Charsets.UTF_8)
    }

    // The look-up of a link's host before a tap, which the policy doesn't cover, is off too.
    private val policy = "<meta http-equiv=\"Content-Security-Policy\" content=\"${LocalFile.POLICY}\">" +
        "<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\">"

    @Test
    fun theFilesOwnMarkupComesAfterAPolicyThatLetsNothingLoadOrRun() {
        val text = decoded(LocalFile.htmlPage("<p>Hi <img src=\"https://example.com/a.png\"></p>".toByteArray()))
        assertEquals("$policy<p>Hi <img src=\"https://example.com/a.png\"></p>", text)
        listOf("default-src 'none'", "script-src 'none'", "connect-src 'none'", "frame-src 'none'", "form-action 'none'", "base-uri 'none'", "img-src data:")
            .forEach { assertTrue(it, LocalFile.POLICY.contains(it)) }
        assertFalse(LocalFile.POLICY.contains("http"))
        assertFalse(LocalFile.POLICY.contains("*"))
    }

    @Test
    fun aDoctypeStaysFirstSoThePageIsntInQuirksMode() {
        val text = decoded(LocalFile.htmlPage("  <!DOCTYPE html>\n<html><head></head></html>".toByteArray()))
        assertEquals("  <!DOCTYPE html>$policy\n<html><head></head></html>", text)
    }

    @Test
    fun theFilesEncodingIsReadFromItsMarkOrItsCharset() {
        val latin = "<meta charset=\"iso-8859-1\"><p>caf\u00e9</p>".toByteArray(Charsets.ISO_8859_1)
        assertTrue(decoded(LocalFile.htmlPage(latin)).endsWith("<p>caf\u00e9</p>"))
        val marked = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<p>\u00fc</p>".toByteArray()
        assertEquals("$policy<p>\u00fc</p>", decoded(LocalFile.htmlPage(marked)))
    }

    @Test
    fun onlyPdfAndHtmlOpen() {
        assertEquals(true, LocalFile.isPdf("application/pdf"))
        assertEquals(false, LocalFile.isPdf("text/html; charset=utf-8"))
        assertEquals(false, LocalFile.isPdf("APPLICATION/XHTML+XML"))
        assertNull(LocalFile.isPdf("image/svg+xml"))
        assertNull(LocalFile.isPdf("text/plain"))
        assertNull(LocalFile.isPdf(null))
    }
}
