package app.jrny.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The files made for pages go at the next start, and none made since (SPEC, "File upload"). */
class PageFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val startedAt = 1_000_000L

    private fun file(path: String, modified: Long): File =
        File(folder.root, path).apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(modified) }

    @Test
    fun filesFromBeforeThisStartGoAndThoseMadeSinceStay() {
        val old = listOf("captures/photo-1.jpg", "uploads/a/b.pdf", "shared/image.png", "page-file-1", "temp1.pdf").map { file(it, startedAt - 5_000) }
        val new = listOf("captures/photo-2.jpg", "uploads/c/d.pdf", "shared/new.png", "page-file-2", "temp2.pdf").map { file(it, startedAt + 5_000) }
        val other = file("http-cache/entry", startedAt - 5_000)

        clearPageFiles(folder.root, startedAt)

        assertEquals(emptyList<File>(), old.filter(File::exists))
        assertEquals(new, new.filter(File::exists))
        assertEquals(true, other.exists())
    }
}
