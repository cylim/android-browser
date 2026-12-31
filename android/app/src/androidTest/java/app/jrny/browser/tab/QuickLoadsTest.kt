package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The person asks for a page while another is on its way. The engine can still bring the first
 * one, once it moves to a process of its own site, and it then drops the second. The Tab asks for
 * the second again (SPEC, "Browsing features").
 */
@RunWith(AndroidJUnit4::class)
class QuickLoadsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withTab(profile: String, use: (Tab) -> Unit) {
        val tab = TestPages.onMain { Tab(context, WebProfile.of(ProfileId(profile))) }
        try {
            use(tab)
        } finally {
            TestPages.onMain { tab.destroy() }
        }
    }

    /** What the engine reports when it loses the second page, in the order GitHub's log had it. */
    @Test
    fun aPageLostToTheOneBeforeLoadsAgain() = withTab("test-quick-lost") { tab ->
        val first = "http://127.0.0.1:9/first"
        val second = TestPages.page("<title>second</title>")
        TestPages.onMain {
            val session = tab.session
            val progress = session.progressDelegate!!
            tab.load(first)
            progress.onPageStart(session, first)
            tab.load(second)
            session.stop()
            progress.onPageStop(session, false)
            progress.onPageStart(session, second)
            assertEquals("the address while the second page loads", second, tab.url)
            session.navigationDelegate!!.onLocationChange(session, first, mutableListOf(), false)
            progress.onPageStop(session, true)
        }
        TestPages.await("the second page", 15_000) { !tab.isLoading && tab.title == "second" }
    }

    /** The last page asked for brought none, so a page that arrives later by itself stays. */
    @Test
    fun aPageThatArrivesAfterTheLastOneEndedStays() = withTab("test-quick-ended") { tab ->
        val first = "http://127.0.0.1:9/first"
        val second = "http://127.0.0.1:9/second"
        TestPages.onMain {
            val session = tab.session
            val progress = session.progressDelegate!!
            tab.load(first)
            progress.onPageStart(session, first)
            tab.load(second)
            session.stop()
            progress.onPageStop(session, false)
            progress.onPageStart(session, second)
            progress.onPageStop(session, false)
            assertEquals("the address once neither page came", null, tab.url)
            session.navigationDelegate!!.onLocationChange(session, first, mutableListOf(), false)
            assertEquals("the address of the page that arrived", first, tab.url)
        }
    }

    /**
     * A page keeps starting a load that brings no page. It must not keep the address the person
     * typed over its own content once their load is gone.
     */
    @Test
    fun aPageThatStartsTheSameLoadAgainCantKeepTheTypedAddress() = withTab("test-quick-spoof") { tab ->
        val pages = "http://127.0.0.1:9/nothing"
        val typed = "http://127.0.0.1:9/typed"
        TestPages.onMain {
            val session = tab.session
            val progress = session.progressDelegate!!
            progress.onPageStart(session, pages)
            tab.load(typed)
            session.stop()
            progress.onPageStop(session, false)
            assertEquals("the address while the typed page is asked for", typed, tab.url)
            progress.onPageStart(session, pages)
            progress.onPageStop(session, false)
            assertEquals("the address after the page's own load ended again", null, tab.url)
        }
    }

    /** The shown page changes its own address to the one it was going to, while the person's page is asked for. */
    @Test
    fun aMoveWithinThePageDoesntAskForThePersonsPageAgain() = withTab("test-quick-move") { tab ->
        val first = "http://127.0.0.1:9/first"
        TestPages.onMain {
            val session = tab.session
            val progress = session.progressDelegate!!
            tab.load(first)
            progress.onPageStart(session, first)
            tab.load("http://127.0.0.1:9/second")
            session.stop()
            progress.onPageStop(session, false)
            session.navigationDelegate!!.onLocationChange(session, first, mutableListOf(), false)
            assertEquals("a load asked for again would show its own address", first, tab.url)
        }
    }

    /** Two pages with the engine itself, the second page asked for at many moments of the first one's load. */
    @Test
    fun theLastPageAskedForIsTheOneThatShows() = TestServer(
        mapOf("/first" to "<title>first</title>", "/second" to "<title>second</title>"), loopback = true,
    ).use { server ->
        // At a first start the loads wait for the content blocker, longer than a round does.
        withTab("test-quick-loads") { tab ->
            TestPages.onMain { tab.load(server.url("/first")) }
            TestPages.await("the first start", 60_000) { !tab.isLoading && tab.title == "first" }
        }
        val port = server.url("/").substringAfterLast(':').removeSuffix("/")
        val lost = (0 until 24).mapNotNull { round ->
            var shown = ""
            withTab("test-quick-loads") { tab ->
                // A site of its own each time, so the engine needs another process for it.
                TestPages.onMain { tab.load("http://first$round.localhost:$port/first") }
                Thread.sleep(round * 15L)
                TestPages.onMain { tab.load("http://second$round.localhost:$port/second") }
                runCatching { TestPages.await("the second page", 6_000) { !tab.isLoading && tab.title == "second" } }
                shown = TestPages.onMain { "$round: '${tab.title}' at ${tab.url}, loading ${tab.isLoading}" }
            }
            shown.takeIf { "'second'" !in it }
        }
        assertEquals("rounds that showed the first page or none", emptyList<String>(), lost)
    }
}
