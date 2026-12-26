package app.jrny.browser.tab

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Clearing a site's cookies and site data from one Tab (SPEC, "Connection security") signs the
 * Profile's other open Tabs of that site out too: they load again, so none keeps its page from
 * before, which could write what it held back into the store.
 */
@RunWith(AndroidJUnit4::class)
class SiteDataTabsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    /** "/set" keeps a cookie and local storage; "/" says what the site keeps. */
    private val server = TestServer(
        mapOf(
            "/set" to "<title>loading</title><script>document.cookie = 'kept=1; max-age=3600'; localStorage.setItem('kept', '1'); document.title = 'set'</script>",
            "/" to "<title>loading</title><script>" +
                "document.title = (document.cookie.includes('kept=1') ? 'cookie' : 'no cookie') + ', ' + (localStorage.getItem('kept') ? 'storage' : 'no storage')</script>",
            "/b" to "<title>loading</title><script>document.title = document.cookie.includes('kept=1') ? 'signed in' : 'signed out'</script>",
        ),
    )
    private lateinit var browser: BrowserState

    @Before
    fun setUp() {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
    }

    @After
    fun cleanUp() = server.close()

    private fun open(url: String): Tab {
        compose.runOnUiThread { browser.openIncomingLink(url) }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor) }
            tab != null
        }
        Espresso.closeSoftKeyboard()
        return tab!!
    }

    private fun awaitTitle(tab: Tab, title: String) =
        runCatching { await(title, 20_000) { !tab.isLoading && tab.title == title } }
            .getOrElse { throw AssertionError("wanted '$title', title is '${onMain { tab.title }}'", it) }

    @Test
    fun clearingASitesDataSignsTheProfilesOtherTabsOfTheSiteOut() {
        val first = open(server.url("/set"))
        awaitTitle(first, "set")
        onMain { first.load(server.url("/")) }
        awaitTitle(first, "cookie, storage")
        val second = open(server.url("/b"))
        awaitTitle(second, "signed in")

        val cleared = java.util.concurrent.atomic.AtomicReference<Boolean>()
        onMain { second.clearSiteData { cleared.set(it) } }
        await("cleared") { cleared.get() != null }
        awaitTitle(second, "signed out")
        // The Tab behind loads again too, and finds nothing kept.
        awaitTitle(first, "no cookie, no storage")
    }
}
