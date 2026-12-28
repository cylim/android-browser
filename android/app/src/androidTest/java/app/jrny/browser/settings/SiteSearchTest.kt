package app.jrny.browser.settings

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A site's own search engine (SPEC, "Browsing features"): Settings offers it while the shown page
 * names an OpenSearch description, fetches it only on the person's tap, and adds it only once the
 * person has checked it in the dialog.
 */
@RunWith(AndroidJUnit4::class)
class SiteSearchTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private lateinit var browser: BrowserState
    private var before: Settings? = null

    @After
    fun restore() {
        before?.let { kept -> compose.runOnUiThread { browser.updateSettings { kept } } }
    }

    private fun shownTab(): Tab {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        compose.waitUntil(10_000) { browser.active.value != null }
        val saved = browser.active.value!!.selected
        var tab: Tab? = null
        compose.runOnUiThread {
            before = browser.settings.value
            tab = browser.tabFor(saved)
        }
        return tab!!
    }

    @Test
    fun settingsOffersThePagesOwnSearchAndAddsItOnlyOnceThePersonSaysSo() {
        // The description names the server's own site, which only the running server knows.
        val pages = mutableMapOf(
            "/plain" to "<title>plain</title>",
            "/wiki" to "<title>wiki</title><link rel='search' type='application/opensearchdescription+xml' title='Wiki' href='/opensearch.xml'>",
        )
        TestServer(pages).use { server ->
            val host = android.net.Uri.parse(server.url("/")).host!!
            val template = "https://$host/w/search?q=%s"
            pages["/opensearch.xml"] = """<OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/"><ShortName>Wiki</ShortName>
                <Url type="text/html" template="https://$host/w/search?q={searchTerms}"/></OpenSearchDescription>"""
            fun described() = server.requests.count { it.first == "/opensearch.xml" }
            val tab = shownTab()
            // A page that names none: no row.
            compose.runOnUiThread { tab.load(server.url("/plain")) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "plain" }
            openSettings()
            compose.waitForIdle()
            Thread.sleep(500)
            compose.onNodeWithTag("engine-add-site").assertDoesNotExist()
            compose.onNodeWithTag("close-panel").performClick()

            compose.runOnUiThread { tab.load(server.url("/wiki")) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "wiki" }
            openSettings()
            compose.waitUntil(10_000) { compose.onAllNodesWithTagCount("engine-add-site") == 1 }
            // Asking the page fetched nothing yet.
            assertEquals(0, described())
            compose.onNodeWithTag("engine-add-site").performScrollTo().assertTextEquals("Add Wiki, the search of $host").performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithTagCount("custom-search-dialog") == 1 }
            assertEquals(1, described())
            compose.onNodeWithTag("custom-search-address").assertTextContains(template)
            // Nothing is kept until the person says so.
            assertEquals(before!!.customSearches, browser.settings.value.customSearches)
            compose.onNodeWithTag("custom-search-use").performClick()
            compose.waitUntil(5_000) { browser.settings.value.customSearches.any { it.searchTemplate == template } }
            // The site has its engine now, so the row goes.
            compose.onNodeWithTag("engine-add-site").assertDoesNotExist()
        }
    }

    @Test
    fun aPrivateTabsPageIsNeverOffered() {
        shownTab()
        var offered: SiteSearch? = SiteSearch("x", { "X" }, { null })
        compose.runOnUiThread {
            val profile = browser.activeProfile.value!!
            browser.openPrivateTab(profile)
        }
        compose.waitUntil(10_000) { browser.active.value?.selected?.isPrivate == true }
        compose.runOnUiThread {
            val private = browser.active.value!!.selected
            browser.tabFor(private)
            offered = browser.siteSearch(private)
        }
        assertNull(offered)
    }

    private fun openSettings() {
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
