package app.jrny.browser.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * "Pause" on the notification of the one file being written: it keeps what it got, as its row's
 * Pause does, and the list's "Resume" goes on from there. Not exported, so only Okapi's own
 * notification reaches it.
 */
class DownloadPauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val file = intent.getStringExtra(EXTRA_FILE) ?: return
        SystemDownloader(context).pauseSaved(file)
    }

    companion object {
        const val EXTRA_FILE = "app.jrny.browser.download.FILE"
    }
}
