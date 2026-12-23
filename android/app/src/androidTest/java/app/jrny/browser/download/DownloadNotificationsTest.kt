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
        DownloadNotifications.ended(context, address, SystemDownloader.Writing("salary-review.pdf", "application/pdf", 3, notice), done = true)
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
}
