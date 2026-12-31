package app.jrny.browser.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.jrny.browser.MainActivity
import app.jrny.browser.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the app's process running while files are written into Downloads, so a download goes on
 * after the person leaves the app (SPEC, "Browsing features"), on Android 13 and older
 * ([DownloadGuard]). The engine holds each file's body as a stream in this process: a foreground
 * service of type `dataSync` holds it, with a notification of the progress, and while a file a
 * broken connection stopped waits for the network ([DownloadWaits]). It stops once nothing is
 * written or waits.
 */
class DownloadService : Service() {

    private val scope = MainScope()
    private var updates: Job? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(DownloadNotifications.PROGRESS_ID, DownloadNotifications.progress(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        lastStart = startId
        if (updates?.isActive != true) {
            updates = scope.launch {
                while (DownloadGuard.busy()) {
                    DownloadNotifications.manager(this@DownloadService).notify(DownloadNotifications.PROGRESS_ID, DownloadNotifications.progress(this@DownloadService))
                    delay(UPDATE_MS)
                }
                // A download that started meanwhile has started the service again, which keeps it.
                if (stopSelfResult(lastStart)) stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
        return START_NOT_STICKY
    }

    /** Android allows `dataSync` six hours a day. What is still being written goes on unguarded. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val UPDATE_MS = 1_000L

        /**
         * Starts the service for a download the person just agreed to, while the app is in front.
         * If Android refuses, the file is still written, only without the guard.
         */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, DownloadService::class.java))
            } catch (_: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException on Android 12 and later.
            }
        }
    }
}

/**
 * The notifications of downloads: one for the files being written, and one for each that ended,
 * which opens the file once it is whole. Each follows its file's [FileNotice], and no notification
 * shows a file's name on the lock screen.
 */
object DownloadNotifications {
    const val PROGRESS_ID = 1
    private const val RUNNING = "downloads-running"
    private const val ENDED = "downloads-ended"

