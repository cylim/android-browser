package app.jrny.browser.tab

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Hide cookie notices" (SPEC, "Cookie notices"), measured on local copies of the common consent
 * tools' notices ([ConsentPages]): with it on, each tool's notice is hidden, nothing in it is
 * pressed, and a page the tool held still scrolls again. With it off, for every site or for one,
 * each notice shows.
 */
@RunWith(AndroidJUnit4::class)
class CookieNoticesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = TestServer(
        ConsentPages.TOOLS.withIndex().associate { (i, tool) -> "/$i" to ConsentPages.page(tool) } + ("/own" to ConsentPages.OWN_NOTICE),
    )
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() {
        onMain { tabs.forEach(Tab::destroy) }
        server.close()
    }

    private fun tab(hidden: (SiteOrigin) -> Boolean): Tab = onMain {
        Tab(context, WebProfile.of(ProfileId("test-cookie-notices-${System.nanoTime()}")), cookieNoticesHiddenFor = hidden).also(tabs::add)
    }

    private fun show(tab: Tab, path: String, title: String) {
        onMain { tab.load(server.url(path)) }
        await("$title loads") { tab.url == server.url(path) && !tab.isLoading && tab.title == title }
    }

    /** How many of the notice's elements the person sees: those beside the article that take room on the page. */
    private fun shown(tab: Tab): Int = runInPage(
        tab,
        "[...document.body.children].filter(e => e.id !== 'article' && e.localName !== 'style' && e.getClientRects().length > 0).length",
    )!!.toInt()

    /** Waits for [condition], which asks the page and so runs off the main thread. */
    private fun until(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never $what" }
            Thread.sleep(200)
        }
    }

    private fun scrolls(tab: Tab): Boolean = runInPage(
        tab,
        "[document.documentElement, document.body].every(e => getComputedStyle(e).overflowY !== 'hidden')",
    ) == "true"

    @Test
    fun eachConsentToolsNoticeIsHiddenAndNothingInItIsPressed() {
        val tab = tab { true }
        val missed = mutableListOf<String>()
        ConsentPages.TOOLS.forEachIndexed { i, tool ->
            show(tab, "/$i", tool.name)
            // The rules arrive as the page starts; a tool's own scroll lock is lifted once its page has loaded.
            val deadline = System.currentTimeMillis() + 5_000
            while ((shown(tab) > 0 || (tool.locks && !scrolls(tab))) && System.currentTimeMillis() < deadline) Thread.sleep(200)
            if (shown(tab) > 0) missed += "${tool.name} shows"
            if (tool.locks && !scrolls(tab)) missed += "${tool.name} can't scroll"
            assertEquals("${tool.name}: nothing pressed Accept", "\"\"", runInPage(tab, "document.cookie"))
            // The mark that lets a held page scroll names no browser.
            assertEquals("${tool.name}: no okapi attribute", "false", runInPage(tab, "[...document.documentElement.attributes].some(a => a.name.indexOf('okapi') >= 0)"))
        }
        Log.i("CookieNoticesTest", "hidden ${ConsentPages.TOOLS.size - missed.count { it.endsWith("shows") }} of ${ConsentPages.TOOLS.size} consent tools")
        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun withHidingOffEveryNoticeShowsAndThePageStaysAsTheToolLeftIt() {
        val tab = tab { false }
        ConsentPages.TOOLS.forEachIndexed { i, tool ->
            show(tab, "/$i", tool.name)
            Thread.sleep(300)
            assertTrue("${tool.name} is hidden", shown(tab) > 0)
            if (tool.locks) assertEquals(tool.name, false, scrolls(tab))
        }
    }

    @Test
    fun aSiteTurnedOffShowsItsNoticeAndTheChoiceReachesTheShownPage() {
        var hide = true
        val tab = tab { hide }
        show(tab, "/0", ConsentPages.TOOLS[0].name)
        until("hidden") { shown(tab) == 0 }
        // As when the person turns it off for the site in Site settings.
        hide = false
        onMain { tab.cookieChoicesChanged() }
        until("shown again") { shown(tab) > 0 }
        hide = true
        onMain { tab.cookieChoicesChanged() }
        until("hidden again") { shown(tab) == 0 }
    }

    /** A notice the site wrote itself, on a site the EasyList Cookie List doesn't name, has none of the tools' names: it shows. */
    @Test
    fun aSitesOwnNoticeIsLeftAlone() {
        val tab = tab { true }
        show(tab, "/own", "own")
        Thread.sleep(1_000)
        assertEquals(1, shown(tab))
    }

    /**
     * A notice a site wrote itself, which the EasyList Cookie List names for that site, is hidden
     * there and the page scrolls again, but shows on another site and on the site turned off.
     * The debug build's extension names `notice.localhost` as the list names real sites.
     */
    @Test
    fun aNoticeTheListNamesForItsSiteIsHiddenThereOnly() = TestServer(
        mapOf(
            "/wall" to "<title>wall</title><style>html, body { overflow: hidden }</style>" +
                "<div id=own-consent>We use cookies $ACCEPT_BUTTON</div><div class=wall><p class=consent-text>Accept our cookies?</p></div>" +
                "<p id=article>The article</p>",
        ),
        loopback = true,
    ).use { own ->
        val port = android.net.Uri.parse(own.url("/")).port
        val listed = "http://notice.localhost:$port/wall"
        val other = "http://127.0.0.1:$port/wall"
        val hiding = tab { it.host == "notice.localhost" || it.host == "127.0.0.1" }
        fun open(tab: Tab, address: String) {
            onMain { tab.load(address) }
            await("$address loads") { tab.url == address && !tab.isLoading && tab.title == "wall" }
        }
        open(hiding, listed)
        until("the listed notice hidden") { shown(hiding) == 0 }
        until("the page scrolls") { scrolls(hiding) }
        assertEquals("nothing pressed Accept", "\"\"", runInPage(hiding, "document.cookie"))
        open(hiding, other)
        Thread.sleep(1_500)
        assertEquals("on another site", 2, shown(hiding))
        val off = tab { false }
        open(off, listed)
        Thread.sleep(1_500)
        assertEquals("with the site turned off", 2, shown(off))
    }

    private companion object {
        const val ACCEPT_BUTTON = "<button onclick=\"document.cookie='consent=yes'\">Accept</button>"
    }
}
