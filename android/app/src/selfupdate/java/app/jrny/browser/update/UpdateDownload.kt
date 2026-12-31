package app.jrny.browser.update

import app.jrny.browser.engine.ReleaseAsset
import app.jrny.browser.engine.ReleaseList
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** One answer to a request, as the engine gives it: status, headers and a body to read. */
class Fetched(val status: Int, val headers: Map<String, String>, val body: InputStream?) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** How a download ended. */
sealed interface Downloaded {
    /** [bytes] bytes came, whose SHA-256 is [sha256] in lowercase hex. */
    data class Done(val bytes: Long, val sha256: String) : Downloaded

    data class Failed(val why: DownloadFailure) : Downloaded
}

enum class DownloadFailure {
    /** The connection dropped, timed out, or the server answered with an error. */
    Network,

    /** The device ran out of room while writing. */
    NoRoom,

    /** An address that isn't https, or a redirect to a host other than GitHub's own. */
    WrongHost,

    /** More redirects than GitHub ever makes. */
    TooManyRedirects,

    /** More bytes than the release list says the file has, or than any release has. */
    TooLarge,

    /** Fewer bytes than the release list says. */
    Truncated,

    /** Bytes whose digest isn't the one the release list gives. */
    WrongDigest,
}

/**
 * Downloads a release's file (ADR 0020). [fetch] asks one address and follows no redirect: this
 * follows each itself, only to [hosts] and only over https (or http to the device itself, for
 * tests). It reads no more bytes than the release list says the file has, and no more than any
 * release can have, whether or not the server sends a Content-Length, and checks the digest the
 * list gives.
 */
class UpdateDownload(private val hosts: Set<String>, private val fetch: suspend (String) -> Fetched) {

    suspend fun into(address: String, asset: ReleaseAsset, file: File, progress: (Long, Long) -> Unit): Downloaded {
        var url = address
        repeat(MAX_REDIRECTS + 1) {
            if (!allowed(url)) return Downloaded.Failed(DownloadFailure.WrongHost)
            val answer = try {
                fetch(url)
            } catch (e: IOException) {
                return Downloaded.Failed(DownloadFailure.Network)
            }
            when (answer.status) {
                in 300..399 -> {
                    answer.body?.close()
                    val next = answer.header("Location") ?: return Downloaded.Failed(DownloadFailure.Network)
                    url = runCatching { URI(url).resolve(next).toString() }.getOrNull() ?: return Downloaded.Failed(DownloadFailure.WrongHost)
                }
                200 -> return read(answer, asset, file, progress)
                else -> {
                    answer.body?.close()
                    return Downloaded.Failed(DownloadFailure.Network)
                }
            }
        }
        return Downloaded.Failed(DownloadFailure.TooManyRedirects)
    }

    private suspend fun read(answer: Fetched, asset: ReleaseAsset, file: File, progress: (Long, Long) -> Unit): Downloaded {
        val body = answer.body ?: return Downloaded.Failed(DownloadFailure.Network)
        val limit = minOf(asset.size, ReleaseList.MAX_ASSET_BYTES)
        // A Content-Length that differs from the list's size can't end well: say so before a byte is read.
        val length = answer.header("Content-Length")?.trim()?.toLongOrNull()
        if (length != null && length > limit) return Downloaded.Failed(DownloadFailure.TooLarge).also { body.close() }
        val digest = MessageDigest.getInstance("SHA-256")
        var done = 0L
        try {
            body.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        // Never more than one byte past the limit, which is enough to know it is too large.
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), limit + 1 - done).toInt())
                        if (read < 0) break
                        done += read
                        if (done > limit) return Downloaded.Failed(DownloadFailure.TooLarge)
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        progress(done, asset.size)
                    }
                    output.fd.sync()
                }
            }
        } catch (e: IOException) {
            return Downloaded.Failed(if (noRoom(e)) DownloadFailure.NoRoom else DownloadFailure.Network)
        }
        if (done < asset.size) return Downloaded.Failed(DownloadFailure.Truncated)
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (asset.sha256 != null && asset.sha256 != sha256) return Downloaded.Failed(DownloadFailure.WrongDigest)
        return Downloaded.Done(done, sha256)
    }

    /** https to one of [hosts], or http to this device, as tests use, when [hosts] names it. */
    private fun allowed(address: String): Boolean {
        val uri = runCatching { URI(address) }.getOrNull() ?: return false
        val host = uri.host ?: return false
        if (host !in hosts || uri.userInfo != null) return false
        return uri.scheme == "https" || (uri.scheme == "http" && host in LOOPBACK)
    }

    companion object {
        /** GitHub sends a release's file from github.com to its own host for files, once. */
        const val MAX_REDIRECTS = 3

        /** Where GitHub keeps releases' files: the address of each release's file on github.com redirects to one of these. */
        val GITHUB_HOSTS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

        private val LOOPBACK = setOf("127.0.0.1", "localhost", "[::1]")

        /** Whether [e] says the disk is full. */
        fun noRoom(e: IOException): Boolean = generateSequence<Throwable>(e) { it.cause }.any { "ENOSPC" in it.message.orEmpty() || "No space left" in it.message.orEmpty() }
    }
}