    fun manager(context: Context): NotificationManager {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(RUNNING, context.getString(R.string.notification_channel_running), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ENDED, context.getString(R.string.notification_channel_ended), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
        return manager
    }

    /** What is being written now: one file by its name, or how many, with how far they have got. */
    fun progress(context: Context): Notification {
        // A copy through toArray: toList asks the size first, and a file that ends meanwhile would leave it short.
        val files = ArrayList(SystemDownloader.writing.values)
        val single = files.singleOrNull()
        // One listed file from the web can be paused there, as from its row.
        val pause = SystemDownloader.writing.entries.singleOrNull()?.takeIf { it.value.notice.named && it.value.notice.resumable }?.let { (file, _) ->
            PendingIntent.getBroadcast(
                context,
                1,
                Intent(context, DownloadPauseReceiver::class.java).putExtra(DownloadPauseReceiver.EXTRA_FILE, file),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val title = when {
            // Nothing is written: a file waits for the connection to come back.
            files.isEmpty() -> context.getString(R.string.notification_download_waiting)
            single == null -> context.resources.getQuantityString(R.plurals.notification_downloading_files, files.size, files.size)
            !single.notice.named -> context.getString(R.string.notification_downloading_private)
            else -> context.getString(R.string.downloading_file, single.fileName)
        }
        val total = files.sumOf { it.size }
        val known = files.isNotEmpty() && files.all { it.size > 0 }
        val percent = if (known) (files.sumOf { it.written } * 100 / total).toInt().coerceIn(0, 100) else 0
        // Cancel stops what is written now; the list then shows each file as removed.
        val cancel = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, DownloadCancelReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return builder(context, RUNNING, title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setPublicVersion(builder(context, RUNNING, if (files.isEmpty()) title else context.getString(R.string.notification_downloading_public)).build())
            .apply { if (files.isNotEmpty()) setProgress(100, percent, !known) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .apply { if (pause != null) addAction(0, context.getString(R.string.media_pause), pause) }
            .apply { if (files.isNotEmpty()) addAction(0, context.getString(if (single != null) R.string.cancel else R.string.notification_cancel_all), cancel) }
            .build()
    }

    /**
     * Says that the file at [address] is whole ([ended] is [DownloadStatus.Done]), which opens it,
     * or that it failed, and why when the storage was full, or that the person paused it, which
     * opens the app. A locked file's opens the app either way.
     */
    fun ended(context: Context, address: String, file: SystemDownloader.Writing, ended: DownloadStatus) {
        val done = ended is DownloadStatus.Done
        val paused = ended.failure == Failure.Paused
        val name = if (file.notice.named) file.fileName else context.getString(R.string.notification_private_file)
        val title = context.getString(
            when {
                done -> R.string.notification_download_done
                paused -> R.string.notification_download_paused
                ended.failure == Failure.NoSpace -> R.string.notification_download_no_space
                else -> R.string.notification_download_failed
            },
            name,
        )
        val publicTitle = context.getString(
            when {
                done -> R.string.notification_download_done_public
                paused -> R.string.notification_download_paused_public
                else -> R.string.notification_download_failed_public
            },
        )
        val open = if (done && !file.notice.locked) openFile(context, address, file.mimeType) else openApp(context)
        val notification = builder(context, ENDED, title)
            .setPublicVersion(builder(context, ENDED, publicTitle).build())
            .setContentIntent(open)
            .setAutoCancel(true)
            // A named file that stopped says how much of it is kept, as its row does.
            .apply {
                if (!done && file.notice.named && file.written > 0) {
                    val so = android.text.format.Formatter.formatShortFileSize(context, file.written)
                    setContentText(if (file.size > 0) context.getString(R.string.download_of_size, so, android.text.format.Formatter.formatShortFileSize(context, file.size)) else context.getString(R.string.download_so_far, so))
                }
            }
            // A listed file from the web is tried again, or resumed, from here, as from its row.
            .apply {
                if (!done && file.notice.named && file.notice.resumable) {
                    addAction(0, context.getString(if (paused) R.string.notification_resume else R.string.notification_retry), retry(context, address))
                }
            }
            // A named file that stopped can be dropped from here, file and row, as from its row.
            .apply { if (!done && file.notice.named) addAction(0, context.getString(R.string.cancel), cancelOne(context, address)) }
            .build()
        manager(context).notify(address, 0, notification)
    }

    const val ACTION_RETRY = "app.jrny.browser.download.RETRY"
    const val EXTRA_RETRY = "app.jrny.browser.download.RETRY_KEY"

    /** The files a notification's "Retry" names, by a random key this process made, so no other app's intent retries one. */
    private val retries = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The file a notification's "Retry" with [key] names, once. */
    fun takeRetry(key: String): String? = retries.remove(key)

    private fun retry(context: Context, address: String): PendingIntent {
        val key = java.util.UUID.randomUUID().toString()
        retries[key] = address
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_RETRY)
            .putExtra(EXTRA_RETRY, key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, address.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Takes back what was said of the file at [address], which is gone. */
    fun cancel(context: Context, address: String) = manager(context).cancel(address, 0)

    /** Android drops a notification whose channel doesn't exist yet: [manager] makes them first. */
    private fun builder(context: Context, channel: String, title: String) = NotificationCompat.Builder(context, channel.also { manager(context) })
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(title)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    const val ACTION_OPEN = "app.jrny.browser.download.OPEN"
    const val EXTRA_OPEN = "app.jrny.browser.download.OPEN_KEY"

    /** The finished files a notification opens, with their types, by a random key this process made, as for [retries]. */
    private val opens = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    /** The file a finished download's notification with [key] opens, and the type the site gave it, once. */
    fun takeOpen(key: String): Pair<String, String>? = opens.remove(key)

    /**
     * Opens the window, which opens the file in an app that shows it, or says that no app can,
     * over Downloads. Straight to another app, Android would drop the tap without a word.
     */
    private fun openFile(context: Context, address: String, mimeType: String): PendingIntent {
        val key = java.util.UUID.randomUUID().toString()
        opens[key] = address to mimeType
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN)
            .putExtra(EXTRA_OPEN, key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, address.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** "Cancel" on a stopped file's notification. The receiver isn't exported, so only this intent reaches it. */
    private fun cancelOne(context: Context, address: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        address.hashCode(),
        Intent(context, DownloadCancelReceiver::class.java).putExtra(DownloadCancelReceiver.EXTRA_FILE, address),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
