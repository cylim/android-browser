package app.jrny.browser.download

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A retry fetches the file again in its Profile's store, and only what is missing when it can (SPEC, "Browsing features"). */
@RunWith(AndroidJUnit4::class)
class RefetchedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = TestServer(
        mapOf(
            "/file" to "ranged:report.txt:0123456789",
            "/plain" to "download:plain.txt:0123456789",
            "/page" to "<title>a page</title>",
            "/sign-in" to "set-cookie:session=retry",
            "/slow" to "slow:4000:download:slow.txt:0123456789",
            "/cut" to "cut:cut.txt:1000:only the start",
            "/stall" to "stall:stall.bin:the start, then nothing",
        ),
    )
    private val profile = WebProfile.of(ProfileId("test-refetch-${System.nanoTime()}"))

    @After
    fun close() = server.close()

    private fun refetch(url: String) = runBlocking(Dispatchers.Main) { Refetched.fetch(context, profile, url, 0, null) }

    private fun fetch(path: String, offset: Long, validator: String?) = runBlocking(Dispatchers.Main) {
        (Refetched.fetch(context, profile, server.url(path), offset, validator) as? Refetch.Got)?.file
    }

    private fun Refetched.text(): String = runBlocking(Dispatchers.IO) { response.body!!.use { it.readBytes().decodeToString() } }.also {
        runBlocking(Dispatchers.Main) { close() }
    }

    @Test
    fun aSiteThatKnowsTheFileSendsOnlyWhatFollows() {
        val fetched = fetch("/file", offset = 4, validator = "\"v1\"")!!
        assertEquals(true, fetched.follows(4))
        assertEquals(10L, fetched.size)
        assertEquals("456789", fetched.text())
    }

    @Test
    fun withoutAValidatorTheWholeFileComesAgain() {
        val fetched = fetch("/plain", offset = 4, validator = null)!!
        assertEquals(false, fetched.follows(4))
        assertEquals("0123456789", fetched.text())
    }

    @Test
    fun aPageInsteadOfAFileIsNoRetry() {
        assertNull(fetch("/page", offset = 0, validator = null))
    }

    @Test
    fun aSiteThatCantBeReachedIsToldApartFromOneThatSendsAPage() {
        val closed = java.net.ServerSocket(0).use { "http://127.0.0.1:${it.localPort}/file" }
        assertEquals(Refetch.Unreached, refetch(closed))
        assertEquals(Refetch.NoFile, refetch(server.url("/page")))
        // A certificate the engine refuses isn't a lost connection: a tap opens the Tab that says why.
        app.jrny.browser.TestServer(mapOf("/file" to "0123456789"), loopback = true, tls = true).use { refused ->
            assertEquals(Refetch.NoFile, refetch(refused.url("/file")))
        }
    }

    /** HTTPS-Only refusing a site that has only http isn't a lost connection: the Tab a tap opens offers to continue. */
    @Test
    @androidx.annotation.OptIn(markerClass = [org.mozilla.geckoview.ExperimentalGeckoViewApi::class])
    fun aSiteHttpsOnlyRefusesIsNoFileNotALostConnection() {
        val host = "okapi-refetch-http.test"
        runBlocking(Dispatchers.Main) {
            app.jrny.browser.engine.Engine.runtime(context)
            org.mozilla.geckoview.GeckoPreferenceController.setGeckoPref("network.dns.localDomains", host, org.mozilla.geckoview.GeckoPreferenceController.PREF_BRANCH_USER)
            httpsOnly(true)
        }
        try {
            TestServer(mapOf("/file" to "download:plain.txt:0123456789"), loopback = true).use { plain ->
                assertEquals(Refetch.NoFile, refetch(plain.url("/file").replace("127.0.0.1", host)))
            }
        } finally {
            runBlocking(Dispatchers.Main) {
                httpsOnly(false)
                org.mozilla.geckoview.GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
            }
        }
    }

    private fun httpsOnly(on: Boolean) = app.jrny.browser.engine.Engine.applyPageSettings(
        context,
        app.jrny.browser.engine.PageSettings(textZoom = 100, safeBrowsing = true, dark = false, httpsOnly = on),
    )

    @Test
    fun aSiteThatTakesAWhileToAnswerStillGetsItsRetry() {
        // The engine's first empty page stops at once; the site's file comes seconds later.
        val fetched = fetch("/slow", offset = 0, validator = null)
        assertEquals("0123456789", fetched?.text())
    }

    @Test
    fun theRetryGoesWithTheProfilesCookies() {
        // Sets the Profile's cookie, as a sign-in would; it is a page, so nothing comes back.
        assertNull(fetch("/sign-in", offset = 0, validator = null))
        fetch("/plain", offset = 0, validator = null)!!.text()
        assertEquals("session=retry", server.requests.last { it.first == "/plain" }.second)
    }

    private val downloader = SystemDownloader(context)

    private fun awaitStatus(file: String, timeoutMs: Long, done: (DownloadStatus) -> Boolean): DownloadStatus {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val status = downloader.savedStatus(file)
            if (done(status) || System.currentTimeMillis() > deadline) return status
            Thread.sleep(50)
        }
    }

    /** The engine's own body of a file a server cut short: Okapi never calls it finished. */
    @Test
    fun aFileTheServerCutShortFailsAndIsntShownAsFinished() {
        val fetched = fetch("/cut", offset = 0, validator = null)!!
        assertEquals(1000L, fetched.size)
        val file = downloader.receive("jrny-test-${System.nanoTime()}.txt", "text/plain", fetched.size, fetched.response.body!!, FileNotice.NAMED)!!
        try {
            assertEquals(Failure.Network, (awaitStatus(file, 20_000) { it !is DownloadStatus.Running }).failure)
        } finally {
            runBlocking(Dispatchers.Main) { fetched.close() }
            context.contentResolver.delete(file.toUri(), null, null)
        }
    }

    /** Cancelling a file whose connection stalled ends it at once, not after the engine's 30 s read timeout. */
    @Test
    fun cancellingAStalledFileEndsItAtOnce() {
        val fetched = fetch("/stall", offset = 0, validator = null)!!
        val file = downloader.receive("jrny-test-${System.nanoTime()}.bin", "application/octet-stream", fetched.size, fetched.response.body!!, FileNotice.NAMED)!!
        try {
            val deadline = System.currentTimeMillis() + 10_000
            while ((SystemDownloader.writing[file]?.written ?: 0) == 0L) {
                check(System.currentTimeMillis() < deadline) { "nothing arrived" }
                Thread.sleep(50)
            }
            Thread.sleep(500)
            val cancelledAt = System.currentTimeMillis()
            downloader.cancelSaved(file)
            assertEquals(DownloadStatus.Gone, awaitStatus(file, 25_000) { it == DownloadStatus.Gone })
            val took = System.currentTimeMillis() - cancelledAt
            assertTrue("The writer ended $took ms after the cancel", !SystemDownloader.writing.containsKey(file) && took < 5_000)
        } finally {
            runBlocking(Dispatchers.Main) { fetched.close() }
        }
    }
}
