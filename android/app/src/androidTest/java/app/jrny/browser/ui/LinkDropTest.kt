package app.jrny.browser.ui

import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What a drop from another app gives the address field and the page (SPEC, "Drag and drop"). */
@RunWith(AndroidJUnit4::class)
class LinkDropTest {

    private fun text(value: String) = ClipData.newPlainText("dragged", value)
    private fun uri(value: String) = ClipData("dragged", arrayOf(ClipDescription.MIMETYPE_TEXT_URILIST), ClipData.Item(Uri.parse(value)))

    @Test
    fun textAndLinksAreTakenAndFilesAreNot() {
        assertTrue(LinkDrop.accepts(listOf("text/plain")))
        assertTrue(LinkDrop.accepts(listOf("text/uri-list")))
        assertFalse(LinkDrop.accepts(listOf("image/png")))
        assertEquals("okapi browser", LinkDrop.textOf(text(" okapi browser ")))
        assertEquals("https://example.com/a", LinkDrop.textOf(uri("https://example.com/a")))
        // A file the other app holds is never read.
        assertEquals(null, LinkDrop.textOf(uri("content://com.example.files/secret.pdf")))
    }

    @Test
    fun onlyALinkOpensOnThePage() {
        assertEquals("https://example.com/a", LinkDrop.linkOf(uri("https://example.com/a")))
        assertEquals("https://example.com/a", LinkDrop.linkOf(text("https://example.com/a\n")))
        // Words go on to the page, such as into one of its fields.
        assertEquals(null, LinkDrop.linkOf(text("see https://example.com/a")))
        assertEquals(null, LinkDrop.linkOf(text("okapi")))
        assertEquals(null, LinkDrop.linkOf(text("javascript:alert(1)")))
    }
}
