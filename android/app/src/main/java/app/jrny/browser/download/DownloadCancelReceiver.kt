package app.jrny.browser.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.jrny.browser.JrnyApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Cancel" on a download's notification. On the notification of the files being written, it
 * stops and deletes every one of them, as removing it from the list would. On a paused or failed
 * file's, which [EXTRA_FILE] names, it deletes what the file got and takes its row off its
 * Profile's list, as the row's Remove does. Not exported, so only Okapi's own notification
 * reaches it.
 */
class DownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val downloader = SystemDownloader(context)
        val file = intent.getStringExtra(EXTRA_FILE) ?: return ArrayList(SystemDownloader.writing.keys).forEach(downloader::cancelSaved)
        // A notification left from before the file was resumed and finished: the whole file and its row stay.
        if (downloader.savedStatus(file) is DownloadStatus.Done) return DownloadNotifications.cancel(context, file)
        downloader.cancelSaved(file)
        val downloads = (context.applicationContext as JrnyApplication).repositories.downloads
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                downloads.byFile(file)?.second?.let { downloads.remove(it) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_FILE = "app.jrny.browser.download.CANCEL_FILE"
    }
}
