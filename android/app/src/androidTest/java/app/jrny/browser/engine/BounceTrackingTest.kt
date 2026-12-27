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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * The engine only records a site that redirected the person on without being touched, as
 * Firefox for Android does, and uBlock Origin stops a redirect through a tracker its lists name
 * (SPEC, "Bounce tracking"). Three names for [TestServer] on 127.0.0.1, new on each run, stand
 * for the page the person was on, the tracker and where the tracker sends them.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class BounceTrackingTest {
    /** The engine would purge every second instead of every hour, so a purge shows within the test. */
    @get:Rule
    val purge = PurgeBounceTrackersAtOnce()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val run = System.nanoTime()
    private val start = "okapi-start-$run.test"
    private val tracker = "okapi-tracker-$run.test"
    private val destination = "okapi-destination-$run.test"

    /** On Peter Lowe's list, which uBlock Origin uses by default. */
    private val listed = "doubleclick.net"
    /** The server reads its pages on each request, so a test adds those that need its port. */
    private val pages = java.util.concurrent.ConcurrentHashMap(mapOf("/land" to "<title>landed</title>"))
    private val server = TestServer(pages, loopback = true)
    private lateinit var tab: Tab

    @Before
    fun names() {
        PurgeBounceTrackersAtOnce.setAndWait("network.dns.localDomains", "$start,$tracker,$destination,$listed")
        onMain { tab = Tab(context, WebProfile.of(ProfileId("test-bounce-$run"))) }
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
    fun okapiOnlyRecordsABounceTrackerSoItKeepsItsCookie() {
        val mode = onMain { Engine.runtime(context).settings.contentBlocking.bounceTrackingProtectionMode }
        assertEquals(ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED_DRY_RUN, mode)
        bounce()
        // Purging, the engine takes the cookie within seconds here (purgingWouldTakeTheTrackersCookie).
        Thread.sleep(6_000)
        assertTrue("The tracker lost its cookie though the engine only records", cookieOfTracker(0))
    }

    /** What the first test would see if the engine purged: it holds the test to a real purge. */
    @Test
    fun purgingWouldTakeTheTrackersCookie() {
        val settings = onMain { Engine.runtime(context).settings.contentBlocking }
        val mode = onMain { settings.bounceTrackingProtectionMode }
        onMain { settings.setBounceTrackingProtectionMode(ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED) }
        try {
            // The runtime hands the mode to the engine on its own thread: the bounce must come after it.
            PurgeBounceTrackersAtOnce.awaitPref(MODE_PREF, ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED)
            bounce()
            var look = 0
            val deadline = System.currentTimeMillis() + 30_000
            while (cookieOfTracker(look++)) {
                assertTrue("The tracker kept its cookie", System.currentTimeMillis() < deadline)
                Thread.sleep(1_000)
            }
        } finally {
            onMain { settings.setBounceTrackingProtectionMode(mode) }
            PurgeBounceTrackersAtOnce.awaitPref(MODE_PREF, mode)
        }
    }

    /**
     * A redirect through a tracker on uBlock Origin's lists never reaches it, so it sets no
     * cookie. The tracker on no list is reached on each try: uBlock Origin may need a few seconds
     * after the first install to read its lists.
     */
    @Test
    fun uBlockOriginStopsARedirectThroughATrackerOnItsLists() {
        val deadline = System.currentTimeMillis() + 60_000
        var n = 0
        do {
            check(System.currentTimeMillis() < deadline) { "Every redirect for 60 s reached the listed tracker" }
            n++
            pages["/go$n"] = "redirect:" + url(listed, "/bounce$n")
            pages["/bounce$n"] = "bounce:jrny_listed=$run:" + url(destination, "/land")
            pages["/control$n"] = "redirect:" + url(tracker, "/plain$n")
            pages["/plain$n"] = "<title>plain</title>"
            onMain { tab.load(url(start, "/control$n")) }
            await("the tracker on no list", timeoutMs = 20_000) { tab.title == "plain" && !tab.isLoading }
            onMain { tab.load(url(start, "/go$n")) }
            // Blocked, the Tab shows uBlock Origin's page that says so instead of the destination.
            await("the redirect", timeoutMs = 20_000) { !tab.isLoading && tab.url?.contains("/go$n") != true }
        } while (server.requests.any { it.first == "/bounce$n" })
    }

    private companion object {
        const val MODE_PREF = "privacy.bounceTrackingProtection.mode"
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
