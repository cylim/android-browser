package app.jrny.browser.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavedPagesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun page(title: String = "Timetable") =
        """{"title":"$title","html":[["lang","en"],["onload","x()"]],"body":[["class","a\" onclick=\"x()"]],"viewport":"","head":"<style>td{color:red}</style>","content":"<table><tr><td>8:15</td></tr></table>"}"""

    @Test
    fun theCopyStartsWithItsPolicyBeforeAnythingOfThePage() {
        val html = SavedPage.parse(page())!!.html("the note")
        val policy = html.indexOf("Content-Security-Policy")
        assertTrue(policy in 0 until html.indexOf("<style>"))
        assertTrue(html.contains("default-src 'none'"))
        assertTrue(html.contains("<p id=\"okapi-note\""))
        assertTrue(html.indexOf("the note") < html.indexOf("<table>"))
    }

    @Test
    fun anAttributeCantCarryAHandlerOrBreakOutOfItsQuotes() {
        val html = SavedPage.parse(page())!!.html("note")
        assertFalse(html.contains("onload"))
        assertTrue(html.contains("<html lang=\"en\">"))
        // The value stays one attribute's value: its quote is written as an entity.
        assertTrue(html.contains("<body class=\"a&quot; onclick=&quot;x()\">"))
    }

    @Test
    fun aPageGoesWithItsRowAndAProfileKeepsItsNewest() = runBlocking {
        val pages = SavedPages(folder.newFolder("saved"))
        var rows = setOf(1L, 2L, 3L)
        pages.write(1, page("one"), { rows }, profileRows = rows)
        pages.write(2, page("two"), { rows }, profileRows = rows)
        assertEquals(setOf(1L, 2L), pages.saved.value)
        assertEquals("one", pages.read(1)?.title)

        // Its row went: from the list, by a sync, a backup or with its Profile.
        rows = setOf(2L, 3L)
        pages.keepOnly { rows }
        assertNull(pages.read(1))
        assertEquals(setOf(2L), pages.saved.value)

        // A row taken off meanwhile keeps nothing.
        pages.write(9, page(), { rows }, profileRows = rows)
        assertNull(pages.read(9))

        pages.delete(setOf(2L))
        assertEquals(emptySet<Long>(), pages.saved.value)
    }

    @Test
    fun aProfileKeepsOnlyThePagesItSavedLast() = runBlocking {
        val dir = folder.newFolder("many")
        val pages = SavedPages(dir)
        val rows = (1L..(SavedPages.MAX_PER_PROFILE + 2)).toSet()
        for (id in rows) {
            pages.write(id, page(), { rows }, profileRows = rows)
            // Files a moment apart, as pages saved one after another are.
            java.io.File(dir, "$id.json").setLastModified(1_000_000L + id * 1_000)
        }
        assertEquals(SavedPages.MAX_PER_PROFILE, pages.saved.value.size)
        assertFalse(1L in pages.saved.value)
        assertTrue(rows.last() in pages.saved.value)
    }
}
