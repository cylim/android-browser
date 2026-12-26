package app.jrny.browser

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * JavaScript on or off per site (SPEC, "JavaScript"), in the real app: a site the Profile blocks
 * shows its page without running its scripts, from the next load on, and other sites still run theirs.
 */
@RunWith(AndroidJUnit4::class)
class SiteJavaScriptTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    /** A page whose script retitles it: "static" means its script never ran. */
    private val scripted = "<title>static</title><body><p>page</p><script>document.title='scripted'</script></body>"

    /** A scripted page the back-forward cache can't keep, so Back loads it again. */
    private val keptOut = "<title>static</title><script>document.title='scripted';addEventListener('unload',()=>{})</script>"

    /** A scripted page that tells the server each time its scripts run, on a load and when the back-forward cache shows it again. */
    private val watched = "<title>static</title><script>document.title='scripted';fetch('/ran?load');" +
        "addEventListener('pageshow',e=>{if(e.persisted)fetch('/ran?shown')})</script>"

    private val blocked = TestServer(mapOf("/" to scripted, "/watched" to watched))
    private val other = TestServer(mapOf("/" to scripted, "/kept" to keptOut, "/go" to "<title>going</title><script>location.href='${blocked.url("/")}'</script>"))
    private val privateTabs = mutableListOf<Tab>()

    @After
    fun cleanUp() {
        onMain { privateTabs.forEach(Tab::destroy) }
        blocked.close()
        other.close()
    }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun shownTab(): Tab {
        compose.waitUntil(10_000) { browser().active.value != null }
        val saved = browser().active.value!!.tabs.single { it.selected }
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    private fun awaitTitle(tab: Tab, title: String) = compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }

    @Test
    fun aBlockedSiteShowsItsPageWithoutItsScriptsAndOtherSitesKeepTheirs() {
        compose.waitUntil(10_000) { browser().active.value != null }
        val profile = browser().active.value!!.profile
        val site = SiteOrigin.of(blocked.url("/"))!!
        val siteSettings = (compose.activity.application as JrnyApplication).repositories.siteSettings
        val tab = shownTab()
        try {
            compose.runOnUiThread { tab.load(blocked.url("/")) }
            awaitTitle(tab, "scripted")

            // Blocking reloads the page that shows, and its script doesn't run.
            runBlocking { siteSettings.set(profile.id, site, SiteSetting.JavaScript, false) }
            awaitTitle(tab, "static")
            Thread.sleep(1_000)
            assertEquals("static", tab.title)
            assertEquals(blocked.url("/"), tab.url)

            // Another site runs its scripts, and a script there can still send the Tab to the blocked site,
            // whose page then loads without its own.
            compose.runOnUiThread { tab.load(other.url("/")) }
            awaitTitle(tab, "scripted")
            compose.runOnUiThread { tab.load(other.url("/go")) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.url == blocked.url("/") && tab.title == "static" }
            Thread.sleep(1_000)
            assertEquals("static", tab.title)

            // Reset, the site runs its scripts again: the page reloads with them.
            runBlocking { siteSettings.reset(profile.id, site, SiteSetting.JavaScript) }
            awaitTitle(tab, "scripted")
        } finally {
            runBlocking { siteSettings.reset(profile.id, site, SiteSetting.JavaScript) }
        }
    }

    @Test
    fun backAndForwardLoadEachPageWithItsSitesChoice() {
        val site = SiteOrigin.of(blocked.url("/"))!!
        val tab = onMain {
            Tab(compose.activity, WebProfile.of(ProfileId("test-js-history")), scriptsBlockedFor = { it == site }).also { privateTabs += it }
        }
        onMain { tab.load(other.url("/kept")) }
        awaitTitle(tab, "scripted")
        onMain { tab.load(blocked.url("/")) }
        awaitTitle(tab, "static")
        onMain { tab.goBack() }
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == other.url("/kept") && tab.title == "scripted" }
    }

    @Test
    fun backAndForwardToABlockedSiteRunNoneOfItsScripts() {
        val site = SiteOrigin.of(blocked.url("/"))!!
        val tab = onMain {
            Tab(compose.activity, WebProfile.of(ProfileId("test-js-back-${System.nanoTime()}")), scriptsBlockedFor = { it == site }).also { privateTabs += it }
        }
        fun ran() = blocked.requests.count { it.first.startsWith("/ran") }
        fun awaitBlockedPage() {
            compose.waitUntil(15_000) { !tab.isLoading && tab.url == blocked.url("/watched") }
            Thread.sleep(1_500)
            assertEquals("static", onMain { tab.title })
            assertEquals(false, onMain { tab.session.settings.allowJavascript })
        }
        onMain { tab.load(other.url("/")) }
        awaitTitle(tab, "scripted")
        // Back to the blocked site, from a site whose scripts run and from a page the cache can't keep.
        for (from in listOf("/", "/kept")) {
            onMain { tab.load(blocked.url("/watched")) }
            awaitBlockedPage()
            onMain { tab.load(other.url(from)) }
            awaitTitle(tab, "scripted")
            onMain { tab.goBack() }
            awaitBlockedPage()
            // A reload of the page Back brought runs none of its scripts either.
            val loads = blocked.requests.count { it.first == "/watched" }
            onMain { tab.reload() }
            compose.waitUntil(15_000) { blocked.requests.count { it.first == "/watched" } > loads }
            awaitBlockedPage()
            // Forward to the other site runs its scripts again.
            onMain { tab.goForward() }
            compose.waitUntil(15_000) { !tab.isLoading && tab.url == other.url(from) && tab.title == "scripted" }
            assertEquals(true, onMain { tab.session.settings.allowJavascript })
            onMain { tab.goBack() }
            awaitBlockedPage()
            // From the page before it, Forward to the blocked site.
            onMain { tab.goBack() }
            compose.waitUntil(15_000) { !tab.isLoading && tab.url != blocked.url("/watched") }
            onMain { tab.goForward() }
            awaitBlockedPage()
        }
        assertEquals("the blocked site's scripts ran: ${blocked.requests.map { it.first }}", 0, ran())
    }

    @Test
    fun aPrivateTabFollowsItsProfilesBlock() {
        val site = SiteOrigin.of(blocked.url("/"))!!
        val tab = onMain {
            Tab(compose.activity, WebProfile.privateOf(ProfileId("test-js-private"), 1), scriptsBlockedFor = { it == site }).also { privateTabs += it }
        }
        onMain { tab.load(blocked.url("/")) }
        awaitTitle(tab, "static")
        Thread.sleep(1_000)
        assertEquals("static", onMain { tab.title })
        onMain { tab.load(other.url("/")) }
        awaitTitle(tab, "scripted")
    }
}
