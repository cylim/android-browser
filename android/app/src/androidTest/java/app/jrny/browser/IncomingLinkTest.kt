package app.jrny.browser

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.tab.SavedTab
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real app receiving links from another app (SPEC, "Incoming Links"): a web link opens as a
 * new Tab in the Active Profile and offers a Move; anything else is ignored.
 */
@RunWith(AndroidJUnit4::class)
class IncomingLinkTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun tabs(): List<SavedTab> {
        compose.waitUntil(10_000) { browser().active.value != null }
        return browser().active.value!!.tabs
    }

    /**
     * Sends [address] to the running app the way another app's link does, named [app] if it
     * names itself. A web link goes as Android sends it, to whichever of Okapi's activities takes
     * it (LinkActivity); any other goes to the browser window itself, which must refuse it too.
     */
    private fun view(address: String, app: String? = null, newTab: Boolean = false) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = Uri.parse(address)
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri)
                .apply { if (uri.scheme == "http" || uri.scheme == "https") setPackage(context.packageName) else setClass(context, MainActivity::class.java) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply {
                    if (app != null) putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, app)
                    if (newTab) putExtra(android.provider.Browser.EXTRA_CREATE_NEW_TAB, true)
                },
        )
    }

    @Test
    fun anAppsNextLinkLoadsInTheTabItsLastOneOpenedUnlessItAsksForANewOne() {
        TestServer(mapOf("/a" to "<title>a</title>", "/b" to "<title>b</title>", "/c" to "<title>c</title>", "/d" to "<title>d</title>")).use { server ->
            val before = tabs().map { it.id }
            view(server.url("/a"), app = "org.example.chat")
            compose.waitUntil(10_000) { tabs().size == before.size + 1 }
            val first = tabs().single { it.id !in before }
            compose.waitUntil(15_000) { tabs().single { it.id == first.id }.title == "a" }

            // The same app's next link takes that Tab: no new one.
            view(server.url("/b"), app = "org.example.chat")
            compose.waitUntil(15_000) { tabs().single { it.id == first.id }.title == "b" }
            assertEquals(before.size + 1, tabs().size)
            compose.waitUntil(10_000) { browser().incomingLinkTab == first.id }

            // Another app, or the same one asking for a new Tab, gets a Tab of its own.
            view(server.url("/c"), app = "org.example.mail")
            compose.waitUntil(10_000) { tabs().size == before.size + 2 }
            view(server.url("/d"), app = "org.example.chat", newTab = true)
            compose.waitUntil(10_000) { tabs().size == before.size + 3 }
            assertEquals("b", tabs().single { it.id == first.id }.title)
        }
    }

    @Test
    fun aWebLinkOpensANewTabInTheActiveProfileAndOffersAMove() {
        TestServer(mapOf("/link" to "<title>linked</title>")).use { server ->
            val profile = browser().let { compose.waitUntil(10_000) { it.active.value != null }; it.active.value!!.profile }
            val before = tabs().map { it.id }

            view(server.url("/link"))

            compose.waitUntil(10_000) { tabs().size == before.size + 1 }
            val opened = tabs().single { it.id !in before }
            assertEquals(server.url("/link"), opened.url)
            assertEquals(true, opened.selected)
            assertEquals(profile.id, browser().active.value!!.profile.id)
            compose.waitUntil(10_000) { browser().incomingLinkTab == opened.id }
            // The same activity took the link: there is still one browser window.
            compose.waitUntil(15_000) { tabs().single { it.id == opened.id }.title == "linked" }
        }
    }

    @Test
    fun goBackOnADangerousSiteALinkOpenedShowsTheStartPage() {
        // A test page that Safe Browsing lists in the engine itself, so no list has to be fetched.
        val trap = "http://itisatrap.org/firefox/its-a-trap.html"
        val before = tabs().map { it.id }
        view(trap)
        compose.waitUntil(10_000) { tabs().size == before.size + 1 }
        val opened = tabs().single { it.id !in before }
        var tab: app.jrny.browser.tab.Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(opened) }
        compose.waitUntil(15_000) { !tab!!.isLoading && tab!!.url == trap && tab!!.title.isEmpty() }
        assertEquals(false, tab!!.canGoBack)

        // The page's only button, reached with the keyboard: the Tab has no page before, so the
        // button shows the Start Page.
        repeat(5) {
            if (tab!!.url == trap) {
                compose.waitForIdle()
                TestPages.pressKeys(tab!!, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ENTER)
                runCatching { compose.waitUntil(3_000) { tab!!.url != trap } }
            }
        }
        assertEquals("about:blank", tab!!.url)
    }

    @Test
    fun anythingThatIsNotAWebAddressIsIgnored() {
        val before = tabs().map { it.id }
        view("javascript:alert(1)")
        view("file:///data/data/app.jrny.browser/databases/jrny.db")
        view("content://app.jrny.browser/anything")
        view("intent://example.com/#Intent;scheme=https;end")
        // Give the intents time to arrive: the web link sent last is the one that must open.
        TestServer(mapOf("/ok" to "<title>ok</title>")).use { server ->
            view(server.url("/ok"))
            compose.waitUntil(10_000) { tabs().size == before.size + 1 }
            assertEquals(server.url("/ok"), tabs().single { it.id !in before }.url)
        }
    }

    /** Sends [intent] to the running app, as another app does. */
    private fun send(intent: Intent) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.startActivity(intent.setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test
    fun theAddressInSharedTextOpensAsAnIncomingLink() {
        TestServer(mapOf("/shared" to "<title>shared</title>")).use { server ->
            val before = tabs().map { it.id }
            send(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Look at this: ${server.url("/shared")}."))
            compose.waitUntil(10_000) { tabs().size == before.size + 1 }
            val opened = tabs().single { it.id !in before }
            assertEquals(server.url("/shared"), opened.url)
            // As any Incoming Link: it offers a Move.
            compose.waitUntil(10_000) { browser().incomingLinkTab == opened.id }
        }
    }

    @Test
    fun sharedTextAWebSearchAndASelectionAreSearchedForInNewTabs() {
        val search = "https://www.google.com/search?q="
        for ((intent, query) in listOf(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "okapi\nshare") to "okapi+share",
            Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, "okapi web search") to "okapi+web+search",
            Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT, "okapi selection") to "okapi+selection",
        )) {
            val before = tabs().map { it.id }
            send(intent)
            compose.waitUntil(10_000) { tabs().size == before.size + 1 }
            val opened = tabs().single { it.id !in before }
            assertEquals(search + query, opened.url)
            assertEquals(true, opened.selected)
            assertEquals(false, opened.isPrivate)
        }
    }

    @Test
    fun aLinkAndSharedTextFromAnotherAppOpenWithoutTheirTrackingParameters() {
        TestServer(mapOf("/link?id=7" to "<title>clean</title>", "/shared?id=8" to "<title>shared clean</title>")).use { server ->
            for ((open, path) in listOf(
                { view(server.url("/link?fbclid=1&id=7")) } to "/link?id=7",
                { send(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "See ${server.url("/shared?id=8&gclid=2")}")) } to "/shared?id=8",
            )) {
                val before = tabs().map { it.id }
                open()
                compose.waitUntil(10_000) { tabs().size == before.size + 1 }
                assertEquals(server.url(path), tabs().single { it.id !in before }.url)
                compose.waitUntil(15_000) { server.requests.any { it.first == path } }
            }
            // The site never heard of the ids.
            assertEquals(emptyList<String>(), server.requests.map { it.first }.filter { "clid" in it })
        }
    }
}
