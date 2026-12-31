package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Okapi fetches a page's icon itself (SPEC, "Site icons"). An icon on another origin is asked
 * for as the page's own image would be: with the page's origin as referrer, never its address,
 * and without the page's cookies.
 */
@RunWith(AndroidJUnit4::class)
class SiteIconRequestTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tab: Tab

    @After
    fun cleanUp() = onMain { tab.destroy() }

    @Test
    fun anIconOnAnotherOriginGetsNoCookieAndOnlyThePagesOrigin() {
        // The same host on another port: another origin, but cookies ignore the port, so the
        // page's cookie would go along with an icon request that includes cookies.
        TestServer(mapOf("/icon.png" to "<title>not an image</title>"), loopback = true).use { icons ->
            val icon = icons.url("/icon.png")
            TestServer(
                mapOf(
                    "/set" to "set-cookie:jrny_icon=${System.nanoTime()}",
                    "/page?patient=123" to "<title>page</title><link rel=\"icon\" href=\"$icon\">",
                ),
                loopback = true,
            ).use { site ->
                tab = onMain { Tab(context, WebProfile.of(ProfileId("test-icon-${System.nanoTime()}"))) }
                onMain { tab.load(site.url("/set")) }
                await("cookie set") { !tab.isLoading && tab.title == "cookie set" }
                onMain { tab.load(site.url("/page?patient=123")) }
                await("icon asked for", timeoutMs = 20_000) { icons.requests.isNotEmpty() }

                assertEquals("/icon.png" to "", icons.requests.first())
                assertEquals("/icon.png" to site.url("/"), icons.referrers.first())
            }
        }
    }
}
