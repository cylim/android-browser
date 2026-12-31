package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * The sites a Profile must reach only over HTTPS (HSTS) go with its other data (SPEC, "Clear
 * browsing data"): a site could read back a mark it set there. The engine keeps them for each
 * store, on disk for a normal one, and its own clearing leaves every Profile's. The test sets the
 * marks as a site's header does and reads them through the debug extension, as no page can. A
 * private store's marks are in memory only and go with the last Private Tab, so the full wipe
 * isn't checked for one.
 */
@RunWith(AndroidJUnit4::class)
class HttpsOnlySitesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val run = System.nanoTime()
    private val cleared = WebProfile.of(ProfileId("test-hsts-cleared-$run"))
    private val clearedPrivate = WebProfile.privateOf(ProfileId("test-hsts-cleared-$run"), 1)
    private val other = WebProfile.of(ProfileId("test-hsts-other-$run"))
    private lateinit var server: TestServer
    private lateinit var page: Tab

    @Before
    fun openPage() {
        server = TestServer(mapOf("/page" to "<title>page</title>"))
        page = onMain { Tab(context, WebProfile.of(ProfileId("test-hsts-reader-$run"))) }
        onMain { page.load(server.url("/page")) }
        await("page loaded") { page.title == "page" }
        for (store in listOf(cleared, clearedPrivate, other)) {
            for (host in HOSTS) mark(store, host)
            assertEquals("the engine holds the marks in $store", HOSTS, sites(store))
        }
    }

    @After
    fun close() {
        onMain { page.destroy() }
        server.close()
    }

    @Test
    fun clearingAProfileForgetsItsHttpsOnlySitesAndLeavesAnotherProfiles() {
        val finished = AtomicReference<Boolean>()
        onMain { cleared.clear(context) { finished.set(it) } }
        await("cleared", timeoutMs = 20_000) { finished.get() != null }
        assertEquals("the engine answered that the wipe finished", true, finished.get())
        assertEquals(emptyList<String>(), sites(cleared))
        assertEquals(HOSTS, sites(other))
    }

    @Test
    fun clearingOneSitesDataForgetsThatSiteOnlyInThatStore() {
        val finished = AtomicReference<Boolean>()
        onMain { InsecureSites.clearSiteData("sub.$SITE", cleared) { finished.set(it) } }
        await("cleared", timeoutMs = 20_000) { finished.get() != null }
        assertEquals(true, finished.get())
        assertEquals("the site, its subdomains and the hosts that asked on its pages go", listOf(OTHER_SITE), sites(cleared))
        assertEquals(HOSTS, sites(clearedPrivate))
        assertEquals(HOSTS, sites(other))
    }

    @Test
    fun clearingOneSitesDataInAPrivateTabForgetsTheSitesOwnHosts() {
        val finished = AtomicReference<Boolean>()
        onMain { InsecureSites.clearSiteData("sub.$SITE", clearedPrivate) { finished.set(it) } }
        await("cleared", timeoutMs = 20_000) { finished.get() != null }
        assertEquals(true, finished.get())
        // Nothing lists a private store's entries, so a host that asked on the site's pages stays.
        assertEquals("the site and the host cleared go", listOf(OTHER_SITE, "a1.okapi-hsts-tracker.example $SITE"), sites(clearedPrivate))
        assertEquals(HOSTS, sites(cleared))
        assertEquals(HOSTS, sites(other))
    }

    private fun contextOf(store: WebProfile) = InsecureSites.engineContextId(store.name)

    private fun mark(store: WebProfile, host: String) {
        val answer = TestPages.runInPage(page, "browser.runtime.sendMessage({ type: 'test-mark-https-only', contextId: '${contextOf(store)}', host: '$host', private: ${store.isPrivate} }).then(() => 'marked', e => 'error ' + e.message)")
        assertEquals("\"marked\"", answer)
    }

    private fun sites(store: WebProfile): List<String> {
        val found = org.json.JSONArray(TestPages.runInPage(page, "browser.runtime.sendMessage({ type: 'test-https-only', contextId: '${contextOf(store)}', hosts: ${org.json.JSONArray(HOSTS)}, private: ${store.isPrivate} })")!!)
        return List(found.length()) { found.getString(it) }
    }

    private companion object {
        const val SITE = "okapi-hsts.example"
        const val OTHER_SITE = "okapi-hsts-kept.example"
        // The last asked while a page of SITE was shown, as a tracker's frame or request does.
        val HOSTS = listOf(SITE, "sub.$SITE", OTHER_SITE, "a1.okapi-hsts-tracker.example $SITE")
    }
}
