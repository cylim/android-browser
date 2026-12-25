package app.jrny.browser.handoff

import app.jrny.browser.TestPages.settle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionHost
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A tapped link to another site that an app opens loads in the Tab, and the bar under the page
 * offers the app (SPEC, "Links to other apps"). TestLinkApp stands in for the app; its site
 * doesn't exist, so the Tab shows an error page for it.
 */
@RunWith(AndroidJUnit4::class)
class WebAppLinkTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()
    private var shown by mutableStateOf<Tab?>(null)

    @After
    fun destroy() = TestPages.onMain { tabs.forEach(Tab::destroy) }

    @Test
    fun aTappedLinkThatAnAppOpensOffersTheAppAlsoInAPrivateTab() {
        approve()
        compose.setContent { shown?.let { key(it) { SessionHost(it.session) } } }
        val linkTo = "https://$SITE/video"
        TestServer(mapOf("/from" to "<title>from</title><a href='$linkTo' style='display:block;width:100vw;height:100vh'>video</a>")).use { from ->
            for (profile in listOf(WebProfile.of(ProfileId("test-app-links")), WebProfile.privateOf(ProfileId("test-app-links"), 1))) {
                val tab = TestPages.onMain { Tab(context, profile).also { tabs += it; shown = it } }
                TestPages.onMain { tab.load(from.url("/from")) }
                TestPages.await("link page") { tab.title == "from" && !tab.isLoading }
                assertNull("no offer before the tap", TestPages.onMain { tab.handoff })
                tapUntil(tab, linkTo)
                // The Tab goes to the link, and the bar offers the app: nothing leaves without "Open".
                awaitOffer(tab, linkTo, profile.name)
            }
        }
    }

    @Test
    fun aTappedLinkThatRedirectsToTheAppsSiteOrLosesATrackingParameterOffersTheApp() {
        approve()
        compose.setContent { shown?.let { key(it) { SessionHost(it.session) } } }
        val linkTo = "https://$SITE/video"
        val pages = mapOf(
            "/redirect" to "redirect:$linkTo",
            "/through-redirect" to "<title>from</title><a href='/redirect' style='display:block;width:100vw;height:100vh'>video</a>",
            "/with-tracking" to "<title>from</title><a href='$linkTo?fbclid=abc' style='display:block;width:100vw;height:100vh'>video</a>",
        )
        TestServer(pages).use { from ->
            for (page in listOf("/through-redirect", "/with-tracking")) {
                val tab = TestPages.onMain { Tab(context, WebProfile.of(ProfileId("test-app-links"))).also { tabs += it; shown = it } }
                TestPages.onMain { tab.load(from.url(page)) }
                TestPages.await("link page") { tab.title == "from" && !tab.isLoading }
                tapUntil(tab, linkTo)
                awaitOffer(tab, linkTo, page)
            }

            // An address the person typed that redirects there is theirs to open here: no offer.
            val tab = TestPages.onMain { Tab(context, WebProfile.of(ProfileId("test-app-links"))).also { tabs += it; shown = it } }
            TestPages.onMain { tab.load(from.url("/redirect")) }
            TestPages.await("redirected") { tab.url == linkTo && !tab.isLoading }
            settle(compose, 500)
            assertNull("no offer for a typed address", TestPages.onMain { tab.handoff })
        }
    }

    /** Taps the page until the Tab goes to [address]: a page that has only just loaded may not take touches yet, and a person would tap again. */
    private fun tapUntil(tab: Tab, address: String) {
        repeat(5) {
            if (TestPages.onMain { tab.url } != address) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { TestPages.await("followed", 3_000) { tab.url == address } }
            }
        }
    }

    private fun awaitOffer(tab: Tab, address: String, where: String) {
        try {
            TestPages.await("the app offered") { tab.url == address && !tab.isLoading && tab.handoff?.appName(context) == "Test link app" }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} in $where, but the Tab has " + TestPages.onMain { "url=${tab.url} loading=${tab.isLoading} handoff=${tab.handoff?.appName(context)}" })
        }
    }
}
