package app.jrny.browser.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import app.jrny.browser.JrnyApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Syncs while Okapi is closed (SPEC, "Sync"): Android runs this job about every [INTERVAL_HOURS]
 * hours while sync is on, in the app's own process. It uses the app's one [Sync], which the window
 * uses too, so two syncs never run at once: [Sync.syncNow] waits for one already running. Which
 * Profiles take part comes from the database, as in every sync, so a Profile with a lock or with
 * "Clear when Okapi closes" stays out without a window. With sync off, the job cancels itself
 * and syncs nothing.
 */
class SyncJob : JobService() {

    private val scope = MainScope()
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val sync = syncOf(this)
        if (sync.config == null) {
            cancel(this)
            return false
        }
        running = scope.launch {
            try {
                sync.syncNow()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    /** Android stopped the job, as when the device left its idle window: the next run syncs. */
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    companion object {
        /** The job's id, one for the app. */
        const val ID = 4_201

        /** Android lets a periodic job run at most every 15 minutes; a carrier app's copy takes longer than that. */
        const val INTERVAL_HOURS = 6L

        /** Which Sync the job runs: the app's. Tests give their own. */
        @Volatile
        internal var syncOf: (Context) -> Sync = { (it.applicationContext as JrnyApplication).services.sync }

        /**
         * Keeps the job scheduled while [sync] is on, and cancels it once sync is off. A job made
         * already stays as it is, so Android keeps its timing across starts of the app.
         */
        fun follow(context: Context, sync: Sync, scope: CoroutineScope = MainScope()) {
            val app = context.applicationContext
            scope.launch {
                sync.status.map { it.on }.distinctUntilChanged().collect { on -> if (on) schedule(app) else cancel(app) }
            }
        }

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, SyncJob::class.java))
                    .setPeriodic(TimeUnit.HOURS.toMillis(INTERVAL_HOURS))
                    // The folder may be a cloud drive's, which needs the network to reach.
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
