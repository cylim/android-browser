package app.jrny.browser.download

import android.content.Context
import app.jrny.browser.engine.PageFile
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saves a file the person asked for from a page itself, such as "Save image": decoded from a
 * `data:` address, or fetched from [live]'s page as the page would. It is written to the app's
 * cache first, then moved into Downloads. Returns the saved file and its type, or null for no
 * file; a full device is reported as a file that wasn't saved.
 */
suspend fun saveFromPage(context: Context, downloader: Downloader, live: Tab, request: DownloadRequest): Pair<String, String>? {
    val fetched = if (request.url.startsWith("data:", ignoreCase = true)) {
        DataAddress.decode(request.url)?.let { PageFile(it.bytes, it.mimeType) }
    } else {
        live.fetchFromPage(request.url)
    } ?: return null
    val mimeType = request.mimeType.ifBlank { fetched.mimeType }
    return withContext(Dispatchers.IO) {
        try {
            val staged = java.io.File.createTempFile("page-file", null, context.cacheDir)
            try {
                staged.writeBytes(fetched.bytes)
                downloader.save(request.fileName, mimeType, staged)?.let { it to mimeType }
            } finally {
                staged.delete()
            }
        } catch (_: java.io.IOException) {
            null
        }
    }
}
