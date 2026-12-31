package app.jrny.browser.download

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the notification of a finished file says and opens, for each kind of file (SPEC, "Locks"). */
@RunWith(AndroidJUnit4::class)
class DownloadNotificationsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val address = "content://test/notice/${System.nanoTime()}"

    /** The tap that opens Okapi itself, as a launcher would. */
    private val openApp = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    @After
    fun cancel() = DownloadNotifications.cancel(context, address)

    private fun finished(notice: FileNotice): android.app.Notification {
        DownloadNotifications.ended(context, address, SystemDownloader.Writing("salary-review.pdf", "application/pdf", 3, notice), DownloadStatus.Done(3))
        // Android posts it a moment later.
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            manager.activeNotifications.singleOrNull { it.tag == address }?.let { return it.notification }
            check(System.currentTimeMillis() < deadline) { "no notification" }
            Thread.sleep(50)
        }
    }

    private fun title(notification: android.app.Notification) = notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString()

    @Test
    fun aLockedFileIsNotNamedAndItsTapOpensOkapiNotTheFile() {
        val notification = finished(FileNotice(private = false, locked = true))
        assertFalse(title(notification), title(notification).contains("salary"))
        assertEquals(openApp, notification.contentIntent)
    }

    @Test
    fun aPrivateTabsFileIsNotNamedButItsTapOpensIt() {
        val notification = finished(FileNotice(private = true, locked = false))
        assertFalse(title(notification), title(notification).contains("salary"))
        assertNotEquals(openApp, notification.contentIntent)
    }

    @Test
    fun anOrdinaryFileIsNamedAndItsTapOpensIt() {
        val notification = finished(FileNotice.NAMED)
        assertTrue(title(notification), title(notification).contains("salary-review.pdf"))
        assertNotEquals(openApp, notification.contentIntent)
    }

    @Test
    fun aFullStorageIsNamedAsTheReason() {
        DownloadNotifications.ended(context, address, SystemDownloader.Writing("big.iso", "", 3, FileNotice.NAMED), DownloadStatus.Failed(Failure.NoSpace))
        val deadline = System.currentTimeMillis() + 5_000
        while (manager.activeNotifications.none { it.tag == address }) {
            check(System.currentTimeMillis() < deadline) { "no notification" }
            Thread.sleep(50)
        }
        val notification = manager.activeNotifications.single { it.tag == address }.notification
        assertEquals("big.iso didn't download: the device's storage is full", title(notification))
    }

    @Test
    fun cancelOnTheProgressNotificationStopsAndDeletesTheFile() {
        val endless = object : java.io.InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                Thread.sleep(5)
                b.fill('x'.code.toByte(), off, off + len)
                return len
            }
        }
        val downloader = SystemDownloader(context)
        val file = downloader.receive("jrny-test-${System.nanoTime()}.bin", "application/octet-stream", -1L, endless, FileNotice.NAMED)!!
        val action = DownloadNotifications.progress(context).actions.single()
        assertEquals("Cancel", action.title.toString())
        action.actionIntent.send()
        val deadline = System.currentTimeMillis() + 10_000
        while (downloader.savedStatus(file) != DownloadStatus.Gone) {
            check(System.currentTimeMillis() < deadline) { "still ${downloader.savedStatus(file)}" }
            Thread.sleep(50)
        }
    }

    private fun failed(notice: FileNotice): android.app.Notification {
        // Gone first, so the one read below is this one.
        DownloadNotifications.cancel(context, address)
        val gone = System.currentTimeMillis() + 5_000
        while (manager.activeNotifications.any { it.tag == address }) {
            check(System.currentTimeMillis() < gone) { "still shown" }
            Thread.sleep(50)
        }
        DownloadNotifications.ended(context, address, SystemDownloader.Writing("big.iso", "", 3, notice), DownloadStatus.Failed(Failure.Network))
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            manager.activeNotifications.singleOrNull { it.tag == address }?.let { return it.notification }
            check(System.currentTimeMillis() < deadline) { "no notification" }
            Thread.sleep(50)
        }
    }

    @Test
    fun aFailedFileFromTheWebOffersRetryAndNoOtherDoes() {
        assertEquals(listOf("Retry", "Cancel"), failed(FileNotice(private = false, locked = false, resumable = true)).actions.orEmpty().map { it.title.toString() })
        // A page's own file offers only Cancel: nothing could retry it. A Private Tab's and a
        // locked Profile's offer none, since their notifications name no file.
        assertEquals(listOf("Cancel"), failed(FileNotice.NAMED).actions.orEmpty().map { it.title.toString() })
        assertTrue(failed(FileNotice(private = true, locked = false, resumable = true)).actions.isNullOrEmpty())
        assertTrue(failed(FileNotice(private = false, locked = true, resumable = true)).actions.isNullOrEmpty())
        // A whole file offers none.
        assertTrue(finished(FileNotice(private = false, locked = false, resumable = true)).actions.isNullOrEmpty())
    }

    @Test
    fun pauseOnTheProgressNotificationKeepsWhatTheFileGot() {
        val endless = object : java.io.InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                Thread.sleep(5)
                b.fill('x'.code.toByte(), off, off + len)
                return len
            }
        }
        val downloader = SystemDownloader(context)
        val fileName = "jrny-test-${System.nanoTime()}.bin"
        val file = downloader.receive(fileName, "application/octet-stream", -1L, endless, FileNotice(private = false, locked = false, resumable = true))!!
        try {
            val actions = DownloadNotifications.progress(context).actions.map { it.title.toString() to it.actionIntent }
            assertEquals(listOf("Pause", "Cancel"), actions.map { it.first })
            actions.first().second.send()
            val deadline = System.currentTimeMillis() + 10_000
            while (downloader.savedStatus(file).failure != Failure.Paused) {
                check(System.currentTimeMillis() < deadline) { "still ${downloader.savedStatus(file)}" }
                Thread.sleep(50)
            }
            // The shade still says the file is there, paused, and offers Resume.
            var paused: android.app.Notification? = null
            while (paused == null) {
                paused = manager.activeNotifications.singleOrNull { it.tag == file }?.notification
                check(paused != null || System.currentTimeMillis() < deadline) { "no paused notification" }
                Thread.sleep(50)
            }
            assertTrue(title(paused), title(paused).startsWith(fileName) && title(paused).endsWith("is paused"))
            assertEquals(listOf("Resume", "Cancel"), paused.actions.orEmpty().map { it.title.toString() })
        } finally {
            DownloadNotifications.cancel(context, file)
            context.contentResolver.delete(android.net.Uri.parse(file), null, null)
        }
    }
}
