package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.InsecureSites
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * Clearing one site's cookies and site data in one Profile (SPEC, "Connection security"): the
 * Profile's pages of the site lose them, and another Profile and the Profile's Private Tabs keep
 * theirs, though all of them use the same site.
 */
@RunWith(AndroidJUnit4::class)
class SiteDataTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    /** Says what the site had kept before this load (a cookie, local storage), then keeps both. */
    private val server = TestServer(
        mapOf(
            "/" to """
                <title>loading</title><script>
                const had = (document.cookie.includes('kept=1') ? 'cookie' : 'no cookie') + ', ' + (localStorage.getItem('kept') ? 'storage' : 'no storage');
                document.cookie = 'kept=1; max-age=3600';
                localStorage.setItem('kept', '1');
                document.title = had;
                </script>
            """.trimIndent(),
            "/other" to "<title>other</title>",
        ),
    )

    @After
    fun cleanUp() {
        onMain { tabs.forEach(Tab::destroy) }
        server.close()
    }

    private fun opened(profile: WebProfile): Tab {
        val tab = onMain { Tab(context, profile).also { tabs += it } }
        onMain { tab.load(server.url("/")) }
        awaitTitle(tab, "no cookie, no storage")
        // The second load finds both.
        onMain { tab.reload() }
        awaitTitle(tab, "cookie, storage")
        return tab
    }

    private fun awaitTitle(tab: Tab, title: String) =
        runCatching { await(title) { !tab.isLoading && tab.title == title } }
            .getOrElse { throw AssertionError("wanted '$title', title is '${onMain { tab.title }}'", it) }

    /** A Tab of [profile] that shows the site's page for the first time, and finds what the store kept. */
    private fun reopened(profile: WebProfile, title: String): Tab {
        val tab = onMain { Tab(context, profile).also { tabs += it } }
        onMain { tab.load(server.url("/")) }
        awaitTitle(tab, title)
        return tab
    }

    /**
     * The other stores' pages are closed while the site is cleared, so what they find afterwards
     * comes from their stores, not from a live page's copy: with the clear made for every store,
     * this fails. The engine drops every private store's data once its last private page closes,
     * so another Private Tab stays open from the start, as the person's other Private Tabs would.
     */
    @Test
    fun clearingASiteInOneProfileLeavesOtherProfilesAndPrivateTabsTheirs() {
        val profile = ProfileId("test-site-data-a")
        val privateStore = WebProfile.privateOf(profile, 1)
        val keeper = onMain { Tab(context, privateStore).also { tabs += it } }
        onMain { keeper.load(server.url("/other")) }
        awaitTitle(keeper, "other")
        val tab = opened(WebProfile.of(profile))
        val other = opened(WebProfile.of(ProfileId("test-site-data-b")))
        val privateTab = opened(privateStore)
        onMain {
            listOf(other, privateTab).forEach { closed ->
                closed.destroy()
                tabs -= closed
            }
        }

        val cleared = AtomicReference<Boolean>()
        onMain { tab.clearSiteData { cleared.set(it) } }
        await("cleared") { cleared.get() != null }
        assertTrue(cleared.get())
        // The page loads again by itself, and finds nothing kept.
        awaitTitle(tab, "no cookie, no storage")

        reopened(WebProfile.of(ProfileId("test-site-data-b")), "cookie, storage")
        reopened(privateStore, "cookie, storage")
    }

    private fun sitesWithData(profile: WebProfile): List<String>? {
        val sites = AtomicReference<Result<List<String>?>>()
        onMain { InsecureSites.sitesWithData(profile) { sites.set(Result.success(it)) } }
        await("the engine's list") { sites.get() != null }
        return sites.get().getOrThrow()
    }

    /**
     * Site settings lists the sites that keep cookies or storage in its Profile, from the
     * engine's own stores, and clears one there without opening it (SPEC, "Site permissions and
     * Site settings"). Another Profile lists only its own.
     */
    @Test
    fun aProfileListsTheSitesThatKeepDataInItAndClearsOneWithoutOpeningIt() {
        val profile = WebProfile.of(ProfileId("test-site-data-list-${System.nanoTime()}"))
        val other = WebProfile.of(ProfileId("test-site-data-list-other-${System.nanoTime()}"))
        // In a new process the engine starts Okapi's helper with the first page, and gives null until then.
        val first = onMain { Tab(context, other).also { tabs += it } }
        onMain { first.load(TestPages.page("<title>first</title>")) }
        awaitTitle(first, "first")
        val deadline = System.currentTimeMillis() + 15_000
        while (sitesWithData(profile) == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertEquals(emptyList<String>(), sitesWithData(profile))
        val tab = opened(profile)
        // Its page closes: the list comes from the store, not from a page.
        onMain {
            tab.destroy()
            tabs -= tab
        }
        val host = android.net.Uri.parse(server.url("/")).host!!
        assertEquals(listOf(host), sitesWithData(profile))
        assertEquals(emptyList<String>(), sitesWithData(other))

        val cleared = AtomicReference<Boolean>()
        onMain { InsecureSites.clearSiteData(host, profile) { cleared.set(it) } }
        await("cleared") { cleared.get() != null }
        assertTrue(cleared.get())
        assertEquals(emptyList<String>(), sitesWithData(profile))
        reopened(profile, "no cookie, no storage")
    }
}
