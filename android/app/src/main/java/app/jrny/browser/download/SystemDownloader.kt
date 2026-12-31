package app.jrny.browser.download

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.net.toUri
import java.io.IOException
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

    /**
     * Why each file that failed or was paused stopped, by its address, so its row still says
     * "Not enough storage" or "Connection lost" after Android ends the app, and a file whose
     * connection broke still goes on by itself once the device is online. A Private Tab's failed
     * file is deleted, so it is never here; the address names no Profile and no page.
     */
    private val failures get() = context.getSharedPreferences(FAILURES, Context.MODE_PRIVATE)

    // Each entry is the reason's name, then ":" and the whole file's size when the site gave it.
    private fun failureOf(fileUri: String): Failure =
        failures.getString(fileUri, null)?.substringBefore(':')?.let { name -> Failure.entries.firstOrNull { it.name == name } } ?: Failure.Unknown

    private fun sizeOf(fileUri: String): Long = failures.getString(fileUri, null)?.substringAfter(':', "")?.toLongOrNull() ?: 0

    private fun forgetFailure(fileUri: String) {
        DownloadWaits.forget(context, fileUri)
        failures.edit().remove(fileUri).apply()
    }

    override fun receive(fileName: String, mimeType: String, size: Long, body: InputStream, notice: FileNotice): String? {
        // A file larger than the room left isn't started: it would fail at the end of that room
        // and keep it all, pending, from the camera and every other app until it is removed.
        val file = if (!hasRoom(size)) null else newPendingFile(fileName, mimeType)
        if (file == null) {
            runCatching { body.close() }
            return null
        }
        write(file, Writing(savedName(file.toString()) ?: fileName, mimeType, size, notice, body = body), append = false)
        return file.toString()
    }

    override fun hasRoom(size: Long): Boolean = size <= 0 || size <= room()

    override fun resume(fileUri: String, fileName: String, mimeType: String, size: Long, body: InputStream, append: Boolean, notice: FileNotice) {
        write(fileUri.toUri(), Writing(fileName, mimeType, size, notice, written = if (append) written(fileUri) else 0, body = body), append)
    }

    override fun written(fileUri: String): Long =
        runCatching { context.contentResolver.openFileDescriptor(fileUri.toUri(), "r")?.use { it.statSize } }.getOrNull() ?: 0

    /**
     * Writes the body of [progress] into [file], after what it holds when [append], and shows it
     * to other apps once it is whole. A body that ends before the size the site gave is a failure:
     * a connection cut short must not leave a broken file that looks finished.
     */
    private fun write(file: Uri, progress: Writing, append: Boolean) {
        val address = file.toString()
        // Written before it stops waiting, so nothing lets the process go between the two.
        writing[address] = progress
        forgetFailure(address)
        // What was said of it when it failed or paused no longer holds.
        DownloadNotifications.cancel(context, address)
        DownloadGuard.start(context)
        writer.execute {
            val resolver = context.contentResolver
            var ended: DownloadStatus = DownloadStatus.Failed()
            try {
                // The response is closed however this ends, even if the file can't be opened.
                ended = try {
                    progress.body.use { input ->
                        resolver.openOutputStream(file, if (append) "wa" else "wt")?.use { out ->
                            val buffer = ByteArray(BUFFER)
                            while (progress.stop == null) {
                                val read = try {
                                    input.read(buffer)
                                } catch (e: IOException) {
                                    throw ReadFailed(e)
                                }
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                progress.written += read
                            }
                        } ?: throw IOException("No file to write")
                    }
                    when {
                        progress.stop != null -> DownloadStatus.Failed(Failure.Paused)
                        progress.size > 0 && progress.written < progress.size -> DownloadStatus.Failed(Failure.Network)
                        runCatching { finish(file) }.isSuccess -> {
                            // A finished file takes a number when another app's file has its name.
                            savedName(address)?.let { progress.fileName = it }
                            DownloadStatus.Done(progress.written)
                        }
                        else -> DownloadStatus.Failed()
                    }
                } catch (e: Exception) {
                    // Stopping closes the body, so a read waiting on the network ends with an error.
                    DownloadStatus.Failed(if (progress.stop != null) Failure.Paused else failureOf(e))
                }
                // A stopped download goes, and so does a Private Tab's that failed, which nothing
                // lists. Any other failed or paused one keeps what it got, for a retry.
                if (progress.cancelled || (ended is DownloadStatus.Failed && progress.notice.private)) {
                    runCatching { resolver.delete(file, null, null) }
                } else if (ended is DownloadStatus.Failed) {
                    failures.edit().putString(address, if (progress.size > 0) "${ended.why.name}:${progress.size}" else ended.why.name).apply()
                }
            } finally {
                // A listed file from the web that the connection broke goes on once it is back, while
                // its Profile's lock was open. It waits before it leaves the files written, so the
                // process is held throughout.
                if (ended.failure == Failure.Network && progress.notice.named && progress.notice.resumable && !progress.notice.locked) {
                    DownloadWaits.wait(context, address)
                }
                writing.remove(address)
                // A paused file's notification says so and offers Resume, when its row could.
                val told = progress.stop == null || (progress.stop == Stop.Paused && progress.notice.named && progress.notice.resumable)
                if (told) DownloadNotifications.ended(context, address, progress, ended)
            }
        }
    }

    override fun cancelSaved(fileUri: String) {
        forgetFailure(fileUri)
        val progress = writing[fileUri]
        if (progress != null) {
            progress.stopWith(Stop.Cancelled)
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

    override fun pauseSaved(fileUri: String) {
        writing[fileUri]?.stopWith(Stop.Paused)
    }

    override fun deleteSaved(fileUri: String): Boolean {
        if (writing.containsKey(fileUri)) return false
        // Okapi made the file, so it may delete it without asking. One already gone is deleted too.
        val deleted = runCatching { context.contentResolver.delete(fileUri.toUri(), null, null) }.isSuccess
        if (deleted) DownloadNotifications.cancel(context, fileUri)
        return deleted && savedStatus(fileUri) == DownloadStatus.Gone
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
                    DownloadManager.STATUS_FAILED -> DownloadStatus.Failed()
                    else -> DownloadStatus.Running(done, size.coerceAtLeast(0))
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

    override fun savedName(fileUri: String): String? = runCatching {
        context.contentResolver.query(fileUri.toUri(), arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { rows ->
            if (rows.moveToFirst()) rows.getString(0) else null
        }
    }.getOrNull()

    /** The bytes Android can give the shared storage Downloads is on, counting the caches it would clear. */
    private fun room(): Long = runCatching {
        context.getSystemService(android.os.storage.StorageManager::class.java).getAllocatableBytes(android.os.storage.StorageManager.UUID_DEFAULT)
    }.getOrDefault(Long.MAX_VALUE)

    /**
     * A new file in Downloads, marked pending so no other app sees it until [finish], or null.
     * It gets a name none of Okapi's other files there has, finished or not ([freeName]).
     */
    private fun newPendingFile(fileName: String, mimeType: String): Uri? = synchronized(naming) {
        val details = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, freeName(fileName))
            if (mimeType.isNotBlank()) put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        runCatching { context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details) }.getOrNull()
    }

    /**
     * [fileName], or the first of "name (1).ext", "name (2).ext" and so on that none of Okapi's
     * files in Downloads has, as Android numbers a clash. MediaStore numbers one only when a file
     * is finished, so two files being written would share a name in the list and the shade.
     * Other apps' files aren't visible here: [finish] may still number a file, and [savedName]
     * tells.
     */
    private fun freeName(fileName: String): String {
        val taken = ownNames()
        if (fileName.lowercase() !in taken) return fileName
        val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
        val (stem, extension) = fileName.substring(0, dot) to fileName.substring(dot)
        return generateSequence(1) { it + 1 }.map { "$stem ($it)$extension" }.first { it.lowercase() !in taken }
    }

    /** The names, in lower case, of Okapi's own files in Downloads, those being written included. */
    private fun ownNames(): Set<String> {
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val where = arrayOf(Environment.DIRECTORY_DOWNLOADS + "/")
        val columns = arrayOf(MediaStore.Downloads.DISPLAY_NAME)
        val rows = runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                val args = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, where)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, columns, args, null)
            } else {
                @Suppress("DEPRECATION")
                context.contentResolver.query(MediaStore.setIncludePending(MediaStore.Downloads.EXTERNAL_CONTENT_URI), columns, selection, where, null)
            }
        }.getOrNull()
        return rows?.use { generateSequence { if (it.moveToNext()) it.getString(0)?.lowercase() else null }.toSet() }.orEmpty()
    }

    /** Shows [file], now written in full, to other apps. */
    private fun finish(file: Uri) {
        context.contentResolver.update(file, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    }

    override fun savedStatus(fileUri: String): DownloadStatus {
        writing[fileUri]?.let { progress ->
            return DownloadStatus.Running(progress.written, progress.size.coerceAtLeast(0))
        }
        val columns = arrayOf(MediaStore.Downloads.SIZE, MediaStore.Downloads.IS_PENDING)
        return runCatching {
            context.contentResolver.query(fileUri.toUri(), columns, null, null, null)?.use { rows ->
                when {
                    !rows.moveToFirst() -> null
                    // It failed, or the app's process ended while it was written, which no one knows the reason of.
                    rows.getInt(1) == 1 -> DownloadStatus.Failed(failureOf(fileUri), written(fileUri), sizeOf(fileUri))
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

    /**
     * How far a file being written has got, and what its notification may say of it. [body] is
     * what it is written from, which [stopWith] closes.
     */
    class Writing(
        fileName: String,
        val mimeType: String,
        val size: Long,
        val notice: FileNotice,
        written: Long = 0,
        val body: InputStream = ByteArray(0).inputStream(),
    ) {
        @Volatile var written = written

        /** The name the file has in Downloads, which finishing it can number. */
        @Volatile var fileName = fileName

        /** Why the person stopped it, or null while it goes on. */
        @Volatile var stop: Stop? = null
            private set

        val cancelled: Boolean get() = stop == Stop.Cancelled

        /**
         * Stops the writing. The body is closed at once, so a read that waits on a stalled
         * connection ends now. GeckoView's own wait would last up to its 30 s read timeout.
         */
        fun stopWith(why: Stop) {
            stop = why
            runCatching { body.close() }
        }
    }

    /** What the person stopped a download for: to drop it, or to go on later with a retry. */
    enum class Stop { Cancelled, Paused }

    /** A read from the body that failed: the connection, not the device. */
    private class ReadFailed(cause: IOException) : IOException(cause)

    companion object {
        private const val BUFFER = 64 * 1024

        /** The preferences file of [failures]. */
        private const val FAILURES = "download_failures"

        /** Every file being written in this process, by its address. One app has one Downloads folder. */
        val writing = ConcurrentHashMap<String, Writing>()

        /** Why writing a file failed: the device's storage was full, the connection broke, or something else. */
        internal fun failureOf(error: Throwable): Failure {
            generateSequence(error) { it.cause }.forEach { cause ->
                if (cause is ErrnoException && cause.errno == OsConstants.ENOSPC) return Failure.NoSpace
            }
            return if (error is ReadFailed) Failure.Network else Failure.Unknown
        }

        private val writer = Executors.newCachedThreadPool()

        /** Held while a new file's name is chosen and the file made, so two files can't take one name. */
        private val naming = Any()
    }
}
