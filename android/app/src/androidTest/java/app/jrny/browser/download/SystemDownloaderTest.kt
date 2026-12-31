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

    /** A file larger than the room left isn't started, so no partial file takes that room. */
    @Test
    fun aFileLargerThanTheRoomLeftIsNotStarted() {
        val name = "jrny-test-${System.nanoTime()}.iso"
        var closed = false
        val body = object : InputStream() {
            override fun read(): Int = 'x'.code
            override fun close() { closed = true }
        }
        assertEquals(null, downloader.receive(name, "application/octet-stream", 1L shl 50, body, notice = FileNotice.NAMED))
        assertTrue("the body is closed", closed)
        // Pending files too, which a plain query leaves out.
        @Suppress("DEPRECATION")
        val downloads = android.provider.MediaStore.setIncludePending(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI)
        val files = context.contentResolver.query(
            downloads, arrayOf(android.provider.MediaStore.Downloads._ID),
            "${android.provider.MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(name), null,
        )!!.use { it.count }
        assertEquals(0, files)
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
        val file = downloader.receive("jrny-test-${System.nanoTime()}.bin", "application/octet-stream", -1L, endless, notice = FileNotice.NAMED)!!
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
            assertEquals(Failure.Network, (awaitStatus(file) { it is DownloadStatus.Failed }).failure)
            // As after Android ended the app: a new downloader knows only what is on disk.
            assertEquals(Failure.Network, (SystemDownloader(context).savedStatus(file)).failure)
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
            assertEquals(Failure.Network, (awaitStatus(file) { it is DownloadStatus.Failed }).failure)
            downloader.resume(file, "x.txt", "text/plain", -1, "whole".byteInputStream(), append = false, notice = FileNotice.NAMED)
            awaitStatus(file) { it is DownloadStatus.Done }
            assertEquals("whole", context.contentResolver.openInputStream(file.toUri())!!.use { it.readBytes() }.decodeToString())
        } finally {
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    /** A body that gives [first], then waits until it is closed, as a connection that stalls. */
    private class Stalls(private val first: ByteArray) : InputStream() {
        private val closed = java.util.concurrent.CountDownLatch(1)
        private var sent = false
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!sent) {
                sent = true
                first.copyInto(b, off)
                return first.size
            }
            closed.await()
            throw java.io.IOException("closed")
        }
        override fun close() = closed.countDown()
    }

    @Test
    fun stoppingADownloadWhoseConnectionStalledEndsItAtOnce() {
        val file = downloader.receive("jrny-test-${System.nanoTime()}.bin", "application/octet-stream", 1_000, Stalls("part".toByteArray()), notice = FileNotice.NAMED)!!
        awaitWritten(file, 4)
        downloader.cancelSaved(file)
        assertEquals(DownloadStatus.Gone, awaitStatus(file) { it == DownloadStatus.Gone })
        assertTrue(!SystemDownloader.writing.containsKey(file))
    }

    private fun awaitWritten(file: String, bytes: Long) {
        val deadline = System.currentTimeMillis() + 10_000
        while ((SystemDownloader.writing[file]?.written ?: 0) < bytes) {
            check(System.currentTimeMillis() < deadline) { "never wrote $bytes bytes" }
            Thread.sleep(20)
        }
    }

    @Test
    fun aPausedDownloadKeepsWhatItGotAndGoesOnFromThere() {
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", 9, Stalls("part".toByteArray()), notice = FileNotice.NAMED)!!
        try {
            awaitWritten(file, 4)
            downloader.pauseSaved(file)
            // The status says how much it holds, which its row shows.
            assertEquals(DownloadStatus.Failed(Failure.Paused, written = 4, size = 9), awaitStatus(file) { it is DownloadStatus.Failed })
            assertEquals(4L, downloader.written(file))
            // So does a new downloader, as after the app's process ended.
            assertEquals(DownloadStatus.Failed(Failure.Paused, written = 4, size = 9), SystemDownloader(context).savedStatus(file))
            downloader.resume(file, "x.txt", "text/plain", 9, " rest".byteInputStream(), append = true, notice = FileNotice.NAMED)
            assertEquals(DownloadStatus.Done(9), awaitStatus(file) { it is DownloadStatus.Done })
            assertEquals("part rest", context.contentResolver.openInputStream(file.toUri())!!.use { it.readBytes() }.decodeToString())
        } finally {
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    @Test
    fun aBodyThatEndsBeforeItsSizeIsAFailureNotAFinishedFile() {
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", 10, "short".byteInputStream(), notice = FileNotice.NAMED)!!
        try {
            assertEquals(Failure.Network, (awaitStatus(file) { it !is DownloadStatus.Running }).failure)
            // Its size unknown, the same body is the whole file.
            val whole = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", -1, "short".byteInputStream(), notice = FileNotice.NAMED)!!
            assertEquals(DownloadStatus.Done(5), awaitStatus(whole) { it !is DownloadStatus.Running })
            context.contentResolver.delete(whole.toUri(), null, null)
        } finally {
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    @Test
    fun aFullStorageIsToldApartFromABrokenConnection() {
        val full = java.io.IOException(android.system.ErrnoException("write", android.system.OsConstants.ENOSPC))
        assertEquals(Failure.NoSpace, SystemDownloader.failureOf(full))
        assertEquals(Failure.Unknown, SystemDownloader.failureOf(java.io.IOException(android.system.ErrnoException("write", android.system.OsConstants.EIO))))
        assertEquals(Failure.Unknown, SystemDownloader.failureOf(IllegalStateException()))
    }

    /**
     * The device's storage fills while a file downloads: the file is told apart from a broken
     * connection in its row and its notification. The test fills the storage itself, all but a
     * few megabytes, with a file of its own, and frees it again at the end.
     */
    @Test
    fun aDownloadThatFillsTheStorageSaysSo() {
        val filler = java.io.File(context.filesDir, "jrny-test-filler")
        val volume = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path)
        val endless = object : InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int = len.also { b.fill('x'.code.toByte(), off, off + len) }
        }
        var file: String? = null
        try {
            java.io.FileOutputStream(filler).use { android.system.Os.posix_fallocate(it.fd, 0, volume.availableBytes - LEFT_FREE) }
            assertTrue("the storage didn't fill: ${volume.availableBytes} bytes free", android.os.StatFs(filler.path).availableBytes < 2 * LEFT_FREE)
            file = downloader.receive("jrny-test-${System.nanoTime()}.bin", "application/octet-stream", -1, endless, notice = FileNotice.NAMED)!!
            val deadline = System.currentTimeMillis() + 60_000
            var status = downloader.savedStatus(file)
            while (status !is DownloadStatus.Failed && System.currentTimeMillis() < deadline) {
                Thread.sleep(100)
                status = downloader.savedStatus(file)
            }
            assertEquals(Failure.NoSpace, (status).failure)
            val manager = context.getSystemService(android.app.NotificationManager::class.java)
            val said = manager.activeNotifications.mapNotNull { it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() }
            assertTrue(said.toString(), said.any { it.endsWith("didn't download: the device's storage is full") })
        } finally {
            filler.delete()
            file?.let { runCatching { context.contentResolver.delete(it.toUri(), null, null) } }
        }
    }

    @Test
    fun aFinishedFileCanBeDeleted() {
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", 2, "hi".byteInputStream(), notice = FileNotice.NAMED)!!
        awaitStatus(file) { it is DownloadStatus.Done }
        assertTrue(downloader.deleteSaved(file))
        assertEquals(DownloadStatus.Gone, downloader.savedStatus(file))
    }

    /**
     * Two files of one name written at once get two names, as Android gives a finished file
     * whose name is taken, so their rows and notifications tell them apart (SPEC, "Downloads").
     */
    @Test
    fun twoFilesOfOneNameBeingWrittenGetTwoNames() {
        val name = "jrny-test-${System.nanoTime()}.bin"
        val first = downloader.receive(name, "application/octet-stream", 1_000, Stalls("a".toByteArray()), notice = FileNotice.NAMED)!!
        val second = downloader.receive(name, "application/octet-stream", 1_000, Stalls("b".toByteArray()), notice = FileNotice.NAMED)!!
        try {
            assertEquals(name, downloader.savedName(first))
            assertEquals(name.replace(".bin", " (1).bin"), downloader.savedName(second))
            // What the notification names is the file's own name.
            assertEquals(name.replace(".bin", " (1).bin"), SystemDownloader.writing[second]?.fileName)
        } finally {
            downloader.cancelSaved(first)
            downloader.cancelSaved(second)
        }
    }

    @Test
    fun anUnknownDownloadIsGone() {
        assertEquals(mapOf(987_654_321L to DownloadStatus.Gone), downloader.statuses(listOf(987_654_321L)))
        assertEquals(emptyMap<Long, DownloadStatus>(), downloader.statuses(emptyList()))
    }

    private companion object {
        /** What the full-storage test leaves free of the storage. */
        const val LEFT_FREE = 16L * 1024 * 1024
    }
}
