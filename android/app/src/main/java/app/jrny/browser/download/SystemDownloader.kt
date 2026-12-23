package app.jrny.browser.download

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Saves files into the device's shared Downloads folder, through MediaStore, which needs no
 * storage permission for the app's own files.
 *
 * A file a page offers comes as GeckoView's response, fetched with the page's Profile, so the
 * file arrives as the page would get it. Okapi writes it out in the background ([receive]) while
 * the file is marked pending, so no other app sees half of it. [DownloadService] keeps the app's
 * process running meanwhile, with a notification of the progress. A file that fails, or that the
 * process leaves unfinished, stays pending with what it got: it is listed as failed until it is
 * retried ([resume]) or removed.
 *
 * Downloads Android's own download service made for earlier versions are still shown, opened
 * and removed through it.
 */
class SystemDownloader(private val context: Context) : Downloader {

    private val manager: DownloadManager get() = context.getSystemService(DownloadManager::class.java)

    override fun receive(fileName: String, mimeType: String, size: Long, body: InputStream, notice: FileNotice): String? {
        val file = newPendingFile(fileName, mimeType)
        if (file == null) {
            runCatching { body.close() }
            return null
        }
        write(file, Writing(fileName, mimeType, size, notice), body, append = false)
        return file.toString()
    }

    override fun resume(fileUri: String, fileName: String, mimeType: String, size: Long, body: InputStream, append: Boolean, notice: FileNotice) {
        write(fileUri.toUri(), Writing(fileName, mimeType, size, notice, written = if (append) written(fileUri) else 0), body, append)
    }

    override fun written(fileUri: String): Long =
        runCatching { context.contentResolver.openFileDescriptor(fileUri.toUri(), "r")?.use { it.statSize } }.getOrNull() ?: 0

    /** Writes [body] into [file], after what it holds when [append], and shows it to other apps once it is whole. */
    private fun write(file: Uri, progress: Writing, body: InputStream, append: Boolean) {
        val address = file.toString()
        writing[address] = progress
        DownloadService.start(context)
        writer.execute {
            val resolver = context.contentResolver
            var done = false
            try {
                // The response is closed however this ends, even if the file can't be opened.
                done = try {
                    body.use { input ->
                        resolver.openOutputStream(file, if (append) "wa" else "wt")?.use { out ->
                            val buffer = ByteArray(BUFFER)
                            while (!progress.cancelled) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                progress.written += read
                            }
                        } != null
                    } && !progress.cancelled && runCatching { finish(file) }.isSuccess
                } catch (_: Exception) {
                    false
                }
                // A stopped download goes, and so does a Private Tab's that failed, which nothing
                // lists. Any other failed one keeps what it got, for a retry.
                if (progress.cancelled || (!done && progress.notice.private)) runCatching { resolver.delete(file, null, null) }
            } finally {
                writing.remove(address)
                if (!progress.cancelled) DownloadNotifications.ended(context, address, progress, done)
            }
        }
    }

    override fun cancelSaved(fileUri: String) {
        val progress = writing[fileUri]
        if (progress != null) {
            progress.cancelled = true
            return
        }
        // Nothing writes it any more: a file the app left unfinished when it ended. Finished files stay.
        val columns = arrayOf(MediaStore.Downloads.IS_PENDING)
        val unfinished = runCatching {
            context.contentResolver.query(fileUri.toUri(), columns, null, null, null)?.use { it.moveToFirst() && it.getInt(0) == 1 }
        }.getOrNull() == true
        if (unfinished) runCatching { context.contentResolver.delete(fileUri.toUri(), null, null) }
        DownloadNotifications.cancel(context, fileUri)
    }

    override fun statuses(ids: List<Long>): Map<Long, DownloadStatus> {
        if (ids.isEmpty()) return emptyMap()
        val found = mutableMapOf<Long, DownloadStatus>()
        manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { rows ->
            val id = rows.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val status = rows.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val soFar = rows.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val total = rows.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (rows.moveToNext()) {
                val done = rows.getLong(soFar)
                val size = rows.getLong(total)
                found[rows.getLong(id)] = when (rows.getInt(status)) {
                    DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.Done(done)
                    DownloadManager.STATUS_FAILED -> DownloadStatus.Failed
                    else -> DownloadStatus.Running(if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else null)
                }
            }
        }
        return ids.associateWith { found[it] ?: DownloadStatus.Gone }
    }

    override fun save(fileName: String, mimeType: String, file: java.io.File): String? {
        val resolver = context.contentResolver
        val saved = newPendingFile(fileName, mimeType) ?: return null
        return try {
            resolver.openOutputStream(saved)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("No stream")
            finish(saved)
            saved.toString()
        } catch (_: Exception) {
            resolver.delete(saved, null, null)
            null
        }
    }

    /** A new file in Downloads, marked pending so no other app sees it until [finish], or null. */
    private fun newPendingFile(fileName: String, mimeType: String): Uri? {
        val details = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            if (mimeType.isNotBlank()) put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return runCatching { context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details) }.getOrNull()
    }

    /** Shows [file], now written in full, to other apps. */
    private fun finish(file: Uri) {
        context.contentResolver.update(file, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    }

    override fun savedStatus(fileUri: String): DownloadStatus {
        writing[fileUri]?.let { progress ->
            return DownloadStatus.Running(if (progress.size > 0) (progress.written.toFloat() / progress.size).coerceIn(0f, 1f) else null)
        }
        val columns = arrayOf(MediaStore.Downloads.SIZE, MediaStore.Downloads.IS_PENDING)
        return runCatching {
            context.contentResolver.query(fileUri.toUri(), columns, null, null, null)?.use { rows ->
                when {
                    !rows.moveToFirst() -> null
                    // It failed, or the app's process ended while it was written.
                    rows.getInt(1) == 1 -> DownloadStatus.Failed
                    else -> DownloadStatus.Done(rows.getLong(0))
                }
            }
        }.getOrNull() ?: DownloadStatus.Gone
    }

    override fun open(download: Download): Boolean {
        val saved = download.fileUri
        val file = saved?.toUri() ?: manager.getUriForDownloadedFile(download.downloadId) ?: return false
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(file, download.mimeType.ifBlank { if (saved != null) context.contentResolver.getType(file) else manager.getMimeTypeForDownloadedFile(download.downloadId) })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(view)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    override fun cancel(downloadId: Long) {
        manager.remove(downloadId)
    }

    /** How far a file being written has got, and what its notification may say of it. */
    class Writing(val fileName: String, val mimeType: String, val size: Long, val notice: FileNotice, written: Long = 0) {
        @Volatile var written = written
        @Volatile var cancelled = false
    }

    companion object {
        private const val BUFFER = 64 * 1024

        /** Every file being written in this process, by its address. One app has one Downloads folder. */
        val writing = ConcurrentHashMap<String, Writing>()

        private val writer = Executors.newCachedThreadPool()
    }
}
