package app.jrny.browser.download

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A download's name says what kind of file it is (SPEC, "Downloads"). Android's MIME map is a stub on the JVM. */
@RunWith(AndroidJUnit4::class)
class DownloadNameTest {

    private fun name(suggested: String, mimeType: String) = DownloadRequest.fileName(suggested, mimeType)

    @Test
    fun aNameThatClaimsAnotherTypeGetsTheTypesExtension() {
        assertEquals("invoice.pdf.html", name("invoice.pdf", "text/html"))
        assertEquals("x.pdf.apk", name("x.pdf", "application/vnd.android.package-archive"))
        assertEquals("report.pdf", name("report", "application/pdf"))
    }

    @Test
    fun aNameThatFitsItsTypeOrAGenericTypeIsKept() {
        assertEquals("notes.txt", name("notes.txt", "application/octet-stream"))
        assertEquals("notes.txt", name("notes.txt", ""))
        assertEquals("report.pdf", name("report.pdf", "application/pdf"))
        assertEquals("table.csv", name("table.csv", "text/csv"))
        assertEquals("photo.JPG", name("photo.JPG", "image/jpeg"))
        assertEquals("photo.jpeg", name("photo.jpeg", "image/jpeg"))
    }

    @Test
    fun aTypeAndroidDoesntKnowLeavesTheName() {
        assertEquals("data.bin", name("data.bin", "application/x-okapi-unknown"))
    }
}
