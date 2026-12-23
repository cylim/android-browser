package app.jrny.browser.download

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InputStream

/** Files a page offers are written into the Downloads folder; one stopped halfway is gone, and one that fails can go on. */
@RunWith(AndroidJUnit4::class)
class SystemDownloaderTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val downloader = SystemDownloader(context)

    private fun awaitStatus(file: String, done: (DownloadStatus) -> Boolean): DownloadStatus {
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            val status = downloader.savedStatus(file)
            if (done(status) || System.currentTimeMillis() > deadline) return status
            Thread.sleep(50)
        }
    }

    @Test
    fun aFileIsWrittenOutAndThenDone() {
        val content = "hello from a page".toByteArray()
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", content.size.toLong(), content.inputStream(), notice = FileNotice.NAMED)!!
        try {
            assertEquals(DownloadStatus.Done(content.size.toLong()), awaitStatus(file) { it is DownloadStatus.Done })
            val written = context.contentResolver.openInputStream(file.toUri())!!.use { it.readBytes() }
            assertTrue(written.contentEquals(content))
        } finally {
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    @Test
    fun aFileStoppedHalfwayIsGone() {
        // A body that never ends, as a large file still on its way.
        val endless = object : InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                Thread.sleep(5)
                b.fill('x'.code.toByte(), off, off + len)
                return len
            }
        }
        val file = downloader.receive("jrny-test-${System.nanoTime()}.bin", "application/octet-stream", 1L shl 40, endless, notice = FileNotice.NAMED)!!
        assertTrue(awaitStatus(file) { it is DownloadStatus.Running } is DownloadStatus.Running)
        downloader.cancelSaved(file)
        assertEquals(DownloadStatus.Gone, awaitStatus(file) { it == DownloadStatus.Gone })
    }

    /** A body that gives [bytes], then breaks, as a connection that drops. */
    private fun dropsAfter(bytes: ByteArray) = object : InputStream() {
        private var at = 0
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= bytes.size) throw java.io.IOException("connection dropped")
            val n = minOf(len, bytes.size - at)
            bytes.copyInto(b, off, at, at + n)
            at += n
            return n
        }
    }

    @Test
    fun aFileThatFailsStaysFailedAfterARestartAndGoesOnWhereItStopped() {
        val start = "first half, ".toByteArray()
        val rest = "second half".toByteArray()
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", (start.size + rest.size).toLong(), dropsAfter(start), notice = FileNotice.NAMED)!!
        try {
            assertEquals(DownloadStatus.Failed, awaitStatus(file) { it == DownloadStatus.Failed })
            // As after Android ended the app: a new downloader knows only what is on disk.
            assertEquals(DownloadStatus.Failed, SystemDownloader(context).savedStatus(file))
            assertEquals(start.size.toLong(), downloader.written(file))

            downloader.resume(file, "x.txt", "text/plain", (start.size + rest.size).toLong(), rest.inputStream(), append = true, notice = FileNotice.NAMED)
            assertEquals(DownloadStatus.Done((start.size + rest.size).toLong()), awaitStatus(file) { it is DownloadStatus.Done })
            val written = context.contentResolver.openInputStream(file.toUri())!!.use { it.readBytes() }
            assertEquals("first half, second half", written.decodeToString())
        } finally {
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    @Test
    fun aPrivateTabsFileThatFailsIsDeletedSinceNothingListsIt() {
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", -1, dropsAfter("secret".toByteArray()), FileNotice(private = true, locked = false))!!
        try {
            assertEquals(DownloadStatus.Gone, awaitStatus(file) { it == DownloadStatus.Gone })
        } finally {
            runCatching { context.contentResolver.delete(file.toUri(), null, null) }
        }
    }

    @Test
    fun aRetryThatGetsTheWholeFileAgainWritesItInPlaceOfWhatWasThere() {
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", -1, dropsAfter("old part".toByteArray()), notice = FileNotice.NAMED)!!
        try {
            assertEquals(DownloadStatus.Failed, awaitStatus(file) { it == DownloadStatus.Failed })
            downloader.resume(file, "x.txt", "text/plain", -1, "whole".byteInputStream(), append = false, notice = FileNotice.NAMED)
            awaitStatus(file) { it is DownloadStatus.Done }
            assertEquals("whole", context.contentResolver.openInputStream(file.toUri())!!.use { it.readBytes() }.decodeToString())
        } finally {
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    @Test
    fun anUnknownDownloadIsGone() {
        assertEquals(mapOf(987_654_321L to DownloadStatus.Gone), downloader.statuses(listOf(987_654_321L)))
        assertEquals(emptyMap<Long, DownloadStatus>(), downloader.statuses(emptyList()))
    }
}
