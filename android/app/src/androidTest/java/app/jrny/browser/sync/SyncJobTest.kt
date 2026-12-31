package app.jrny.browser.sync

import android.app.job.JobScheduler
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.backup.Backups
import app.jrny.browser.data.BookmarkEntity
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.data.ProfileEntity
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SettingsRepository
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Sync while Okapi is closed (SPEC, "Sync"): Android's job scheduler runs [SyncJob], made to run
 * now with `cmd jobscheduler run -f`, as Android would run it hours later. No window is open.
 */
@RunWith(AndroidJUnit4::class)
class SyncJobTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "sync-job-test-${System.nanoTime()}")
    private val shared = File(root, "folder").apply { mkdirs() }
    private val scope = MainScope()
    private val devices = mutableListOf<Device>()
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val appSync = SyncJob.syncOf

    private inner class Device(val name: String) {
        val database = JrnyDatabase.inMemory(context)
        private val prefs = "sync-job-test-$name-${System.nanoTime()}"
        val store = SyncStore(context.getSharedPreferences(prefs, Context.MODE_PRIVATE), File(root, name), keyAlias = "okapi-sync-job-test-$name")
        private val backups = Backups(
            database.backup(),
            SettingsRepository(context.getSharedPreferences("$prefs-settings", Context.MODE_PRIVATE)),
            LinkWrapperRepository(context.getSharedPreferences("$prefs-wrappers", Context.MODE_PRIVATE)),
        )

        /** How many syncs ran, and the most that ran at once. */
        var runs = 0
        var mostAtOnce = 0
        private var atOnce = 0

        val sync = Sync(
            store, database.sync(), backups,
            folderOf = { path ->
                val local = LocalFolder(File(path))
                object : SyncFolder by local {
                    override fun files(): List<SyncEntry> {
                        synchronized(this@Device) {
                            atOnce++
                            runs++
                            mostAtOnce = maxOf(mostAtOnce, atOnce)
                        }
                        // A slow folder, as a cloud drive's can be, so a second sync would overlap.
                        Thread.sleep(300)
                        return try {
                            local.files()
                        } finally {
                            synchronized(this@Device) { atOnce-- }
                        }
                    }
                }
            },
            scope,
            openTab = { profile, url, _ -> database.tabs().openBehind(profile.value.toLong(), url, 0) != null },
            iterations = 1_000,
        )

        init {
            devices += this
        }

        fun close() {
            database.close()
            store.clear()
            context.deleteSharedPreferences(prefs)
            context.deleteSharedPreferences("$prefs-settings")
            context.deleteSharedPreferences("$prefs-wrappers")
        }

        suspend fun profile(name: String): Long = database.profiles().insertActive(ProfileEntity(name = name, color = "Blue", icon = "Person"))

        suspend fun start() = sync.start(shared.path, "correct horse".toCharArray(), name, history = false)

        suspend fun bookmarks(name: String): Set<String> {
            val profile = database.profiles().observeLive().first().singleOrNull { it.name == name } ?: return emptySet()
            return database.bookmarks().observe(profile.id).first().map { it.url }.toSet()
        }
    }

    @After
    fun close() {
        SyncJob.syncOf = appSync
        SyncJob.cancel(context)
        // Its last query ends before the databases close.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        devices.forEach { it.close() }
        root.deleteRecursively()
    }

    /**
     * Runs the job as Android would once its time and network have come, and waits for it to end.
     * Android can run a new job at once, so a job that ends itself is made in [schedule], once
     * this watches for it.
     */
    private fun runJob(schedule: () -> Unit = {}) {
        // The scheduler can take more than a second to start the job, so wait for the job itself to ask for its Sync.
        val started = java.util.concurrent.CountDownLatch(1)
        val syncOf = SyncJob.syncOf
        SyncJob.syncOf = { started.countDown(); syncOf(it) }
        try {
            schedule()
            // A busy device can leave the request without starting the job, so ask again.
            val answers = mutableListOf<String>()
            while (answers.size < 6 && started.count > 0) {
                answers += shell("cmd jobscheduler run -f ${context.packageName} ${SyncJob.ID}").trim()
                started.await(5, TimeUnit.SECONDS)
            }
            assertTrue("the job started: $answers", started.count == 0L)
            // The job ends within seconds; then the scheduler no longer lists it as running.
            val deadline = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < deadline && shell("cmd jobscheduler get-job-state ${context.packageName} ${SyncJob.ID}").contains("active")) Thread.sleep(200)
        } finally {
            SyncJob.syncOf = syncOf
        }
    }

    private fun shell(command: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).let { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() }
        }

    @Test
    fun theJobSyncsWithoutAWindowLeavingALockedProfileOut() = runBlocking {
        val phone = Device("phone")
        val tablet = Device("tablet")
        val home = phone.profile("Home")
        val work = phone.profile("Work")
        phone.database.profiles().update(work, "Work", "Blue", "Person", "", locked = true, clearOnClose = false)
        assertEquals(SyncStart.Started, phone.start())
        assertEquals(SyncStart.Started, tablet.start())
        SyncJob.syncOf = { phone.sync }
        // The job follows sync: on, it is scheduled every few hours.
        SyncJob.follow(context, phone.sync, scope)
        val deadline = System.currentTimeMillis() + 5_000
        while (jobs.getPendingJob(SyncJob.ID) == null && System.currentTimeMillis() < deadline) Thread.sleep(50)
        val job = jobs.getPendingJob(SyncJob.ID)
        assertNotNull(job)
        assertTrue(job!!.isPeriodic)
        assertEquals(TimeUnit.HOURS.toMillis(SyncJob.INTERVAL_HOURS), job.intervalMillis)

        // While the phone is closed, the tablet adds a bookmark to Home, and the phone adds one to each Profile.
        val tabletHome = tablet.database.profiles().observeLive().first().single { it.name == "Home" }.id
        tablet.database.bookmarks().add(BookmarkEntity(profileId = tabletHome, url = "https://tablet.example/", title = "From the tablet", createdAt = 10))
        tablet.sync.syncNow()
        phone.database.bookmarks().add(BookmarkEntity(profileId = home, url = "https://phone.example/", title = "From the phone", createdAt = 11))
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://work.example/", title = "Locked", createdAt = 12))
        val before = phone.runs

        runJob()
        assertTrue("the job synced", phone.runs > before)
        assertEquals(setOf("https://tablet.example/", "https://phone.example/"), phone.bookmarks("Home"))
        tablet.sync.syncNow()
        assertEquals(setOf("https://tablet.example/", "https://phone.example/"), tablet.bookmarks("Home"))
        // The locked Profile never reached the folder.
        assertEquals(emptySet<String>(), tablet.bookmarks("Work"))
    }

    @Test
    fun theJobAndTheWindowNeverSyncAtOnce() = runBlocking {
        val phone = Device("phone")
        phone.profile("Home")
        assertEquals(SyncStart.Started, phone.start())
        SyncJob.syncOf = { phone.sync }
        SyncJob.schedule(context)
        val before = phone.runs
        // The window syncs as the job starts.
        phone.sync.syncSoon()
        runJob()
        phone.sync.syncNow()
        assertTrue(phone.runs >= before + 2)
        assertEquals(1, phone.mostAtOnce)
    }

    @Test
    fun withSyncOffTheJobSyncsNothingAndGoes() = runBlocking {
        val phone = Device("phone")
        phone.profile("Home")
        assertEquals(SyncStart.Started, phone.start())
        SyncJob.syncOf = { phone.sync }
        SyncJob.follow(context, phone.sync, scope)
        var deadline = System.currentTimeMillis() + 5_000
        while (jobs.getPendingJob(SyncJob.ID) == null && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertNotNull(jobs.getPendingJob(SyncJob.ID))

        phone.sync.stop()
        deadline = System.currentTimeMillis() + 5_000
        while (jobs.getPendingJob(SyncJob.ID) != null && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertNull("turning sync off cancels the job", jobs.getPendingJob(SyncJob.ID))

        // A job left from before, as after a crash between the two, syncs nothing and cancels itself.
        val before = phone.runs
        runJob { SyncJob.schedule(context) }
        assertEquals(before, phone.runs)
        assertEquals(emptyList<String>(), shared.list().orEmpty().toList())
        assertNull(jobs.getPendingJob(SyncJob.ID))
    }
}
