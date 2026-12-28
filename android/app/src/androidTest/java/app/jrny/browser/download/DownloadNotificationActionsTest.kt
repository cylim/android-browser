package app.jrny.browser.download

import android.app.NotificationManager
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.JrnyApplication
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.io.InputStream

/**
 * The download notification's own buttons, pressed as Android presses them: Pause goes through
 * its receiver, and Resume and Retry open the window, whose onNewIntent fetches the listed file
 * again in its Profile (SPEC, "Downloads").
 */
@RunWith(AndroidJUnit4::class)
class DownloadNotificationActionsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repositories = (context.applicationContext as JrnyApplication).repositories
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val downloader = SystemDownloader(context)
    private val server = TestServer(mapOf("/report.txt" to "ranged:report.txt:0123456789"))
    private val files = mutableListOf<String>()

    @After
    fun cleanUp() {
        files.forEach { file ->
            DownloadNotifications.cancel(context, file)
            runBlocking { repositories.downloads.byFile(file)?.second?.let { repositories.downloads.remove(it) } }
            runCatching { context.contentResolver.delete(Uri.parse(file), null, null) }
        }
        server.close()
    }

    /** The site's first 4 bytes, then nothing until the reader closes it, or, with [failing], a lost connection. */
    private class Start(private val failing: Boolean) : InputStream() {
        private var given = false

        @Volatile private var closed = false

        override fun read(): Int = throw UnsupportedOperationException()

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!given) {
                given = true
                "0123".toByteArray().copyInto(b, off)
                return 4
            }
            if (failing) throw IOException("the connection broke")
            while (!closed) Thread.sleep(20)
            throw IOException("closed")
        }

        override fun close() {
            closed = true
        }
    }

    /** A file of the Active Profile's list, from the test's server, whose first 4 bytes arrived. */
    /**
     * A listed file. With [listedOnceFailed] its row comes after its connection broke, so the
     * window, which goes on with a listed file by itself once a network is there, leaves it to
     * the notification's Retry.
     */
    private fun listed(failing: Boolean, listedOnceFailed: Boolean = false): String {
        var profile: app.jrny.browser.profile.ProfileId? = null
        compose.waitUntil(10_000) {
            compose.activityRule.scenario.onActivity { profile = it.browser!!.activeProfile.value?.id }
            profile != null
        }
        val name = "jrny-test-${System.nanoTime()}.txt"
        val file = downloader.receive(name, "text/plain", 10, Start(failing), FileNotice(private = false, locked = false, resumable = true))!!
        files += file
        if (listedOnceFailed) await("failed", timeoutMs = 10_000) { downloader.savedStatus(file).failure == Failure.Network }
        runBlocking { repositories.downloads.addSaved(profile!!, file, DownloadRequest(server.url("/report.txt"), name, "text/plain", 10, validator = "\"v1\"")) }
        return file
    }

    /** The ended notification of [file] once it shows, with its buttons other than Cancel. */
    private fun endedButton(file: String): android.app.Notification.Action = endedButtons(file).single { it.title.toString() != "Cancel" }

    private fun endedButtons(file: String): List<android.app.Notification.Action> {
        var actions: List<android.app.Notification.Action> = emptyList()
        await("the notification's buttons", timeoutMs = 10_000) {
            actions = manager.activeNotifications.singleOrNull { it.tag == file }?.notification?.actions?.toList().orEmpty()
            actions.isNotEmpty()
        }
        return actions
    }

    private fun awaitWhole(file: String) {
        await("the file is whole", timeoutMs = 30_000) { downloader.savedStatus(file) is DownloadStatus.Done }
        val text = context.contentResolver.openInputStream(Uri.parse(file))!!.use { it.readBytes().decodeToString() }
        assertEquals("0123456789", text)
    }

    @Test
    fun pauseAndThenResumeOnTheNotificationFinishTheFile() {
        val file = listed(failing = false)
        await("4 bytes in") { SystemDownloader.writing[file]?.written == 4L }
        val pause = DownloadNotifications.progress(context).actions.first { it.title.toString() == "Pause" }
        pause.actionIntent.send()
        await("paused", timeoutMs = 10_000) { downloader.savedStatus(file).failure == Failure.Paused }

        val resume = endedButton(file)
        assertEquals("Resume", resume.title.toString())
        resume.actionIntent.send()
        awaitWhole(file)
    }

    @Test
    fun cancelOnAPausedFilesNotificationDeletesWhatItGotAndTakesItsRowOff() {
        val file = listed(failing = false)
        await("4 bytes in") { SystemDownloader.writing[file]?.written == 4L }
        downloader.pauseSaved(file)
        await("paused", timeoutMs = 10_000) { downloader.savedStatus(file).failure == Failure.Paused }

        val buttons = endedButtons(file)
        assertEquals(listOf("Resume", "Cancel"), buttons.map { it.title.toString() })
        buttons.last().actionIntent.send()
        await("the row is off the list", timeoutMs = 10_000) { runBlocking { repositories.downloads.byFile(file) } == null }
        await("the file is gone", timeoutMs = 10_000) { downloader.savedStatus(file) == DownloadStatus.Gone }
        await("the notification is gone") { manager.activeNotifications.none { it.tag == file } }
    }

    @Test
    fun tappingAFinishedFileNoAppOpensShowsDownloadsAndSaysSo() {
        val name = "jrny-test-${System.nanoTime()}.okapinone"
        val type = "application/x-okapi-no-app"
        val file = downloader.receive(name, type, 4, "0123".byteInputStream(), FileNotice(private = false, locked = false, resumable = false))!!
        files += file
        await("the file is whole", timeoutMs = 10_000) { downloader.savedStatus(file) is DownloadStatus.Done }
        var tap: android.app.PendingIntent? = null
        await("the notification", timeoutMs = 10_000) {
            tap = manager.activeNotifications.singleOrNull { it.tag == file }?.notification?.contentIntent
            tap != null
        }
        compose.onNodeWithTag("close-panel").assertDoesNotExist()
        tap!!.send()
        // Sent straight to a viewer, Android drops the tap when no app takes the type. The window
        // pauses for its new intent, and the test finds no screen until it is back.
        compose.waitUntil(5_000) { runCatching { compose.onAllNodesWithTag("close-panel").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
        assertTrue(compose.onAllNodesWithText("Downloads").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun retryOnTheNotificationOfAFileWhoseConnectionBrokeFinishesIt() {
        val file = listed(failing = true, listedOnceFailed = true)

        val retry = endedButton(file)
        assertEquals("Retry", retry.title.toString())
        retry.actionIntent.send()
        awaitWhole(file)
    }
}
