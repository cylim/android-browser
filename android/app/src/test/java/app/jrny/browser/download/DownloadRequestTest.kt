package app.jrny.browser.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRequestTest {

    private fun safe(name: String) = DownloadRequest.safeFileName(name)

    @Test
    fun anOrdinaryNameIsKept() {
        assertEquals("Report 2026 (final).pdf", safe("Report 2026 (final).pdf"))
        assertEquals("résumé.docx", safe("résumé.docx"))
    }

    @Test
    fun foldersAreDroppedSoAFileCantLandOutsideDownloads() {
        assertEquals("passwd", safe("../../etc/passwd"))
        assertEquals("evil.exe", safe("..\\..\\evil.exe"))
        assertEquals("file.txt", safe("/sdcard/Android/data/file.txt"))
    }

    @Test
    fun charactersAFileSystemRejectsAreReplaced() {
        assertEquals("a_b_c_d_e_f_g_h.txt", safe("a:b*c?d\"e<f>g|h.txt"))
        assertEquals("line_break.txt", safe("line\nbreak.txt"))
    }

    @Test
    fun aHiddenOrEmptyNameGetsAPlainOne() {
        assertEquals("bashrc", safe(".bashrc"))
        assertEquals("download", safe("..."))
        assertEquals("download", safe("   "))
        assertEquals("download", safe(""))
    }

    @Test
    fun aNameCantHideItsRealExtension() {
        // U+202E would show "invoicelmth.pdf"; a run of spaces would push ".html" out of sight.
        assertEquals("invoicefdp.html", safe("invoice\u202Efdp.html"))
        assertEquals("ab.txt", safe("a\u2066\u200Fb\u061C.txt"))
        assertEquals("statement.pdf .html", safe("statement.pdf" + " ".repeat(80) + ".html"))
        assertEquals("a b c.txt", safe("a\u00A0\u00A0b\u3000\u2009c.txt"))
        // Joiners that Persian names and emoji need stay.
        assertEquals("\u0646\u0627\u0645\u200C\u0647.txt", safe("\u0646\u0627\u0645\u200C\u0647.txt"))
    }

    @Test
    fun aNameThatClaimsAnotherTypeGetsTheTypesExtension() {
        val types = mapOf("html" to "text/html", "pdf" to "application/pdf", "apk" to "application/vnd.android.package-archive", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "txt" to "text/plain")
        fun name(suggested: String, mimeType: String) = DownloadRequest.fileName(
            suggested,
            mimeType,
            extensionFor = { type -> types.entries.firstOrNull { it.value == type }?.key },
            typeFor = types::get,
        )
        assertEquals("invoice.pdf.html", name("invoice.pdf", "text/html"))
        assertEquals("x.pdf.apk", name("x.pdf", "application/vnd.android.package-archive"))
        assertEquals("report.pdf", name("report", "application/pdf"))
        assertEquals("report.pdf", name("report.pdf", "Application/PDF"))
        assertEquals("photo.JPEG", name("photo.JPEG", "image/jpeg"))
        assertEquals("notes.txt", name("notes.txt", "application/octet-stream"))
        assertEquals("notes.txt", name("notes.txt", ""))
        assertEquals("data.bin", name("data.bin", "application/x-unknown-to-android"))
    }

    @Test
    fun aLongNameIsCutButKeepsItsExtension() {
        val cut = safe("a".repeat(300) + ".pdf")
        assertEquals(120, cut.length)
        assertTrue(cut.endsWith(".pdf"))
    }

    @Test
    fun theSitesOwnFileNameIsRead() {
        fun name(header: String?) = DownloadRequest.suggestedFileName(header)
        assertEquals("notes 2026.txt", name("attachment; filename=\"notes 2026.txt\""))
        assertEquals("report.pdf", name("attachment; filename=report.pdf"))
        assertEquals("report.pdf", name("ATTACHMENT; FILENAME=report.pdf; size=10"))
        assertEquals("naïve file+1.txt", name("attachment; filename=\"fallback.txt\"; filename*=UTF-8''na%C3%AFve%20file+1.txt"))
        assertEquals(null, name("attachment"))
        assertEquals(null, name("inline; filename=\"\""))
        assertEquals(null, name(null))
    }

    @Test
    fun aFileCanBeSavedWhenThereIsSomethingToRead() {
        fun response(url: String, body: java.io.InputStream?) = DownloadRequest(url, "file", "", -1, source = DownloadSource.Response(body))
        assertTrue(response("https://example.com/file.zip", "x".byteInputStream()).supported)
        assertTrue(response("blob:https://example.com/1234", "x".byteInputStream()).savedInBackground)
        assertFalse(response("https://example.com/file.zip", null).supported)
        // "Save image" fetches from the page once the person agrees.
        val image = DownloadRequest("https://example.com/a.png", "a.png", "", -1, source = DownloadSource.FromPage)
        assertTrue(image.supported)
        assertFalse(image.savedInBackground)
    }

    @Test
    fun theListShowsTheFilesWebAddressOrElseThePages() {
        assertEquals("https://example.com/a.zip", DownloadRequest("https://example.com/a.zip", "a.zip", "", -1, page = "https://example.com/").listedAddress)
        assertEquals("https://example.com/", DownloadRequest("data:text/plain,hi", "hi.txt", "", -1, page = "https://example.com/").listedAddress)
        assertEquals("", DownloadRequest("blob:https://example.com/1", "f", "", -1).listedAddress)
    }
}
