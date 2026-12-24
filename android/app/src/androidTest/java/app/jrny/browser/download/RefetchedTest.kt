package app.jrny.browser.download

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
        ),
    )
    private val profile = WebProfile.of(ProfileId("test-refetch-${System.nanoTime()}"))

    @After
    fun close() = server.close()

    private fun fetch(path: String, offset: Long, validator: String?) = runBlocking(Dispatchers.Main) {
        Refetched.fetch(context, profile, server.url(path), offset, validator)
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
}
