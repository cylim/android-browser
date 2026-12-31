package app.jrny.browser.download

import android.webkit.URLUtil
import app.jrny.browser.address.WebAddress
import app.jrny.browser.data.DownloadDao
import app.jrny.browser.data.DownloadEntity
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.mozilla.geckoview.WebResponse

/** Where an offered file's bytes come from, once the person agrees. */
sealed interface DownloadSource {
    /**
     * The response GeckoView already started for it, with the page's cookies. Its [body] isn't read
     * until the person agrees, and is closed if they decline. Null when there is nothing to read.
     */
    class Response(val body: java.io.InputStream?) : DownloadSource {
        fun discard() {
            runCatching { body?.close() }
        }
    }

    /** Fetched from the page, as the page would fetch it: "Save image" (SPEC, "Link and image menu"). */
    data object FromPage : DownloadSource
}

/** A file a page offers for download, before the person has agreed to it. */
data class DownloadRequest(
    val url: String,
    val fileName: String,
    val mimeType: String,
    /** The size in bytes, or -1 when the site didn't say. */
    val size: Long,
    /** The web page that offered it, for the list when the file's own address isn't a web one. */
    val page: String? = null,
    val source: DownloadSource = DownloadSource.Response(null),
    /** The site's strong ETag for the file, else its Last-Modified: what a retry asks to go on from. */
    val validator: String? = null,
) {
    /** True when the file can be saved at all. */
    val supported: Boolean get() = source !is DownloadSource.Response || source.body != null

    /**
     * True for a file the engine fetched as the page offered it, which Okapi saves in the
     * background, with its progress on the list. One fetched from the page ("Save image") is saved
     * first, and only then does Okapi say so.
     */
    val savedInBackground: Boolean get() = source is DownloadSource.Response

    /** The address the list shows: the file's own web address, else the page's. */
    val listedAddress: String get() = url.takeIf(WebAddress::isWebAddress) ?: page.orEmpty()

    companion object {
        /**
         * The offer for the file GeckoView's [response] brings, named as its headers say. [page] is
         * the web page the link to it was on, if any.
         */
        fun of(response: WebResponse, page: String?): DownloadRequest {
            fun header(name: String) = response.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
            val disposition = header("Content-Disposition")
            val mimeType = header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            // An encoded body's Content-Length counts the encoded bytes, not those written.
            val encoded = header("Content-Encoding")?.trim()?.let { it.isNotEmpty() && !it.equals("identity", ignoreCase = true) } == true
            val size = header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { !encoded } ?: -1
            val suggested = suggestedFileName(disposition)
                ?: URLUtil.guessFileName(response.uri, disposition, mimeType.ifBlank { null })
            val validator = header("ETag")?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("W/") } ?: header("Last-Modified")?.trim()
            return DownloadRequest(response.uri, fileName(suggested, mimeType), mimeType, size, page, DownloadSource.Response(response.body), validator)
        }

        private const val MAX_NAME_LENGTH = 120
        private val LEADING_DOTS = Regex("^[._]*\\.[._]*")

        // Bidi controls reorder what the name shows, so "invoice\u202Efdp.html" reads as a PDF.
        // Joiners (U+200C, U+200D) stay: Persian and Indic names and emoji need them.
        private val BIDI_CONTROLS = Regex("[\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]")
        private val SPACES = Regex("[ \u00A0\u2000-\u200A\u202F\u205F\u3000]+")
        private val GENERIC_TYPES = setOf("", "application/octet-stream", "binary/octet-stream", "application/unknown")

        /**
         * The name to save a file of [mimeType] under, from the name a site suggests: [safeFileName],
         * with the extension of the file's real type added when the name's own extension says another
         * type, as Firefox does. The file opens as [mimeType], so `invoice.pdf` sent as HTML is saved
         * and shown as `invoice.pdf.html`. A generic type, or one Android has no extension for,
         * leaves the name as it is.
         */
        fun fileName(suggested: String, mimeType: String): String {
            val map = android.webkit.MimeTypeMap.getSingleton()
            return fileName(suggested, mimeType, map::getExtensionFromMimeType, map::getMimeTypeFromExtension)
        }

        /** [fileName], with Android's MIME map given as [extensionFor] and [typeFor]. */
        internal fun fileName(suggested: String, mimeType: String, extensionFor: (String) -> String?, typeFor: (String) -> String?): String {
            val safe = safeFileName(suggested)
            val type = mimeType.lowercase()
            if (type in GENERIC_TYPES) return safe
            val typeExtension = extensionFor(type) ?: return safe
            val extension = safe.substringAfterLast('.', "").lowercase()
            if (extension == typeExtension || typeFor(extension) == type) return safe
            return safeFileName("$safe.$typeExtension")
        }

        // RFC 6266: filename*=UTF-8''percent-encoded, filename="quoted" or filename=token.
        private val ENCODED_NAME = Regex("""filename\*\s*=\s*[^';]*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
        private val QUOTED_NAME = Regex("""filename\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
        private val PLAIN_NAME = Regex("""filename\s*=\s*([^;"]+)""", RegexOption.IGNORE_CASE)

        /**
         * The file name a site gave in its `Content-Disposition` header, or null when it gave
         * none. Android's own guess would swap the extension for one that fits the content type
         * (`notes.txt` becomes `notes.bin`), so the site's name is taken as it is.
         */
        fun suggestedFileName(contentDisposition: String?): String? {
            if (contentDisposition.isNullOrBlank()) return null
            val encoded = ENCODED_NAME.find(contentDisposition)?.groupValues?.get(1)?.trim()
            if (encoded != null) {
                val decoded = runCatching { java.net.URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8") }.getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }
            val name = QUOTED_NAME.find(contentDisposition)?.groupValues?.get(1)
                ?: PLAIN_NAME.find(contentDisposition)?.groupValues?.get(1)
            return name?.trim()?.takeIf { it.isNotEmpty() }
        }

        /**
         * A file name that is safe to save under, from the name a site suggests: no folders, no
         * characters a file system rejects, no leading dots (hidden files), and not too long. The
         * extension is kept when the name has to be cut. Nothing in it can hide its real extension: no
         * bidi controls and no runs of spaces (SPEC, "Downloads").
         */
        fun safeFileName(suggested: String): String {
            val cleaned = suggested
                .substringAfterLast('/').substringAfterLast('\\')
                .replace(BIDI_CONTROLS, "")
                .map { if (it.isISOControl() || it in "\"*:<>?|") '_' else it }
                .joinToString("")
                .replace(SPACES, " ")
                .trim()
                // Leading dots (hidden files), and the "_" GeckoView leaves where a "../" was.
                .replace(LEADING_DOTS, "").trim()
            if (cleaned.isEmpty()) return "download"
            if (cleaned.length <= MAX_NAME_LENGTH) return cleaned
            val extension = cleaned.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" }.orEmpty()
            return cleaned.take(MAX_NAME_LENGTH - extension.length) + extension
        }
    }
}

/**
 * A download in a Profile's list. [downloadId] names it for the [Downloader]. A file Okapi saved
 * itself, one the page made, has [fileUri] instead, its address in the Downloads folder.
 */
data class Download(
    val id: Long,
    val downloadId: Long,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val startedAt: Long,
    val fileUri: String? = null,
    /** True when [url] is the file's own web address, which a retry fetches again. */
    val webFile: Boolean = false,
    /** What a retry sends as If-Range, to go on where the file stopped. */
    val validator: String? = null,
)

/** Where a download stands. */
sealed interface DownloadStatus {
    /** Still downloading: [written] bytes of [size], which is 0 while it isn't known. */
    data class Running(val written: Long = 0, val size: Long = 0) : DownloadStatus {
        /** 0..1, or null while the size isn't known. */
        val fraction: Float? get() = if (size > 0) (written.toFloat() / size).coerceIn(0f, 1f) else null
    }
    data class Done(val bytes: Long) : DownloadStatus

    /**
     * Stopped before the end, keeping what it got for a retry, for [why] when that is known.
     * [written] is how many bytes it holds, which its row shows.
     */
    /** [size] is the whole file's, 0 when the site didn't say. */
    data class Failed(val why: Failure = Failure.Unknown, val written: Long = 0, val size: Long = 0) : DownloadStatus

    /** The download service no longer knows it: the file was removed outside the app. */
    data object Gone : DownloadStatus
}

/** Why a download stopped, or null for one that didn't. */
val DownloadStatus?.failure: Failure? get() = (this as? DownloadStatus.Failed)?.why

/**
 * Why a download stopped before the end. Only the process that wrote it knows: after a restart
 * every one is [Unknown].
 */
enum class Failure {
    Unknown,

    /** The connection broke or ended early. It may go on once the device is online again. */
    Network,

    /** The device's storage was full. */
    NoSpace,

    /** The person paused it. */
    Paused,
}

/**
 * Whose a file being written is, which decides what its notifications say and what becomes of it.
 * A [private] file, a Private Tab's, is never named and never listed, so one that fails is deleted:
 * nothing could retry it (SPEC, "Private Tabs"). A [locked] file, of a Profile with its lock on or
 * of a Private Tab while Private Tabs lock, is never named, and a tap on its finished notification
 * opens Okapi, which shows the file only after the unlock (SPEC, "Locks"). Any other file is named,
 * and a tap opens it. A [resumable] one, a listed file from the web, has "Pause" while it runs and
 * "Retry" once it fails, as its row has.
 */
data class FileNotice(val private: Boolean, val locked: Boolean, val resumable: Boolean = false) {
    val named: Boolean get() = !private && !locked

    companion object {
        val NAMED = FileNotice(private = false, locked = false)
    }
}

/**
 * What keeps the files, in the device's Downloads folder ([SystemDownloader]); tests use a fake.
 * Downloads that Android's download service started before Okapi used GeckoView still have a
 * [Download.downloadId] and are asked about with [statuses].
 */
interface Downloader {
    /**
     * Starts writing [body], a file of [size] bytes (or -1), into a new file named [fileName] in
     * the Downloads folder, and returns that file's address at once, or null when it can't be made.
     * The writing goes on in the background, and [savedStatus] tells how far it got. Its
     * notifications follow [notice].
     */
    fun receive(fileName: String, mimeType: String, size: Long, body: java.io.InputStream, notice: FileNotice): String?

    /** Whether the device has room for a file of [size] bytes. A size the site didn't give, -1, always counts as room. */
    fun hasRoom(size: Long): Boolean

    /**
     * Writes [body] into [fileUri], a file that failed, after what it holds when [append] and in
     * its place otherwise. [size] is the whole file's size, or -1. Its notifications follow [notice].
     */
    fun resume(fileUri: String, fileName: String, mimeType: String, size: Long, body: java.io.InputStream, append: Boolean, notice: FileNotice)

    /** How many bytes of the file at [fileUri] are written. */
    fun written(fileUri: String): Long

    /**
     * The name the file at [fileUri] has in the Downloads folder, which can differ from the one
     * asked for when another file had it, or null when that isn't known.
     */
    fun savedName(fileUri: String): String? = null

    /** Where each of [ids], downloads of Android's download service, stands. */
    fun statuses(ids: List<Long>): Map<Long, DownloadStatus>

    /** Opens the finished file in an app that can show it. False when none can, or it isn't there. */
    fun open(download: Download): Boolean

    /** Stops a running download of Android's download service and discards what it fetched. */
    fun cancel(downloadId: Long)

    /**
     * Stops writing the file at [fileUri], if it is still being written, and deletes it. A file
     * left unfinished, as when the app ended while writing it, is deleted too.
     */
    fun cancelSaved(fileUri: String)

    /** Stops writing the file at [fileUri] and keeps what it got, so a retry goes on from there. */
    fun pauseSaved(fileUri: String)

    /** Deletes the finished file at [fileUri]. False when it is still being written, or it stays. */
    fun deleteSaved(fileUri: String): Boolean

    /**
     * Saves [file] as a finished file named [fileName] in the Downloads folder. Returns the saved
     * file's address, or null when it couldn't be saved.
     */
    fun save(fileName: String, mimeType: String, file: java.io.File): String?

    /** Where the file at [fileUri] stands: still being written, done, failed, or gone. */
    fun savedStatus(fileUri: String): DownloadStatus
}

/** Each Profile's list of downloads (SPEC, "Browsing features"). */
class DownloadRepository(private val dao: DownloadDao, private val now: () -> Long = System::currentTimeMillis) {

    /** [profile]'s downloads, newest first. */
    fun downloads(profile: ProfileId): Flow<List<Download>> = dao.observe(profile.toLong()).map { rows -> rows.map { it.download() } }

    /** The listed download whose file is at [fileUri], with its Profile, or null. */
    suspend fun byFile(fileUri: String): Pair<ProfileId, Download>? = dao.byFile(fileUri)?.let { ProfileId(it.profileId.toString()) to it.download() }

    private fun DownloadEntity.download() = Download(id, downloadId, url, fileName, mimeType, startedAt, fileUri, webFile, validator)

    /**
     * Lists a file in [profile], saved or being saved at [fileUri]. Its address on the list is the
     * file's web address, or the page's when it has none: a `data:` address can be as long as the
     * file. Returns false when the Profile is gone.
     */
    suspend fun addSaved(profile: ProfileId, fileUri: String, request: DownloadRequest): Boolean = dao.add(
        DownloadEntity(
            profileId = profile.toLong(),
            downloadId = 0,
            url = request.listedAddress,
            fileName = request.fileName,
            mimeType = request.mimeType,
            startedAt = now(),
            fileUri = fileUri,
            webFile = WebAddress.isWebAddress(request.url),
            validator = request.validator,
        ),
    )

    /** Lists the file at [fileUri] under [fileName], the name it was saved under. */
    suspend fun rename(fileUri: String, fileName: String) = dao.rename(fileUri, fileName)

    /** Takes a download off its Profile's list. The file stays where it is. */
    suspend fun remove(download: Download) = dao.delete(download.id)

    private fun ProfileId.toLong(): Long = value.toLong()
}

/** An image's bytes and its MIME type, for "Copy image" and "Share image". */
class FetchedImage(val bytes: ByteArray, val mimeType: String) {
    companion object {
        /**
         * The image at [url] that the person held in [live]: decoded from a `data:` address, or
         * fetched from the page as the page would, with the cookies of the Tab's own store. Null
         * when it can't be had.
         */
        suspend fun fromPage(live: app.jrny.browser.tab.Tab, url: String): FetchedImage? {
            if (url.startsWith("data:", ignoreCase = true)) {
                return DataAddress.decode(url)?.takeIf { it.mimeType.startsWith("image/") }?.let { FetchedImage(it.bytes, it.mimeType) }
            }
            val file = live.fetchFromPage(url) ?: return null
            val type = file.mimeType.ifBlank { "image/png" }
            return if (type.startsWith("image/")) FetchedImage(file.bytes, type) else null
        }
    }
}
