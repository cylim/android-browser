package app.jrny.browser.notify

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The icon of a site's notification is fetched with nothing of any Profile (SPEC, "Web
 * notifications"): no cookie the site set in a Profile or on an icon, no cached copy that a
 * second Profile's icon would ask about again, and no redirect followed.
 */
@RunWith(AndroidJUnit4::class)
class SiteNotificationIconFetchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = TestServer(
        mapOf(
            "/sign-in" to "set-cookie:account=ana",
            // An icon that sets a cookie of its own, as a tracker's does, and sends on elsewhere.
            "/jump" to "bounce:tracker=1:/landed",
            "/landed" to "<title>landed</title>",
            // An icon with an ETag, which a kept copy would send back.
            "/tagged" to "ranged:icon.png:not an image",
        ),
        loopback = true,
    )
    private val site = SiteOrigin.of(server.url("/"))!!
    private var tab: Tab? = null

    @After
    fun cleanUp() {
        onMain { tab?.destroy() }
        server.close()
    }

    /** On the main thread, as SiteNotifications asks. */
    private fun fetch(path: String) = runBlocking(Dispatchers.Main) { SiteNotificationIcon.load(context, server.url(path), site) }

    private fun requestsTo(path: String) = server.requests.filter { it.first == path }

    @Test
    fun theIconCarriesNoCookieAndFollowsNoRedirect() {
        // The person is signed in to the site in a Profile.
        tab = onMain {
            Engine.runtime(context)
            Tab(context, WebProfile.of(ProfileId("test-icon-${System.nanoTime()}"))).also { it.load(server.url("/sign-in")) }
        }
        await("signed in", 20_000) { tab!!.title == "cookie set" }

        fetch("/jump")
        fetch("/jump")
        assertEquals(2, requestsTo("/jump").size)
        assertTrue(requestsTo("/jump").toString(), requestsTo("/jump").all { it.second.isEmpty() })
        assertTrue("followed the redirect", requestsTo("/landed").isEmpty())
    }

    @Test
    fun theIconIsntKeptForTheNextOne() {
        fetch("/tagged")
        fetch("/tagged")
        val asked = server.headers.filter { it.first == "/tagged" }
        assertEquals("a kept copy answered", 2, asked.size)
        assertTrue(asked.toString(), asked.none { (_, lines) -> lines.any { it.startsWith("If-None-Match", ignoreCase = true) } })
    }

    /**
     * Each icon comes on a connection of its own, so a host that serves the icons of two
     * Profiles' notifications can't link them by a connection the engine kept open: what it
     * learns is what the device's network address already tells it.
     */
    @Test
    fun eachIconComesOnAConnectionOfItsOwn() {
        TestServer(mapOf("/icon" to "type:image/png:not an image"), loopback = true, keepAlive = true).use { kept ->
            val keptSite = SiteOrigin.of(kept.url("/"))!!
            repeat(2) { runBlocking(Dispatchers.Main) { SiteNotificationIcon.load(context, kept.url("/icon"), keptSite) } }
            val ports = kept.ports.filter { it.first == "/icon" }.map { it.second }
            assertEquals(ports.toString(), 2, ports.size)
            assertEquals("one connection for both: $ports", 2, ports.toSet().size)
        }
    }
}
