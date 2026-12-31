package app.jrny.browser

import app.jrny.browser.download.Download
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.download.Downloader
import app.jrny.browser.download.FileNotice

/** A [Downloader] that keeps files in memory and records what it was asked. */
class FakeDownloader : Downloader {
    /** A file a page offered, as it arrived: its name, type, the size the site gave, and its bytes. */
    class Received(val address: String, val fileName: String, val mimeType: String, val size: Long, val bytes: ByteArray)

    val received = java.util.Collections.synchronizedList(mutableListOf<Received>())
    val cancelled = java.util.Collections.synchronizedList(mutableListOf<String>())
    val opened = java.util.Collections.synchronizedList(mutableListOf<Download>())

    /** Where a file stands, when a test wants other than [DownloadStatus.Done]. */
    val status = java.util.concurrent.ConcurrentHashMap<String, DownloadStatus>()
    var canOpen = true

    /** Whether the device has room for any file. Without it, none is received. */
    var room = true

    override fun hasRoom(size: Long): Boolean = room

    private val next = java.util.concurrent.atomic.AtomicLong(1)

    /** What each received file's notifications may say, by its address. */
    val notice = java.util.concurrent.ConcurrentHashMap<String, FileNotice>()

    override fun receive(fileName: String, mimeType: String, size: Long, body: java.io.InputStream, notice: FileNotice): String? {
        if (!room) return null
        val address = "content://test/received/${next.getAndIncrement()}/$fileName"
        val bytes = body.use { it.readBytes() }
        received += Received(address, fileName, mimeType, size, bytes)
        this.notice[address] = notice
        return address
    }

    /** Files written again by a retry: the address, whether after what they held, and the bytes. */
    val resumed = java.util.Collections.synchronizedList(mutableListOf<Triple<String, Boolean, ByteArray>>())

    /** How many bytes each file holds, when a test wants a file part-written. */
    val partial = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** What a file written again reports at once, when a test wants it still running; null for done. */
    var resumedStatus: DownloadStatus? = null

    override fun resume(fileUri: String, fileName: String, mimeType: String, size: Long, body: java.io.InputStream, append: Boolean, notice: FileNotice) {
        val bytes = body.use { it.readBytes() }
        resumedStatus?.let { status[fileUri] = it } ?: status.remove(fileUri)
        resumed += Triple(fileUri, append, bytes)
    }

    override fun written(fileUri: String): Long = partial[fileUri] ?: 0

    /** The name a received file has, numbered as Android numbers a second file of one name. */
    override fun savedName(fileUri: String): String? = synchronized(received) {
        val at = received.indexOfFirst { it.address == fileUri }.takeIf { it >= 0 } ?: return null
        val name = received[at].fileName
        val earlier = received.take(at).count { it.fileName == name }
        if (earlier == 0) name else name.substringBeforeLast('.') + " ($earlier)." + name.substringAfterLast('.')
    }

    /** Downloads of Android's download service: none here. */
    override fun statuses(ids: List<Long>): Map<Long, DownloadStatus> = ids.associateWith { DownloadStatus.Gone }

    override fun cancel(downloadId: Long) {}

    override fun open(download: Download): Boolean {
        opened += download
        return canOpen
    }

    /** Files saved whole ("Save image"), by their address. */
    val saved = java.util.concurrent.ConcurrentHashMap<String, Pair<String, ByteArray>>()

    override fun save(fileName: String, mimeType: String, file: java.io.File): String {
        val address = "content://test/saved/${next.getAndIncrement()}/$fileName"
        saved[address] = mimeType to file.readBytes()
        return address
    }

    override fun savedStatus(fileUri: String): DownloadStatus {
        status[fileUri]?.let { return it }
        saved[fileUri]?.let { return DownloadStatus.Done(it.second.size.toLong()) }
        return received.firstOrNull { it.address == fileUri }?.let { DownloadStatus.Done(it.bytes.size.toLong()) } ?: DownloadStatus.Gone
    }

    /** Files paused, by their address. */
    val paused = java.util.Collections.synchronizedList(mutableListOf<String>())

    override fun pauseSaved(fileUri: String) {
        paused += fileUri
        status[fileUri] = DownloadStatus.Failed(app.jrny.browser.download.Failure.Paused)
    }

    /** Files deleted, by their address. With [canDelete] false, none can be. */
    val deleted = java.util.Collections.synchronizedList(mutableListOf<String>())
    var canDelete = true

    override fun deleteSaved(fileUri: String): Boolean {
        if (!canDelete) return false
        deleted += fileUri
        status[fileUri] = DownloadStatus.Gone
        return true
    }

    override fun cancelSaved(fileUri: String) {
        cancelled += fileUri
        status.remove(fileUri)
    }
}
