package app.jrny.browser.icons

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Site icons on disk: one per site, per Profile, small, and gone when asked. */
@RunWith(AndroidJUnit4::class)
class SiteIconStoreTest {

    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "icons-${System.nanoTime()}")
    private val personal = ProfileId("1")
    private val work = ProfileId("2")

    @After
    fun delete() {
        root.deleteRecursively()
    }

    private fun icon(color: Int, size: Int = 32): Bitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test
    fun anIconIsKeptForItsSiteAndReadBackAfterARestart() = runBlocking {
        val store = SiteIconStore(root)
        assertNull(store.load(personal, "https://example.com/"))
        assertEquals(0, store.version.value)

        store.save(personal, "https://www.example.com/a/page?x=1", icon(Color.RED))
        assertEquals(1, store.version.value)
        // Any page of the site has it, with or without "www.", and at once from memory.
        assertEquals(Color.RED, store.cached(personal, "https://example.com/other")?.getPixel(0, 0))
        assertEquals(Color.RED, store.load(personal, "http://EXAMPLE.com/")?.getPixel(0, 0))
        // Another host of the same site shows the site's icon until it has its own.
        assertEquals(Color.RED, store.load(personal, "https://mail.example.com/")?.getPixel(0, 0))

        // As after the app restarts: nothing in memory, read from the file.
        val restarted = SiteIconStore(root)
        assertNull(restarted.cached(personal, "https://example.com/"))
        assertEquals(Color.RED, restarted.load(personal, "https://example.com/")?.getPixel(0, 0))
        assertNotNull(restarted.cached(personal, "https://example.com/"))

        // A newer icon replaces it.
        store.save(personal, "https://example.com/", icon(Color.BLUE))
        assertEquals(Color.BLUE, SiteIconStore(root).load(personal, "https://example.com/")?.getPixel(0, 0))
    }

    @Test
    fun aHostWithoutAnIconTakesOnlyItsOwnSitesAndProfilesOne() = runBlocking {
        val store = SiteIconStore(root)
        store.save(personal, "https://m.example.com/", icon(Color.GREEN))
        // A sibling never takes another host's icon, only that of the site itself.
        assertNull(store.load(personal, "https://blog.example.com/"))
        assertNull(store.load(personal, "https://example.com/"))
        store.save(personal, "https://example.com/", icon(Color.RED))
        assertEquals(Color.RED, store.load(personal, "https://blog.example.com/")?.getPixel(0, 0))
        assertEquals(Color.GREEN, store.load(personal, "https://m.example.com/")?.getPixel(0, 0))
        // Nor another Profile's.
        assertNull(store.load(work, "https://blog.example.com/"))
        // Sites under a public suffix belong to different people: one github.io site's icon is not another's.
        store.save(personal, "https://github.io/", icon(Color.BLUE))
        store.save(personal, "https://alice.github.io/", icon(Color.YELLOW))
        assertNull(store.load(personal, "https://bob.github.io/"))
        assertEquals(Color.YELLOW, store.load(personal, "https://docs.alice.github.io/")?.getPixel(0, 0))
        // The site's new icon reaches the hosts that showed its old one, at once.
        store.save(personal, "https://example.com/", icon(Color.BLUE))
        assertEquals(Color.BLUE, store.cached(personal, "https://blog.example.com/")?.getPixel(0, 0) ?: store.load(personal, "https://blog.example.com/")?.getPixel(0, 0))
    }

    @Test
    fun theSameIconAgainIsNotWrittenAgain() = runBlocking {
        val store = SiteIconStore(root)
        store.save(personal, "https://example.com/", icon(Color.RED))
        val file = File(root, personal.value).listFiles()!!.single()
        file.setLastModified(1_000)
        // Every load of the site reports its icon again.
        assertTrue(store.save(personal, "https://example.com/next", icon(Color.RED)))
        assertEquals(1, store.version.value)
        assertEquals(1_000L, file.lastModified())
        // A changed icon is.
        store.save(personal, "https://example.com/", icon(Color.BLUE))
        assertEquals(2, store.version.value)
    }

    @Test
    fun aLargeIconIsScaledDownAndWhatHasNoSiteIsNotKept() = runBlocking {
        val store = SiteIconStore(root)
        store.save(personal, "https://example.com/", icon(Color.GREEN, size = 512))
        val kept = SiteIconStore(root).load(personal, "https://example.com/")!!
        assertEquals(SiteIconStore.MAX_SIZE to SiteIconStore.MAX_SIZE, kept.width to kept.height)

        store.save(personal, "about:blank", icon(Color.GREEN))
        store.save(personal, "data:text/html,<p>hi</p>", icon(Color.GREEN))
        assertNull(store.load(personal, "about:blank"))
        assertNull(store.load(personal, null))
        assertEquals(1, File(root, personal.value).list()?.size)
    }

    @Test
    fun iconsBelongToTheirProfileAndTheFolderDoesNotNameSites() = runBlocking {
        val store = SiteIconStore(root)
        store.save(personal, "https://example.com/", icon(Color.RED))
        assertNull(store.load(work, "https://example.com/"))
        store.save(work, "https://example.com/", icon(Color.BLUE))
        assertEquals(Color.RED, store.load(personal, "https://example.com/")?.getPixel(0, 0))
        assertEquals(Color.BLUE, store.load(work, "https://example.com/")?.getPixel(0, 0))

        val names = root.walk().filter { it.isFile }.map { it.name }.toList()
        assertEquals(2, names.size)
        assertTrue(names.toString(), names.none { "example" in it })

        // Deleting a Profile's icons leaves the other's.
        store.clear(work)
        assertNull(store.load(work, "https://example.com/"))
        assertNull(SiteIconStore(root).load(work, "https://example.com/"))
        assertNotNull(store.load(personal, "https://example.com/"))
    }

    @Test
    fun anIconThatCannotBeWrittenIsOnlyNotKept() = runBlocking {
        // A file where the icons' folder should be: nothing can be written under it.
        root.parentFile?.mkdirs()
        root.writeText("in the way")
        val store = SiteIconStore(root)
        assertEquals(false, store.save(personal, "https://example.com/", icon(Color.RED)))
        assertNull(store.cached(personal, "https://example.com/"))
        assertNull(store.load(personal, "https://example.com/"))
        assertEquals(0, store.version.value)
        root.delete()
        // Once it can be written, it is, and no draft is left beside it.
        assertEquals(true, store.save(personal, "https://example.com/", icon(Color.RED)))
        assertEquals(listOf(1), listOf(File(root, personal.value).list()?.size))
    }

    @Test
    fun savesOfTheSameSiteAtOnceLeaveOneWholeIcon() = runBlocking {
        val store = SiteIconStore(root)
        (1..12).map { n -> launch(Dispatchers.IO) { store.save(personal, "https://example.com/", icon(if (n % 2 == 0) Color.RED else Color.BLUE, size = 96)) } }.joinAll()
        val kept = SiteIconStore(root).load(personal, "https://example.com/")!!
        assertEquals(96 to 96, kept.width to kept.height)
        assertTrue(kept.getPixel(48, 48) in listOf(Color.RED, Color.BLUE))
        assertEquals(listOf(1), listOf(File(root, personal.value).list()?.size))
    }

    @Test
    fun aDeletedProfileKeepsNoIconAPageReportsLateAndTheNextStartSweepsWhatWasLeft() = runBlocking {
        val store = SiteIconStore(root)
        store.save(personal, "https://example.com/", icon(Color.RED))
        store.save(work, "https://example.com/", icon(Color.BLUE))
        store.clear(personal)
        // A page still on screen reports its icon after the Profile is gone.
        assertEquals(false, store.save(personal, "https://late.example/", icon(Color.GREEN)))
        assertTrue(!File(root, personal.value).exists())

        // Android ended the app after the Profile's row was deleted but before its icons were.
        val orphan = File(root, "3").apply { mkdirs() }
        File(orphan, "x.png").writeBytes(byteArrayOf(1))
        SiteIconStore(root).keepProfiles(setOf(personal, work))
        assertTrue(!orphan.exists())
        assertEquals(Color.BLUE, SiteIconStore(root).load(work, "https://example.com/")?.getPixel(0, 0))
    }

    @Test
    fun clearingKeepsOnlyTheIconsOfThePagesStillOnRecord() = runBlocking {
        val store = SiteIconStore(root)
        store.save(personal, "https://kept.example/", icon(Color.RED))
        store.save(personal, "https://visited.example/", icon(Color.BLUE))
        store.save(work, "https://visited.example/", icon(Color.BLUE))
        val before = store.version.value

        store.keepOnly(personal, listOf("https://www.kept.example/some/bookmark", "about:blank"))
        assertTrue(store.version.value > before)
        assertNotNull(store.load(personal, "https://kept.example/"))
        assertNull(store.load(personal, "https://visited.example/"))
        assertNull(SiteIconStore(root).load(personal, "https://visited.example/"))
        // Another Profile's are untouched.
        assertNotNull(store.load(work, "https://visited.example/"))
    }
}
