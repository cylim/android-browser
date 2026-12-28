package app.jrny.browser.download

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * What keeps Okapi's process running for its downloads, with the window in the background too
 * (SPEC, "Browsing features"): while files are written, and while a file a broken connection
 * stopped waits for the network to go on. From Android 14 a user-initiated data transfer job holds
 * it, which Android doesn't stop after six hours a day as it does a `dataSync` service from
 * Android 15. On older versions [DownloadService] holds it, a foreground service.
 */
object DownloadGuard {

    /** Starts guarding, for a download the person just started or one that goes on. */
    fun start(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && DownloadJob.schedule(context)) return
        DownloadService.start(context)
    }

    /** Whether anything needs the process now: a file written, or one that waits for the network. */
    fun busy(): Boolean = SystemDownloader.writing.isNotEmpty() || DownloadWaits.keepWaiting()
}

/**
 * The files a broken connection stopped, which go on by themselves once Android names a network
 * again. Only a listed file from the web of a Profile whose lock was open waits: the same files
 * whose notification offers "Retry". Each window's [app.jrny.browser.BrowserState] hears the
 * network come back ([listen]) and goes on with those of its Active Profile, as from the window.
 */
object DownloadWaits {

    /** Each waiting file's address, with when it began to wait, by [SystemClock.elapsedRealtime]. */
    private val waiting = ConcurrentHashMap<String, Long>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var online = true
    @Volatile private var onlineSince = 0L
    @Volatile private var lastTold = 0L
    private var callback: Pair<ConnectivityManager, ConnectivityManager.NetworkCallback>? = null

    /** The file at [address] stopped for want of a connection and waits for it. */
    fun wait(context: Context, address: String) {
        waiting[address] = SystemClock.elapsedRealtime()
        follow(context.applicationContext)
    }

    /** The file at [address] no longer waits: it goes on, was cancelled, removed or tried by tap. */
    fun forget(address: String) {
        if (waiting.remove(address) != null && waiting.isEmpty()) letGo()
    }

    /** Whether a file waits that may still go on: while offline, and for a while once the network is back. */
    internal fun keepWaiting(now: Long = SystemClock.elapsedRealtime()): Boolean {
        if (waiting.entries.removeIf { now - it.value > MAX_WAIT_MS } && waiting.isEmpty()) letGo()
        if (waiting.isEmpty()) return false
        return !online || now - onlineSince < GRACE_MS
    }

    /** Calls [listener] on the main thread each time the network is back while a file waits. */
    fun listen(listener: () -> Unit) {
        listeners += listener
    }

    fun stopListening(listener: () -> Unit) {
        listeners -= listener
    }

    /**
     * The network is back, as Android's callback or the start of [DownloadJob] says. Told once
     * for both, so a file's few tries by itself aren't counted twice.
     */
    fun networkReturned() {
        val now = SystemClock.elapsedRealtime()
        online = true
        onlineSince = now
        if (waiting.isEmpty() || now - lastTold < TOLD_ONCE_MS) return
        lastTold = now
        main.post { listeners.forEach { it() } }
    }

    /** Follows the default network from the application while files wait, and lets it go once none does. */
    private fun follow(context: Context): Unit = synchronized(this) {
        if (callback != null) return
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        // Offline until Android names a default network, which it does at once when there is one.
        online = false
        val follower = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = networkReturned()

            override fun onLost(network: Network) {
                online = false
            }
        }
        if (runCatching { connectivity.registerDefaultNetworkCallback(follower) }.isSuccess) callback = connectivity to follower
    }

    /** No file waits: the callback goes, and a file that waits later makes a new one. */
    private fun letGo(): Unit = synchronized(this) {
        callback?.let { (connectivity, follower) -> runCatching { connectivity.unregisterNetworkCallback(follower) } }
        callback = null
        online = true
    }

    /** How long a file waits for the network at most, as Chrome's do for a long outage: an hour. */
    private const val MAX_WAIT_MS = 60 * 60 * 1000L

    /** How long the process is kept once the network is back, for the files to go on. */
    private const val GRACE_MS = 30_000L
    private const val TOLD_ONCE_MS = 2_000L

    /** For tests: forgets every waiting file and the network's last state. */
    internal fun reset() {
        waiting.clear()
        online = true
        onlineSince = 0
        lastTold = 0
    }
}

/**
 * The user-initiated data transfer job that holds the process while [DownloadGuard.busy], from
 * Android 14. It needs a network, so Android stops it when the connection drops and starts it
 * again once one is back: then the waiting files go on ([DownloadWaits.networkReturned]).
 */
class DownloadJob : JobService() {

    private val scope = MainScope()
    private var watching: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        // Scheduled from Android 14 only.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || !DownloadGuard.busy()) return false
        setNotification(params, DownloadNotifications.PROGRESS_ID, DownloadNotifications.progress(this), JOB_END_NOTIFICATION_POLICY_REMOVE)
        // Started, so a network is there.
        DownloadWaits.networkReturned()
        watching = scope.launch {
            while (DownloadGuard.busy()) {
                DownloadNotifications.manager(this@DownloadJob).notify(DownloadNotifications.PROGRESS_ID, DownloadNotifications.progress(this@DownloadJob))
                delay(UPDATE_MS)
            }
            jobFinished(params, false)
        }
        return true
    }

    /** Android stopped it: for want of a network, it starts again once one is back, while a file still needs it. */
    override fun onStopJob(params: JobParameters): Boolean {
        watching?.cancel()
        return (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || params.stopReason != JobParameters.STOP_REASON_USER) && DownloadGuard.busy()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 4_202
        private const val UPDATE_MS = 1_000L

        /**
         * Schedules the job, unless it is already, while the window is in front as Android asks.
         * False when Android refused, and the service guards instead.
         */
        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        fun schedule(context: Context): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return false
            if (scheduler.getPendingJob(ID) != null) return true
            val job = JobInfo.Builder(ID, ComponentName(context, DownloadJob::class.java))
                .setUserInitiated(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            return runCatching { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
        }
    }
}
