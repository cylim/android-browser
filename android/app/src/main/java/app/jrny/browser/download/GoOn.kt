package app.jrny.browser.download

import android.content.Context
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Fetches the failed [download] of [profile] again and writes it into its [file], after the
 * bytes it holds when the site sends the rest, and waits until it is written (SPEC, "Browsing
 * features"). [Refetch.NoFile] when the site sent neither the rest nor the whole file. Each file
 * has one fetch at a time, whether a tap, the window or the app's services asked for it
 * ([DownloadWaits.goOn]): [Refetch.Taken] when another runs or has written it meanwhile. The
 * caller makes sure no extension kept out of [profile] runs first.
 */
internal suspend fun goOn(context: Context, downloader: Downloader, profile: ProfileId, download: Download, file: String, locked: Boolean): Refetch =
    DownloadWaits.goOn(file) {
        val now = withContext(Dispatchers.IO) { downloader.savedStatus(file) }
        if (now is DownloadStatus.Running || now is DownloadStatus.Done) {
            Refetch.Taken
        } else {
            fetchRest(context, downloader, profile, download, file, withContext(Dispatchers.IO) { downloader.written(file) }, locked)
        }
    } ?: Refetch.Taken

private suspend fun fetchRest(context: Context, downloader: Downloader, profile: ProfileId, download: Download, file: String, offset: Long, locked: Boolean): Refetch {
    val refetch = Refetched.fetch(context, WebProfile.of(profile), download.url, offset, download.validator)
    val fetched = (refetch as? Refetch.Got)?.file ?: return refetch
    val append = fetched.follows(offset)
    val body = fetched.response.body
    try {
        if (append == null || body == null) {
            body?.let { runCatching { it.close() } }
            return Refetch.NoFile
        }
        withContext(Dispatchers.IO) {
            downloader.resume(file, download.fileName, download.mimeType, fetched.size, body, append, FileNotice(private = false, locked = locked, resumable = true))
        }
        // The session holds the body until it is read.
        while (withContext(Dispatchers.IO) { downloader.savedStatus(file) } is DownloadStatus.Running) delay(SAVED_CHECK_MS)
        return refetch
    } finally {
        fetched.close()
    }
}

private const val SAVED_CHECK_MS = 250L
