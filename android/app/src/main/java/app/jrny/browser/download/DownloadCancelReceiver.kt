package app.jrny.browser.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * "Cancel" on the notification of the files being written: stops and deletes every one of them,
 * as removing it from the list would. Not exported, so only Okapi's own notification reaches it.
 */
class DownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val downloader = SystemDownloader(context)
        SystemDownloader.writing.keys.toList().forEach(downloader::cancelSaved)
    }
}
