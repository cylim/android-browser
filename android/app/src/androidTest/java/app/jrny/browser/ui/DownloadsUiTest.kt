package app.jrny.browser.ui

import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import app.jrny.browser.patientComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.tapUntil
import app.jrny.browser.SavedFileNotice
import app.jrny.browser.TestServer
import app.jrny.browser.stopClockUntilShown
import app.jrny.browser.tapOnceArmed
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.download.Download
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.download.Failure
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Agreeing to a download, the note that it started, and the Downloads list. */
@RunWith(AndroidJUnit4::class)
class DownloadsUiTest {

    @get:Rule
    val compose = patientComposeRule()

    private lateinit var tab: Tab
    private val server = TestServer(
        mapOf(
            "/page" to "<title>page</title><a id=f href=/file>file</a>",
            "/file" to "download:report.pdf:0123456789",
        ),
    )
    private var downloads by mutableStateOf(emptyList<Download>())
    private var statuses by mutableStateOf(emptyMap<Long, DownloadStatus>())

    /** The list id of each download the panel asked the status of, once per ask. */
    private val askedFor = java.util.concurrent.CopyOnWriteArrayList<Long>()
    private val started = mutableListOf<DownloadRequest>()
    private val opened = mutableListOf<Download>()
    private val removed = mutableListOf<Download>()
    private val retried = mutableListOf<Download>()
    private val paused = mutableListOf<Download>()
    private val deleted = mutableListOf<Download>()
    private var canOpen = true
    private var pageFileSaved by mutableStateOf<SavedFileNotice?>(null)
    private val notSaved = SavedFileNotice(TabId(1), "report.pdf", saved = false)
    private var retriedByItself by mutableStateOf(0)

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-downloads")))
            tab.load(server.url("/page"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "page" }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    private fun show(size: DpSize) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(),
                    TestProfiles.ui(),
                    LibraryUi(
                        downloads = downloads,
                        startDownload = { started += it },
                        downloadStatuses = { asked ->
                            askedFor += asked.map(Download::id)
                            asked.associate { it.id to (statuses[it.id] ?: DownloadStatus.Gone) }
                        },
                        openDownload = {
                            opened += it
                            canOpen
                        },
                        removeDownload = { removed += it },
                        retryDownload = { retried += it },
                        downloadsRetried = retriedByItself,
                        pauseDownload = { paused += it },
                        // The file stays, as when another app owns it.
                        deleteDownload = { deleted += it; false },
                    ),
                    links = LinksUi(pageFileSaved = pageFileSaved, dismissPageFileSaved = { pageFileSaved = null }),
                )
            }
        }
    }

    private fun clickLink(id: String) {
        runInPage(tab, "document.getElementById('$id').click()")
        compose.waitUntil(10_000) { tab.download != null }
    }

    private fun download(id: Long, name: String) = Download(id, 100 + id, server.url("/$name"), name, "application/pdf", startedAt = 1_700_000_000_000)

    /** A page can offer a file under a finger about to tap: a tap the moment the offer shows does nothing. */
    @Test
    fun aDownloadOfferTakesNoTapTheMomentItShows() {
        show(PHONE_PORTRAIT)
        compose.mainClock.autoAdvance = false
        clickLink("f")
        compose.stopClockUntilShown("confirm-download")
        compose.onNodeWithTag("confirm-download").performClick()
        assertEquals(emptyList<DownloadRequest>(), started)

        compose.tapOnceArmed("confirm-download") { started.isNotEmpty() }
        assertEquals(listOf("report.pdf"), started.map { it.fileName })
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun aFileDownloadsOnlyAfterThePersonAgrees() {
        show(PHONE_PORTRAIT)
        clickLink("f")
        compose.onNodeWithText("Download report.pdf?").assertExists()
        val size = Formatter.formatShortFileSize(InstrumentationRegistry.getInstrumentation().targetContext, 10)
        compose.onNodeWithText(size, substring = true).assertExists()
        assertEquals(emptyList<DownloadRequest>(), started)

        compose.onNodeWithTag("confirm-download").performClick()
        assertEquals(listOf("report.pdf"), started.map { it.fileName })
        compose.onNodeWithTag("download-dialog").assertDoesNotExist()

        // The note names the file and leads to the list.
        compose.onNodeWithText("Downloading report.pdf").assertExists()
        tapUntil(compose, "download-started-action") { compose.onAllNodesWithTag("panel-Downloads").fetchSemanticsNodes().isNotEmpty() }
    }

    /** A second file of one name is saved as "report (1).pdf": the note names it so, and once it is done, opens it. */
    @Test
    fun theNoteNamesTheFileAsSavedAndOpensItOnceDone() {
        show(PHONE_PORTRAIT)
        clickLink("f")
        compose.onNodeWithTag("confirm-download").performClick()
        val saved = Download(7, 107, server.url("/file"), "report (1).pdf", "application/pdf", startedAt = System.currentTimeMillis())
        statuses = mapOf(7L to DownloadStatus.Running(written = 4, size = 10))
        downloads = listOf(download(1, "report.pdf"), saved)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Downloading report (1).pdf").fetchSemanticsNodes().isNotEmpty() }

        statuses = mapOf(7L to DownloadStatus.Done(10))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("report (1).pdf is downloaded").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("download-started-action").assert(hasText("Open")).performClick()
        assertEquals(listOf(saved), opened)
    }

    @Test
    fun theDownloadingNoteGoesByItself() {
        show(PHONE_PORTRAIT)
        clickLink("f")
        compose.onNodeWithTag("confirm-download").performClick()
        compose.onNodeWithText("Downloading report.pdf").assertExists()
        // A note, not a question: it doesn't stay over the page after the file is done.
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(10_000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Downloading report.pdf").assertDoesNotExist()
    }

    @Test
    fun aFileThatCantBeSavedAfterAllSaysSoInPlaceOfDownloading() {
        show(PHONE_PORTRAIT)
        clickLink("f")
        compose.onNodeWithTag("confirm-download").performClick()
        compose.onNodeWithText("Downloading report.pdf").assertExists()

        // The Downloads folder refused the file.
        compose.runOnUiThread { pageFileSaved = notSaved }
        compose.waitForIdle()
        compose.onNodeWithText("Downloading report.pdf").assertDoesNotExist()
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.page_file_failed, "report.pdf")).assertExists()
    }

    /** The reason comes first, so a long name can't hide it. */
    @Test
    fun aFileTheDeviceHasNoRoomForSaysSo() {
        show(PHONE_PORTRAIT)
        compose.runOnUiThread { pageFileSaved = notSaved.copy(noRoom = true) }
        compose.onNodeWithText("Not enough storage\nreport.pdf couldn't be saved").assertExists()
    }

    @Test
    fun theSameFileFailingTwiceSaysSoTwice() {
        val failed = InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.page_file_failed, "report.pdf")
        show(PHONE_PORTRAIT)
        clickLink("f")
        compose.onNodeWithTag("confirm-download").performClick()
        compose.runOnUiThread { pageFileSaved = notSaved }
        compose.onNodeWithText(failed).assertExists()

        // Tried again without closing the notice. The new save clears it, and fails the same way
        // before the screen draws again.
        clickLink("f")
        compose.onNodeWithTag("confirm-download").performClick()
        compose.runOnUiThread {
            pageFileSaved = null
            pageFileSaved = notSaved
        }
        compose.onNodeWithText("Downloading report.pdf").assertDoesNotExist()
        compose.onNodeWithText(failed).assertExists()

        // Closing it leaves nothing behind, not "Downloading".
        compose.onNodeWithContentDescription(InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.dismiss)).performClick()
        compose.onNodeWithTag("page-file-prompt").assertDoesNotExist()
        compose.onNodeWithText("Downloading report.pdf").assertDoesNotExist()
    }

    @Test
    fun cancellingStartsNothing() {
        show(TABLET_LANDSCAPE)
        clickLink("f")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("download-dialog").assertDoesNotExist()
        compose.onNodeWithTag("download-started-prompt").assertDoesNotExist()
        assertEquals(emptyList<DownloadRequest>(), started)
        assertEquals(null, tab.download)
    }

    @Test
    fun aFileWithNothingToReadCantBeDownloadedAndSaysSo() {
        var dismissed = 0
        // An offer whose response had no body.
        val made = DownloadRequest("blob:https://example.com/1b2c", "made-here.txt", "text/plain", -1)
        compose.setContent {
            JrnyTheme { DownloadDialog(made, onDownload = { started += made }, onDismiss = { dismissed++ }) }
        }
        compose.onNodeWithText("Download made-here.txt?").assertExists()
        compose.onNodeWithText("This kind of file can't be downloaded yet.").assertExists()
        compose.onNodeWithTag("confirm-download").assertDoesNotExist()
        compose.onNodeWithText("OK").performClick()
        assertEquals(1, dismissed)
        assertEquals(emptyList<DownloadRequest>(), started)
    }

    @Test
    fun theSearchFieldFindsDownloadsByTheWordsOfTheirName() {
        downloads = listOf(download(3, "Tax return 2026.pdf"), download(2, "holiday.jpg"), download(1, "Résumé.pdf"))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()
        // Words in any order, in either case.
        compose.onNodeWithTag("downloads-search").performTextInput("2026 TAX")
        compose.onNodeWithText("Tax return 2026.pdf").assertExists()
        compose.onNodeWithText("holiday.jpg").assertDoesNotExist()
        compose.onNodeWithTag("downloads-search").performTextReplacement("résumé")
        compose.onNodeWithText("Résumé.pdf").assertExists()
        compose.onNodeWithText("Tax return 2026.pdf").assertDoesNotExist()
        compose.onNodeWithTag("downloads-search").performTextReplacement("nothing")
        compose.onNodeWithText("No download in this Profile matches.").assertExists()
        compose.onNodeWithTag("downloads-search-clear").performClick()
        compose.onNodeWithText("holiday.jpg").assertExists()
    }

    @Test
    fun theListShowsWhereEachDownloadStandsAndOpensFinishedFiles() {
        downloads = listOf(download(3, "running.pdf"), download(2, "done.pdf"), download(1, "failed.pdf"))
        statuses = mapOf(3L to DownloadStatus.Running(400_000, 1_000_000), 2L to DownloadStatus.Done(2000), 1L to DownloadStatus.Failed())
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()

        compose.onNodeWithText("Downloading · 40%", substring = true).assertExists()
        // The size in the device's own format, which has its own spacing characters.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // A running file says how much of how much it has, as Chrome's row does.
        compose.onNodeWithText("${Formatter.formatShortFileSize(context, 400_000)} of ${Formatter.formatShortFileSize(context, 1_000_000)}", substring = true).assertExists()
        val size = Formatter.formatShortFileSize(context, 2000)
        compose.onNodeWithText(size, substring = true).assertExists()
        compose.onNodeWithText("Failed", substring = true).assertExists()

        // Only a finished file opens.
        compose.onNodeWithText("running.pdf").performClick()
        assertEquals(emptyList<Download>(), opened)
        compose.onNodeWithText("done.pdf").performClick()
        assertEquals(listOf(downloads[1]), opened)

        // The button says what it will do: cancel a running download, take a finished one off the list.
        compose.onNodeWithContentDescription("Cancel the download of running.pdf").performClick()
        compose.onNodeWithContentDescription("Remove done.pdf from the list").performClick()
        assertEquals(listOf(downloads[0], downloads[1]), removed)

        // Only a failed one can be retried.
        compose.onNodeWithContentDescription("Retry the download of running.pdf").assertDoesNotExist()
        compose.onNodeWithContentDescription("Retry the download of done.pdf").assertDoesNotExist()
        compose.onNodeWithContentDescription("Retry the download of failed.pdf").performClick()
        assertEquals(listOf(downloads[2]), retried)
    }

    /** A finished, failed or gone file can't change by itself, so a running one doesn't make the list ask about them each second. */
    @Test
    fun whileOneFileDownloadsTheListAsksAgainOnlyAboutThatOne() {
        downloads = listOf(download(4, "running.pdf"), download(3, "done.pdf"), download(2, "failed.pdf"), download(1, "gone.pdf"))
        statuses = mapOf(4L to DownloadStatus.Running(40, 100), 3L to DownloadStatus.Done(2000), 2L to DownloadStatus.Failed())
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()
        compose.onNodeWithText("Downloading · 40%", substring = true).assertExists()

        statuses = statuses + (4L to DownloadStatus.Running(70, 100))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Downloading · 70%", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("each file once, then only the running one", listOf(4L, 3L, 2L, 1L), askedFor.take(4))
        assertEquals(setOf(4L), askedFor.drop(4).toSet())
        // The other rows still show where they stand.
        compose.onNodeWithText("Failed", substring = true).assertExists()

        statuses = statuses + (4L to DownloadStatus.Done(5000))
        val size = Formatter.formatShortFileSize(InstrumentationRegistry.getInstrumentation().targetContext, 5000)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(size, substring = true).fetchSemanticsNodes().isNotEmpty() }
        val asks = askedFor.size
        Thread.sleep(2_500)
        compose.waitForIdle()
        assertEquals("the list stops asking once nothing runs", asks, askedFor.size)
    }

    @Test
    fun theListIsGroupedByDayAsTheHistoryIs() {
        val now = System.currentTimeMillis()
        downloads = listOf(
            download(3, "today.pdf").copy(startedAt = now),
            download(2, "yesterday.pdf").copy(startedAt = now - 86_400_000L),
            download(1, "older.pdf").copy(startedAt = now - 10 * 86_400_000L),
        )
        statuses = downloads.associate { it.id to DownloadStatus.Done(2000) }
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()

        val headings = compose.onAllNodesWithTag("history-heading").fetchSemanticsNodes()
            .map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString() }
        assertEquals(3, headings.size)
        assertEquals(listOf("Today", "Yesterday"), headings.take(2))
        // Each row says only its time: its day is the heading above it.
        val time = android.text.format.DateUtils.formatDateTime(InstrumentationRegistry.getInstrumentation().targetContext, now, android.text.format.DateUtils.FORMAT_SHOW_TIME)
        assertEquals(3, compose.onAllNodesWithText(time, substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun aFileThatGoesOnByItselfShowsItsProgressInTheOpenList() {
        val broken = download(1, "broken.iso").copy(fileUri = "content://test/broken.iso", webFile = true)
        downloads = listOf(broken)
        statuses = mapOf(1L to DownloadStatus.Failed(Failure.Network))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Retry the download of broken.iso").assertExists()
        // The row says why it stopped, not only that it failed.
        compose.onNodeWithText("Connection lost", substring = true).assertExists()

        // The device is online again and Okapi fetches the file again, with no tap and no new row.
        statuses = mapOf(1L to DownloadStatus.Running(30, 100))
        retriedByItself++
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Downloading · 30%", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Retry the download of broken.iso").assertDoesNotExist()
        assertEquals(emptyList<Download>(), retried)
    }

    @Test
    fun aFileCanBePausedResumedAndDeleted() {
        fun saved(id: Long, name: String) = download(id, name).copy(fileUri = "content://test/$name", webFile = true)
        downloads = listOf(saved(4, "big.iso"), saved(3, "paused.iso"), saved(2, "full.iso"), saved(1, "done.pdf"))
        statuses = mapOf(
            4L to DownloadStatus.Running(50, 100),
            3L to DownloadStatus.Failed(Failure.Paused, written = 12_000_000, size = 42_000_000),
            2L to DownloadStatus.Failed(Failure.NoSpace),
            1L to DownloadStatus.Done(10),
        )
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()

        compose.onNodeWithContentDescription("Pause the download of big.iso").performClick()
        assertEquals(listOf(downloads[0]), paused)
        compose.onNodeWithText("Paused", substring = true).assertExists()
        // The paused row says how much it holds.
        compose.onNodeWithText("Paused · 12 MB of 42 MB", substring = true).assertExists()
        compose.onNodeWithContentDescription("Resume the download of paused.iso").performClick()
        assertEquals(listOf(downloads[1]), retried)
        compose.onNodeWithText("Not enough storage", substring = true).assertExists()
        compose.onNodeWithContentDescription("Retry the download of full.iso").assertExists()

        // A finished file's button asks whether to keep the file.
        compose.onNodeWithContentDescription("Remove done.pdf from the list").performClick()
        compose.onNodeWithText("Remove from the list").performClick()
        assertEquals(listOf(downloads[3]), removed)
        compose.onNodeWithContentDescription("Remove done.pdf from the list").performClick()
        compose.onNodeWithText("Delete the file").performClick()
        compose.waitUntil(5_000) { deleted.isNotEmpty() }
        assertEquals(listOf(downloads[3]), deleted)
        compose.onNodeWithText("This file couldn't be deleted. A file manager app can still delete it.").assertExists()
    }

    @Test
    fun aFileNoAppCanOpenSaysSo() {
        canOpen = false
        downloads = listOf(download(1, "strange.xyz"))
        statuses = mapOf(1L to DownloadStatus.Done(10))
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()
        compose.onNodeWithText("strange.xyz").performClick()
        compose.onNodeWithText("No app on this device can open this file.").assertExists()
    }

    @Test
    fun anEmptyListSaysWhatWillShowThere() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-downloads").performScrollTo().performClick()
        compose.onNodeWithText("Files you download in this Profile show here.").assertExists()
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
