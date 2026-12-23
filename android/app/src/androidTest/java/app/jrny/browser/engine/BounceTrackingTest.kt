package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * The engine deletes the cookies of a site that only redirected the person on, without being
 * touched (SPEC, "Bounce tracking"). Three names for [TestServer] on 127.0.0.1, new on each run,
 * stand for the page the person was on, the tracker and where the tracker sends them.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class BounceTrackingTest {
    @get:Rule
    val purge = PurgeBounceTrackersAtOnce()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val run = System.nanoTime()
    private val start = "okapi-start-$run.test"
    private val tracker = "okapi-tracker-$run.test"
    private val destination = "okapi-destination-$run.test"
    /** The server reads its pages on each request, so a test adds those that need its port. */
    private val pages = java.util.concurrent.ConcurrentHashMap(mapOf("/land" to "<title>landed</title>"))
    private val server = TestServer(pages, loopback = true)
    private lateinit var tab: Tab

    @Before
    fun names() = onMain {
        GeckoPreferenceController.setGeckoPref("network.dns.localDomains", "$start,$tracker,$destination", GeckoPreferenceController.PREF_BRANCH_USER)
        tab = Tab(context, WebProfile.of(ProfileId("test-bounce-$run")))
    }

    @After
    fun cleanUp() {
        onMain {
            tab.destroy()
            GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
        }
        server.close()
    }

    @Test
    fun aTrackerThatOnlyRedirectedLosesItsCookie() {
        bounce()
        // The engine purges every second here, and an hour after the bounce in the app.
        var look = 0
        val deadline = System.currentTimeMillis() + 30_000
        while (cookieOfTracker(look++)) {
            assertTrue("The tracker kept its cookie", System.currentTimeMillis() < deadline)
            Thread.sleep(1_000)
        }
    }

    @Test
    fun onlyWatchingKeepsTheTrackersCookie() {
        val settings = onMain { Engine.runtime(context).settings.contentBlocking }
        val mode = onMain { settings.bounceTrackingProtectionMode }
        onMain { settings.setBounceTrackingProtectionMode(ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED_DRY_RUN) }
        try {
            bounce()
            Thread.sleep(6_000)
            assertTrue("The cookie went though the engine only watched", cookieOfTracker(0))
        } finally {
            onMain { settings.setBounceTrackingProtectionMode(mode) }
        }
    }

    private fun url(host: String, path: String) = server.url(path).replace("127.0.0.1", host)

    /** From the start page, a link the page follows by itself goes through the tracker. */
    private fun bounce() {
        pages["/start"] = "<title>start</title><script>setTimeout(() => { location.href = '${url(tracker, "/bounce")}' }, 2000)</script>"
        pages["/bounce"] = "bounce:jrny_bounce=$run:" + url(destination, "/land")
        onMain { tab.load(url(start, "/start")) }
        await("landed", timeoutMs = 20_000) { tab.title == "landed" && !tab.isLoading }
        // The engine counts the bounce once the person has stayed a moment.
        Thread.sleep(2_000)
    }

    /** Whether the tracker, opened by itself, still gets its cookie. Each [look] is a new address. */
    private fun cookieOfTracker(look: Int): Boolean {
        val path = "/echo$look"
        pages[path] = "echo-cookies"
        onMain { tab.load(url(tracker, path)) }
        await("tracker opened", timeoutMs = 20_000) { tab.title.startsWith("cookies:") && tab.url?.contains(path) == true && !tab.isLoading }
        return onMain { tab.title }.contains("jrny_bounce=$run")
    }
}
