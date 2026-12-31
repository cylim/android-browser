package app.jrny.browser.download

import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Takes [profile]'s downloads started since [since] off its list (SPEC, "Clear browsing data").
 * The files stay. A download still running stays on the list, where the person can stop it; one
 * left unfinished goes with what it wrote, as "Remove from list" does.
 */
suspend fun unlistDownloads(repository: DownloadRepository, downloader: Downloader, profile: ProfileId, since: Long) {
    val listed = repository.downloads(profile).first().filter { it.startedAt >= since }
    val gone = withContext(Dispatchers.IO) {
        listed.filter { download ->
            val saved = download.fileUri
            val status = if (saved == null) downloader.statuses(listOf(download.downloadId))[download.downloadId] else downloader.savedStatus(saved)
            if (saved != null && status is DownloadStatus.Failed) downloader.cancelSaved(saved)
            status !is DownloadStatus.Running
        }
    }
    gone.forEach { repository.remove(it) }
}
