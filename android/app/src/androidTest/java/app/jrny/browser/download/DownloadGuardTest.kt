package app.jrny.browser.download

import android.app.job.JobScheduler
import android.os.Build
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * A download the connection broke waits for it with Okapi in the background, and goes on once
 * it is back (SPEC, "Browsing features"). The emulator's network is cut for it, and given back.
 */
@RunWith(AndroidJUnit4::class)
class DownloadGuardTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val downloader = SystemDownloader(context)
    private val files = mutableListOf<String>()
    private val told = AtomicInteger()
    private val listener: (Set<String>) -> Set<String> = { waiting ->
        told.incrementAndGet()
        waiting
    }

    @Before
    fun listen() {
        DownloadWaits.reset()
        DownloadWaits.listen(listener)
    }

    @After
    fun cleanUp() {
        network(on = true)
        DownloadWaits.stopListening(listener)
        files.forEach { file ->
            downloader.cancelSaved(file)
            runCatching { context.contentResolver.delete(file.toUri(), null, null) }
        }
        DownloadWaits.reset()
    }

    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).close()

    private fun network(on: Boolean) {
        val state = if (on) "enable" else "disable"
        shell("svc wifi $state")
        shell("svc data $state")
    }

    /** A body whose connection breaks after a few bytes, as a cut network does. */
    private fun breaking() = object : InputStream() {
        private var left = 4
        override fun read(): Int = if (left-- > 0) 'x'.code else throw IOException("connection reset")
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            b[off] = read().toByte()
            return 1
        }
    }

    private fun broken(notice: FileNotice): String {
        val file = downloader.receive("jrny-guard-${System.nanoTime()}.bin", "application/octet-stream", 1_000_000, breaking(), notice)!!
        files += file
        // A Private Tab's file that failed is deleted, as nothing lists it.
        await("failed") { downloader.savedStatus(file).let { it.failure == Failure.Network || (notice.private && it == DownloadStatus.Gone) } }
        return file
    }

    private fun await(what: String, timeoutMs: Long = 20_000, ok: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!ok()) {
            check(System.currentTimeMillis() < deadline) { "never $what" }
            Thread.sleep(100)
        }
    }

    private fun jobPending() = context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) != null

    @Test
    fun aBrokenDownloadWaitsInTheBackgroundAndHearsTheNetworkComeBack() {
        ActivityScenario.launch(MainActivity::class.java).use { window ->
            // Started while the window shows, as a download the person starts.
            val file = broken(FileNotice(private = false, locked = false, resumable = true))
            window.moveToState(Lifecycle.State.CREATED)
            network(on = false)
            // Past the half minute it is kept for once the network is back: now it waits for want of one.
            Thread.sleep(35_000)
            assertTrue("it waits while offline", DownloadGuard.busy())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) assertTrue("the job waits for the network", jobPending())
            val before = told.get()
            network(on = true)
            await("told the network is back, with the window in the background") { told.get() > before }
            assertTrue(window.state == Lifecycle.State.CREATED)
            // Once it goes on, it no longer waits.
            DownloadWaits.forget(context, file)
            assertFalse(DownloadGuard.busy())
        }
    }

    /**
     * Android ends the app while a file waits offline, here as the process's memory is dropped:
     * the job Android stopped for want of a network starts again once it is back, finds the file
     * in the preferences file and hands it on, with no window to take it.
     */
    @Test
    fun aFileThatWaitedWhenTheAppEndedIsHandedOnWhenTheJobStartsAgain() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        val handed = java.util.concurrent.CopyOnWriteArrayList<String>()
        val before = DownloadWaits.elsewhere
        try {
            ActivityScenario.launch(MainActivity::class.java).use { window ->
                val file = broken(FileNotice(private = false, locked = false, resumable = true))
                window.moveToState(Lifecycle.State.CREATED)
                network(on = false)
                await("the job waits for the network") { jobPending() }
                Thread.sleep(5_000)
                DownloadWaits.stopListening(listener)
                DownloadWaits.reset()
                assertFalse("the process forgot it", DownloadGuard.busy())
                DownloadWaits.elsewhere = { handed += it }
                network(on = true)
                await("handed on by the job", 60_000) { file in handed }
            }
        } finally {
            DownloadWaits.elsewhere = before
        }
    }

    @Test
    fun onlyAListedFileFromTheWebOfAnOpenProfileWaits() {
        ActivityScenario.launch(MainActivity::class.java).use {
            broken(FileNotice(private = false, locked = true, resumable = true))
            broken(FileNotice(private = true, locked = false, resumable = true))
            broken(FileNotice(private = false, locked = false, resumable = false))
            network(on = false)
            Thread.sleep(500)
            assertFalse("nothing waits", DownloadGuard.busy())
            assertEquals(0, told.get())
        }
    }

    private companion object {
        const val JOB_ID = 4_202
    }
}
