package app.jrny.browser.tab

import app.jrny.browser.closeKeyboard
import app.jrny.browser.patientActivityRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.library.HistoryRange
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A link to a page the Profile has in its history shows in the visited color, and only in that
 * Profile (SPEC, "Browsing features"). Pages can't read whether a link is visited, so the test
 * reads the color off the screen: each test page is one link that fills it, blue, or red once
 * visited.
 */
@RunWith(AndroidJUnit4::class)
class VisitedLinksTest {
    @get:Rule
    val compose = patientActivityRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val server = TestServer(
        (1..5).flatMap { n ->
            listOf(
                "/links$n" to "<title>links$n</title><style>html,body{margin:0;height:100%}" +
                    "a{display:block;height:100%;color:rgb(0,0,255);background-color:rgb(0,0,255)}" +
                    "a:visited{color:rgb(255,0,0);background-color:rgb(255,0,0)}</style><a href=\"/target$n\">target</a>",
                "/target$n" to "<title>target$n</title><p>The page a link leads to.</p>",
            )
        }.toMap() + mapOf(
            "/target6" to "<title>target6</title><p>The page a link leads to.</p>",
            "/links6" to "<title>links6</title><style>html,body{margin:0;height:100%}" +
                "a{display:block;height:100%;color:rgb(0,0,255);background-color:rgb(0,0,255)}" +
                "a:visited{color:rgb(255,0,0);background-color:rgb(255,0,0)}</style><a href=\"/target6\">target</a>",
            "/form6" to "<title>form6</title><style>body{margin:0}a{display:block;height:200px}</style>" +
                "<a href=\"/target6\">target</a><textarea id=\"note\"></textarea><input type=\"password\" id=\"secret\"><div style=\"height:6000px\"></div>",
        ),
    )
    private lateinit var browser: BrowserState
    private lateinit var personal: Profile

    @Before
    fun setUp() {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
        // Its Tabs come from the database a moment later, right after the app starts.
        await("the Active Profile's Tabs") { browser.active.value != null }
        personal = onMain { browser.activeProfile.value!! }
    }

    @After
    fun cleanUp() {
        server.close()
        onMain {
            browser.switchTo(browser.profiles.value.first { it.id == personal.id })
            browser.profiles.value.filter { it.name == WORK }.forEach { browser.delete(it) }
        }
        await("Work deleted") { browser.profiles.value.none { it.name == WORK } }
    }

