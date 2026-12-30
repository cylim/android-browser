package app.jrny.browser

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.backup.BackupFailure
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.backup.BookmarkSummary
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Bookmark files with a real BrowserState and a throwaway database (SPEC, "Bookmark files"): the
 * Active Profile's bookmarks go out as the file other browsers import, and such a file comes in,
 * after the person says yes, in one step, once, and with an "Undo".
 */
@RunWith(AndroidJUnit4::class)
class BookmarkFilesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val profiles = repositories.profiles
    private val settingsFile = "test-settings-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE), existingInstall = true)
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = File(context.cacheDir, "test-site-icons-${System.nanoTime()}")
    private val files = mutableListOf<File>()
    private lateinit var scope: CoroutineScope
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private lateinit var browser: BrowserState
    private lateinit var personal: Profile

    @Before
    fun start() {
        runBlocking { profiles.ensureFirstProfile("Personal") }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val services = BrowserServices(
            context, repositories, FakeDownloader(), PrivateTabs(), settings, linkWrappers,
            SearchSuggestions { _, _ -> emptyList() }, app.jrny.browser.icons.SiteIconStore(iconFolder),
            scope = servicesScope,
        )
        browser = onMain { BrowserState(context, services, scope) }
        await("active Profile") { browser.active.value != null }
        personal = onMain { browser.active.value!!.profile }
    }

    @After
    fun close() {
        onMain { browser.destroy() }
        runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
        files.forEach { it.delete() }
    }

    private fun file(text: String? = null): Uri {
        val file = File(context.cacheDir, "test-bookmarks-${System.nanoTime()}.html")
        files += file
        text?.let(file::writeText)
        return Uri.fromFile(file)
    }

    private fun pinned(profile: Profile = personal): List<PinnedItem> = runBlocking { repositories.bookmarks.pinned(profile.id).first() }

    /** The top level as names, each Folder with the names of what it holds. */
    private fun shape(profile: Profile = personal): List<String> = pinned(profile).map(::text)

    private fun text(item: PinnedItem): String = when (item) {
        is PinnedItem.Page -> item.bookmark.title
        is PinnedItem.Group -> item.folder.name + item.folder.items.joinToString(", ", " [", "]") { text(it) }
    }

    /** A Chrome export, as Chromium's `bookmark_html_writer.cc` writes it, with a bookmarklet in its bar. */
    private val chromeFile = """
        <!DOCTYPE NETSCAPE-Bookmark-file-1>
        <!-- This is an automatically generated file.
             It will be read and overwritten.
             DO NOT EDIT! -->
        <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
        <TITLE>Bookmarks</TITLE>
        <H1>Bookmarks</H1>
        <DL><p>
            <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1700000000" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks bar</H3>
            <DL><p>
                <DT><A HREF="https://news.example/" ADD_DATE="1650000000">News</A>
                <DT><H3 ADD_DATE="1650000100" LAST_MODIFIED="0">work</H3>
                <DL><p>
                    <DT><A HREF="https://mail.example/" ADD_DATE="1650000200">Mail</A>
                    <DT><H3 ADD_DATE="1650000300" LAST_MODIFIED="0">Clients</H3>
                    <DL><p>
                        <DT><A HREF="https://alpha.example/" ADD_DATE="1650000400">Alpha</A>
                    </DL><p>
                </DL><p>
                <DT><A HREF="javascript:alert(1)" ADD_DATE="1650000500">Bookmarklet</A>
            </DL><p>
            <DT><A HREF="https://recipes.example/" ADD_DATE="1650000600">Recipes</A>
        </DL><p>
    """.trimIndent()

    @Test
    fun theActiveProfilesBookmarksAreExportedAsTheFileOtherBrowsersImport() {
        runBlocking {
            repositories.bookmarks.add(personal.id, "https://top.example/", "Top & first")
            repositories.bookmarks.add(personal.id, "https://filed.example/", "Filed")
            val folder = repositories.bookmarks.addFolder(personal.id, "Reading")!!
            val filed = repositories.bookmarks.bookmarks(personal.id).first().single { it.url == "https://filed.example/" }
            repositories.bookmarks.move(filed, pinned().filterIsInstance<PinnedItem.Group>().single { it.folder.id == folder }.folder)
            // Another Profile's bookmarks stay out of it.
            val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build)
            repositories.bookmarks.add(work.id, "https://work.example/", "Work")
        }
        val target = file()
        onMain { browser.exportBookmarks(personal, target) }
        await("exported") { browser.backupStep == BackupStep.BookmarksExported }
        val html = File(target.path!!).readText()
        assertTrue(html.startsWith("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assertTrue(html, Regex("<DT><A HREF=\"https://top.example/\" ADD_DATE=\"\\d+\">Top &amp; first</A>").containsMatchIn(html))
        assertTrue(html, Regex("<DT><H3 ADD_DATE=\"\\d+\">Reading</H3>\n    <DL><p>\n        <DT><A HREF=\"https://filed.example/\" ADD_DATE=\"\\d+\">Filed</A>").containsMatchIn(html))
        assertFalse(html.contains("work.example"))
    }

    @Test
    fun aFileComesInAfterTheProfilesOwnBookmarksOnceAndUndoTakesItOutAgain() {
        runBlocking {
            repositories.bookmarks.add(personal.id, "https://news.example/", "My news")
            repositories.bookmarks.addFolder(personal.id, "Work")
        }
        await("bookmarked") { browser.bookmarks.value.size == 1 }
        val before = shape()
        val source = file(chromeFile)

        onMain { browser.openBookmarks(personal, source) }
        await("read") { browser.backupStep is BackupStep.BookmarksReady }
        // News is here already; "work" is the Profile's own Work; Clients inside it is new.
        assertEquals(
            // In a new Folder, the file's work and its Clients are new inside it.
            BookmarkSummary("Personal", bookmarks = 3, folders = 1, already = 1, notWeb = 1, overLimit = 0, newFolder = "Imported bookmarks", foldersInIt = 3, inFolder = false),
            (onMain { browser.backupStep } as BackupStep.BookmarksReady).summary,
        )
        // Nothing changes before the person says yes.
        assertEquals(before, shape())

        onMain { browser.importBookmarks() }
        await("imported") { browser.backupStep == BackupStep.BookmarksImported("Personal") }
        assertEquals(listOf("My news", "Work [Mail, Clients [Alpha]]", "Recipes"), shape())
        // The file's dates come with them.
        val alpha = pinned().filterIsInstance<PinnedItem.Group>().single { it.folder.name == "Work" }.folder.items
            .filterIsInstance<PinnedItem.Group>().single { it.folder.name == "Clients" }
        assertEquals(1650000400_000L, alpha.folder.bookmarks.single().createdAt)
        assertEquals(1650000300_000L, alpha.folder.createdAt)

        // The same file again adds nothing.
        onMain { browser.openBookmarks(personal, source) }
        await("read again") { browser.backupStep is BackupStep.BookmarksReady }
        assertEquals(
            BookmarkSummary("Personal", bookmarks = 0, folders = 0, already = 4, notWeb = 1, overLimit = 0, newFolder = null, foldersInIt = 0),
            (onMain { browser.backupStep } as BackupStep.BookmarksReady).summary,
        )
        onMain { browser.dismissBackup() }

        // A dismissed file is forgotten: nothing comes in from it.
        onMain { browser.importBookmarks() }
        assertNull(onMain { browser.backupStep })

        // Undo takes out what the last import added, and only that.
        runBlocking { repositories.bookmarks.add(personal.id, "https://later.example/", "Later") }
        val cakes = file(chromeFile.replace("https://recipes.example/\" ADD_DATE=\"1650000600\">Recipes", "https://cakes.example/\" ADD_DATE=\"1650000600\">Cakes"))
        onMain { browser.openBookmarks(personal, cakes) }
        await("read cakes") { browser.backupStep is BackupStep.BookmarksReady }
        onMain { browser.importBookmarks() }
        await("imported cakes") { browser.backupStep is BackupStep.BookmarksImported }
        assertEquals(listOf("My news", "Work [Mail, Clients [Alpha]]", "Recipes", "Later", "Cakes"), shape())
        // Once the Profile's lock closes, Undo waits for it to open again.
        runBlocking { profiles.update(personal.copy(locked = true)) }
        await("locked") { browser.profiles.value.single().locked }
        onMain { browser.lockAll() }
        assertEquals(onMain { browser.locksBefore(browser.profiles.value.single()) }, onMain { browser.locksBeforeBookmarkUndo() })
        assertTrue(onMain { browser.locksBeforeBookmarkUndo() }.isNotEmpty())
        onMain { browser.undoBookmarkImport() }
        Thread.sleep(500)
        assertEquals(BackupStep.BookmarksImported("Personal"), onMain { browser.backupStep })
        assertEquals(listOf("My news", "Work [Mail, Clients [Alpha]]", "Recipes", "Later", "Cakes"), shape())
        onMain { browser.unlock(browser.locksBeforeBookmarkUndo()) }
        onMain { browser.undoBookmarkImport() }
        await("undone") { browser.backupStep == BackupStep.BookmarksUndone }
        assertEquals(listOf("My news", "Work [Mail, Clients [Alpha]]", "Recipes", "Later"), shape())
    }

    /** A browser's file of [count] bookmarks loose in its bookmarks bar, as Chrome writes it. */
    private fun largeFile(count: Int) = buildString {
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        append("<DT><H3 ADD_DATE=\"1600000000\" PERSONAL_TOOLBAR_FOLDER=\"true\">Bookmarks bar</H3>\n<DL><p>\n")
        repeat(count) { append("<DT><A HREF=\"https://site$it.example/\" ADD_DATE=\"1650000000\">Site $it</A>\n") }
        append("</DL><p>\n</DL><p>\n")
    }

    @Test
    fun aLargeFileGoesInANewClosedFolderAtFirstAndUndoTakesTheFolderAway() {
        runBlocking {
            repositories.bookmarks.add(personal.id, "https://mine.example/", "Mine")
            // A Folder of that name is here already, so the new one gets another.
            repositories.bookmarks.addFolder(personal.id, "Imported bookmarks")
        }
        await("bookmarked") { browser.bookmarks.value.size == 1 }
        val before = shape()

        onMain { browser.openBookmarks(personal, file(largeFile(2_000))) }
        await("read") { browser.backupStep is BackupStep.BookmarksReady }
        val summary = (onMain { browser.backupStep } as BackupStep.BookmarksReady).summary
        assertEquals(BookmarkSummary("Personal", 2_000, 0, 0, 0, 0, newFolder = "Imported bookmarks 2", foldersInIt = 1, inFolder = true), summary)

        val started = System.nanoTime()
        onMain { browser.importBookmarks(inFolder = summary.inFolder) }
        await("imported") { browser.backupStep == BackupStep.BookmarksImported("Personal", "Imported bookmarks 2") }
        android.util.Log.i("BookmarkFilesTest", "2000 bookmarks imported into a Folder in ${(System.nanoTime() - started) / 1_000_000} ms")
        // The top level gains one closed Folder, and the 2,000 are in it.
        val top = pinned()
        assertEquals(before.size + 1, top.size)
        val folder = top.filterIsInstance<PinnedItem.Group>().single { it.folder.name == "Imported bookmarks 2" }.folder
        assertTrue(folder.collapsed)
        assertEquals(2_000, folder.bookmarks.size)
        assertEquals("Site 0", folder.bookmarks.first().title)

        onMain { browser.undoBookmarkImport() }
        await("undone") { browser.backupStep == BackupStep.BookmarksUndone }
        assertEquals(before, shape())
    }

    @Test
    fun theFileKeepsItsPlacesWhenThePersonTurnsTheNewFolderOff() {
        onMain { browser.openBookmarks(personal, file(largeFile(30))) }
        await("read") { browser.backupStep is BackupStep.BookmarksReady }
        assertTrue((onMain { browser.backupStep } as BackupStep.BookmarksReady).summary.inFolder)
        onMain { browser.importBookmarks(inFolder = false) }
        await("imported") { browser.backupStep == BackupStep.BookmarksImported("Personal") }
        assertEquals((0 until 30).map { "Site $it" }, shape())
        onMain { browser.undoBookmarkImport() }
        await("undone") { browser.backupStep == BackupStep.BookmarksUndone }
        assertTrue(pinned().isEmpty())
    }

    @Test
    fun aFileThatIsntABookmarkFileIsRefused() {
        onMain { browser.openBookmarks(personal, file("{\"format\":\"okapi-backup\",\"version\":1}")) }
        await("refused") { browser.backupStep == BackupStep.Failed(BackupFailure.NoBookmarks) }
        assertTrue(pinned().isEmpty())
    }

    @Test
    fun aLockedProfilesBookmarksNeitherGoOutNorShowWhatTheyHold() {
        runBlocking {
            repositories.bookmarks.add(personal.id, "https://secret.example/", "Secret")
            // Locked as from an earlier run: closed until the person proves it is them.
            profiles.update(personal.copy(locked = true))
        }
        await("locked") { browser.profiles.value.single().locked }
        val locked = onMain { browser.profiles.value.single() }
        val target = file()
        onMain { browser.exportBookmarks(locked, target) }
        onMain { browser.openBookmarks(locked, file(chromeFile)) }
        Thread.sleep(500)
        assertNull(onMain { browser.backupStep })
        assertFalse(File(target.path!!).exists())

        // Once unlocked, it does.
        onMain { browser.unlock(browser.locksBefore(locked)) }
        onMain { browser.exportBookmarks(locked, target) }
        await("exported") { browser.backupStep == BackupStep.BookmarksExported }
        assertTrue(File(target.path!!).readText().contains("https://secret.example/"))
    }
}