    private fun shown(): Tab {
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.let(browser::tabFor) }
            tab != null
        }
        return tab!!
    }

    /** The Tabs [open] opened. */
    private val opened = mutableListOf<TabId>()

    /** Opens [path] in a new Tab of the Active Profile, shown, and waits for it to load. */
    private fun open(path: String): Tab {
        // Where a test just closed a Tab, one that was open already shows for a moment before the new one.
        val before = onMain { browser.active.value!!.tabs.map { it.id } }
        onMain { browser.openTab(browser.active.value!!.profile) }
        await("a new Tab") { browser.active.value?.selected?.id.let { it != null && it !in before } }
        opened += onMain { browser.active.value!!.selected.id }
        closeKeyboard()
        return shown().also { pages += it; load(it, path) }
    }

    /** The Tabs [open] opened, whose pages may still be open. */
    private val pages = mutableListOf<Tab>()

    private fun load(tab: Tab, path: String) {
        onMain { tab.load(server.url(path)) }
        loaded(tab, path)
    }

    /** Waits until the Active Profile's history has [path]: the visit is written after the page loads. */
    private fun recorded(path: String) {
        await("$path in the history") { browser.visits.value.any { it.url == server.url(path) } }
    }

    private fun loaded(tab: Tab, path: String) {
        val title = path.removePrefix("/")
        runCatching { await(title, 20_000) { !tab.isLoading && tab.title == title } }
            .getOrElse { throw AssertionError("wanted '$title', title is '${onMain { tab.title }}'", it) }
    }

    /**
     * "visited" when the middle of [tab]'s page is red, "not visited" when blue, else what it is.
     * The engine draws it for the test, as for a Tab's picture: a screenshot of a Private Tab is black.
     */
    private fun color(tab: Tab): String = color { tab }

    /** As [color] of the Tab [tab] gives at the time it looks: a Tab may load again under a new session. */
    private fun color(tab: () -> Tab): String {
        compose.waitForIdle()
        val looked = tab()
        val drawn = java.util.concurrent.LinkedBlockingQueue<Result<android.graphics.Bitmap?>>()
        onMain {
            val view = SessionViews.viewOf(looked.session)
            if (view == null) drawn += Result.success(null) else view.capturePixels().accept({ drawn += Result.success(it) }, { drawn += Result.failure(it ?: Exception()) })
        }
        val result = drawn.poll(5, java.util.concurrent.TimeUnit.SECONDS) ?: return "not drawn in time"
        val shot = result.getOrElse { return "not drawn: $it" } ?: return "not shown"
        val pixel = shot.getPixel(shot.width / 2, shot.height / 2)
        shot.recycle()
        val (r, g, b) = Triple(pixel shr 16 and 0xff, pixel shr 8 and 0xff, pixel and 0xff)
        return when {
            r > 200 && g < 60 && b < 60 -> VISITED
            b > 200 && r < 60 && g < 60 -> NOT_VISITED
            else -> "#%02x%02x%02x".format(r, g, b)
        }
    }

    private fun awaitColor(tab: Tab, wanted: String) = awaitColor({ tab }, wanted)

    private fun awaitColor(tab: () -> Tab, wanted: String) {
        val end = System.currentTimeMillis() + 10_000
        var seen = color(tab)
        while (seen != wanted) {
            if (System.currentTimeMillis() > end) throw AssertionError("wanted $wanted, the link is $seen")
            Thread.sleep(200)
            seen = color(tab)
        }
    }

    /** The color stays [wanted] for 2 seconds, time for an answer the engine waited for to arrive. */
    private fun staysColor(tab: Tab, wanted: String) = staysColor({ tab }, wanted)

    private fun staysColor(tab: () -> Tab, wanted: String) {
        awaitColor(tab, wanted)
        repeat(10) {
            Thread.sleep(200)
            assertEquals(wanted, color(tab))
        }
    }

    @Test
    fun aLinkShowsAsVisitedOnceItsPageIsInTheProfilesHistory() {
        staysColor(open("/links1"), NOT_VISITED)
        // The engine may not be told of the visit while another Profile has a page open: then a
        // page shows it once it loads, and no page of the site shows the link meanwhile.
        onMain { browser.closeTab(opened.removeAt(opened.lastIndex)) }
        open("/target1")
        recorded("/target1")
        awaitColor(open("/links1"), VISITED)

        // Once the history is cleared, no more, though pages that showed the link are still
        // open: the engine keeps a link's color while a page that shows it is open. One Tab in
        // the background shows the link, and another has it behind Back.
        val background = onMain { browser.active.value!!.selected.id }
        val behindBack = open("/links1")
        awaitColor(behindBack, VISITED)
        load(behindBack, "/target1")
        val sessions = onMain { pages.map { it.session } }
        onMain { browser.clearHistory(personal, HistoryRange.Everything) }
        await("the history cleared") { browser.visits.value.isEmpty() }
        // The pages of the Profile end and load again, so no page keeps the color. That they
        // ended is asserted after the color, so a run without it fails on what a person sees.
        val ended = runCatching { await("the open pages ended", 20_000) { sessions.none { it.isOpen } } }
        val fresh = open("/links1")
        staysColor(fresh, NOT_VISITED)
        ended.getOrThrow()
        // The Tab in the background, shown again, has its page back without the color.
        onMain { browser.selectTab(personal, background) }
        await("the Tab in the background shown") { browser.active.value?.selected?.id == background }
        staysColor({ shown() }, NOT_VISITED)
    }

    /**
     * Clearing the last hour of history, twice in a row, loads the Profile's open pages again
     * without the visited color, in a background Tab, the shown Tab and a Custom Tab alike. A
     * page keeps what was typed into it a moment before and where it was scrolled, and loses its
     * Back pages (SPEC, "Clear browsing data").
     */
    @Test
    fun clearingHistoryKeepsTypedTextAndScrollButNeitherBackNorTheColor() {
        open("/target6")
        recorded("/target6")
        onMain { browser.closeTab(opened.removeAt(opened.lastIndex)) }
        // The form's Tab has the link behind Back, and another Tab shows it.
        val form = open("/links6")
        awaitColor(form, VISITED)
        load(form, "/form6")
        val typed = "half a comment, typed just now"
        runInPage(form, "document.getElementById('note').value = '$typed'; document.getElementById('note').dispatchEvent(new Event('input', {bubbles: true})); window.scrollTo(0, 1500); true")
        inPage(form, "scrolled", "window.scrollY") { it?.toDoubleOrNull()?.let { y -> y >= 1400 } == true }
        val other = open("/links6")
        awaitColor(other, VISITED)
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        app.jrny.browser.window.TestCustomTabClient.start(context, server.url("/links6"), false)
        fun window() = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
            .filterIsInstance<app.jrny.browser.window.CustomTabActivity>().firstOrNull()?.pages
        await("the Custom Tab's page", 20_000) { window()?.tab?.let { it.title == "links6" && !it.isLoading } == true }
        try {
            staysColor({ onMain { window()!!.tab } }, VISITED)
            // Right after typing: the engine describes a page by itself only every 10 seconds.
            onMain {
                browser.clearHistory(personal, HistoryRange.LastHour)
                browser.clearHistory(personal, HistoryRange.LastHour)
            }
            await("the history cleared") { browser.visits.value.none { it.url == server.url("/target6") } }
            await("the Custom Tab loaded again", 20_000) { window()?.tab?.let { it.title == "links6" && !it.isLoading } == true }
            staysColor({ onMain { window()!!.tab } }, NOT_VISITED)
        } finally {
            onMain {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<app.jrny.browser.window.CustomTabActivity>().forEach { it.finish() }
            }
        }
        await("the browser window back") { browser.active.value?.selected?.id == opened.last() }
        staysColor({ shown() }, NOT_VISITED)
        val formId = opened[opened.size - 2]
        onMain { browser.selectTab(personal, formId) }
        await("the form's Tab shown") { browser.active.value?.selected?.id == formId }
        val back = shown()
        loaded(back, "/form6")
        inPage(back, "the typed text back", "document.getElementById('note').value") { it == "\"$typed\"" }
        inPage(back, "scrolled where it was", "window.scrollY") { it?.toDoubleOrNull()?.let { y -> y >= 1400 } == true }
        assertEquals(false, onMain { back.canGoBack })
    }

    /**
     * Text typed a moment before the clear comes back too: the engine describes a page by itself
     * only every 10 seconds, so the clear asks it to describe the page first.
     */
    @Test
    fun textTypedJustBeforeAHistoryClearComesBack() {
        val form = open("/form6")
        Thread.sleep(500)
        runInPage(form, "for (const [id, text] of [['note', 'typed a moment ago'], ['secret', 'hunter2']]) { const field = document.getElementById(id); field.value = text; field.dispatchEvent(new Event('input', {bubbles: true})) } true")
        val session = onMain { form.session }
        onMain { browser.clearHistory(personal, HistoryRange.Everything) }
        await("the page ended", 20_000) { !session.isOpen }
        loaded(form, "/form6")
        inPage(form, "the typed text back", "document.getElementById('note').value") { it == "\"typed a moment ago\"" }
        // A password never comes back, as the dialog says.
        assertEquals("\"\"", runInPage(form, "document.getElementById('secret').value"))
    }

    /**
     * With cookies cleared too, the page comes from the site again, signed out, so the engine's
     * cache can't show what it showed signed in. Text typed into it still comes back, as the
     * dialog says: the engine fills the form in from the Tab's description on that load too.
     */
    @Test
    fun aClearWithCookiesLoadsTheFormFromTheSiteWithWhatWasTyped() {
        val form = open("/form6")
        Thread.sleep(500)
        runInPage(form, "const field = document.getElementById('note'); field.value = 'typed before the clear'; field.dispatchEvent(new Event('input', {bubbles: true})); true")
        val asked = server.requests.count { it.first == "/form6" }
        val session = onMain { form.session }
        onMain { browser.clearBrowsingData(personal, setOf(app.jrny.browser.BrowsingData.History, app.jrny.browser.BrowsingData.Cookies)) }
        await("the page ended", 20_000) { !session.isOpen }
        await("the page asked of the site again", 20_000) { server.requests.count { it.first == "/form6" } > asked }
        loaded(form, "/form6")
        inPage(form, "the typed text back", "document.getElementById('note').value") { it == "\"typed before the clear\"" }
        // It stays: no later load takes it.
        Thread.sleep(2_000)
        assertEquals("\"typed before the clear\"", runInPage(form, "document.getElementById('note').value"))
    }

    /** Waits up to 15 seconds for [script]'s result in [tab]'s page to pass [check]. */
    private fun inPage(tab: Tab, what: String, script: String, check: (String?) -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        var seen = runCatching { runInPage(tab, script) }.getOrNull()
        while (!check(seen)) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what: the page gives $seen")
            Thread.sleep(200)
            seen = runCatching { runInPage(tab, script) }.getOrNull()
        }
    }

    @Test
    fun aLinkVisitedInOneProfileNeverShowsAsVisitedInAnother() {
        // Work shows a link before Personal visits its page, and then after.
        onMain { browser.create(WORK, ProfileLook()) }
        await("Work's Tabs shown") { browser.active.value?.profile?.name == WORK }
        val work = onMain { browser.active.value!!.profile }
        val before = open("/links2")
        staysColor(before, NOT_VISITED)

        onMain { browser.switchTo(personal) }
        // The window's Tabs follow the Active Profile a moment later: wait for them, or the new
        // Tab would open in Work.
        await("Personal's Tabs shown") { browser.active.value?.profile?.id == personal.id }
        // Work has a page open, so the engine isn't told of the visit: Personal's pages show it
        // once they load.
        open("/target2")
        recorded("/target2")
        awaitColor(open("/links2"), VISITED)

        // The page Work kept open learns nothing of Personal's visit, nor does one Work opens now.
        onMain { browser.switchTo(work) }
        await("Work's Tabs shown") { browser.active.value?.profile?.id == work.id }
        // The Tab Work shows at each look: switching Profiles may load it again.
        staysColor({ shown() }, NOT_VISITED)
        staysColor(open("/links2"), NOT_VISITED)
    }

    @Test
    fun aPrivateTabNeitherLearnsNorTellsWhichLinksAreVisited() {
        // Personal has visited target3.
        open("/target3")
        recorded("/target3")
        awaitColor(open("/links3"), VISITED)

        onMain { browser.openPrivateTab(personal) }
        val private = shown()
        load(private, "/links3")
        staysColor(private, NOT_VISITED)
        // What the Private Tab visits shows as visited neither there nor in Personal.
        load(private, "/target4")
        load(private, "/links4")
        staysColor(private, NOT_VISITED)
        onMain { browser.leavePrivateTabs(personal) }
        staysColor(open("/links4"), NOT_VISITED)
    }

    @Test
    fun aCustomTabShowsItsProfilesVisitsAsATabDoes() {
        open("/target5")
        recorded("/target5")
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        // Without a Site Rule it opens in the Active Profile, Personal.
        app.jrny.browser.window.TestCustomTabClient.start(context, server.url("/links5"), false)
        fun window() = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
            .filterIsInstance<app.jrny.browser.window.CustomTabActivity>().firstOrNull()?.pages
        await("the Custom Tab's page", 20_000) { window()?.tab?.let { it.title == "links5" && !it.isLoading } == true }
        try {
            staysColor({ onMain { window()!!.tab } }, VISITED)
        } finally {
            onMain {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<app.jrny.browser.window.CustomTabActivity>().forEach { it.finish() }
            }
        }
    }

    private companion object {
        const val WORK = "Work"
        const val VISITED = "visited"
        const val NOT_VISITED = "not visited"
    }
}
