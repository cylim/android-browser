package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.ui.connectionOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A Tab's address is the page on screen (SPEC, "Pages"). A load a page starts shows its address
 * only once its page arrives, so a page can't put another site's address over its own content:
 * not with a response that has no page, a stop, `document.open`, a slow response or a redirect.
 * A load the person starts shows its address at once.
 *
 * "evil" is a server on the device's network address, "bank" one on 127.0.0.1: two hosts.
 */
@RunWith(AndroidJUnit4::class)
class ShownAddressTest {

    private val closing = mutableListOf<AutoCloseable>()
    private val tabs = mutableListOf<Tab>()

    @After
    fun close() {
        onMain { tabs.forEach(Tab::destroy) }
        closing.forEach(AutoCloseable::close)
    }

    private val bank = TestServer(
        mapOf(
            "/nocontent" to "no-content",
            "/slow" to "slow:3000:<title>bank</title>",
            "/plain" to "<title>plain</title>",
        ),
        loopback = true,
    ).also { closing += it }

    /** An evil page at `/stay`, titled "stay", that runs [script] once it has loaded. */
    private fun evil(script: String, more: Map<String, String> = emptyMap()) = TestServer(
        mapOf(
            "/stay" to "<title>stay</title><script>onload=function(){setTimeout(function(){$script},300)}</script>",
            "/quiet" to "<title>quiet</title>",
        ) + more,
    ).also { closing += it }

    private fun newTab(): Tab = onMain {
        Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-shown-address")))
            .also { tabs += it }
    }

    private fun loaded(tab: Tab, url: String, title: String) {
        onMain { tab.load(url) }
        await("$title at $url") { !tab.isLoading && tab.url == url && tab.title == title }
    }

    /** Waits until [server] was asked for [path] and the Tab has stopped loading again. */
    private fun asked(tab: Tab, server: TestServer, path: String) {
        await("$path asked") { server.requests.any { it.first == path } }
        await("load ended") { !tab.isLoading }
    }

    private fun assertShows(tab: Tab, url: String, title: String) {
        assertEquals(url, onMain { tab.url })
        assertEquals(title, onMain { tab.title })
    }

    @Test
    fun aResponseWithNoPageLeavesTheShownPagesAddress() {
        val evil = evil("location='${bank.url("/nocontent")}'")
        val tab = newTab()
        loaded(tab, evil.url("/stay"), "stay")
        asked(tab, bank, "/nocontent")
        assertShows(tab, evil.url("/stay"), "stay")
    }

    @Test
    fun aResponseWithNoPageLeavesTheShownPagesConnectionMark() {
        val evil = evil("location='${bank.url("/nocontent")}'")
        val tab = newTab()
        loaded(tab, evil.url("/stay"), "stay")
        await("the engine's report of the page's connection") { tab.security != null }
        val shown = onMain { tab.security!!.connection }
        asked(tab, bank, "/nocontent")
        assertEquals(shown, onMain { tab.security?.connection })
        assertEquals(PageSecurity.Connection.NotSecure, onMain { connectionOf(tab.url, tab.security) })
    }

    /**
     * A link from a secure page to a plain http one never shows the lock of the page before: from
     * the moment the address changes, the mark is the new page's (SPEC, "Connection security").
     * Every change of the Tab's state is watched as it happens, so the moment before the engine
     * reports the new page's connection is seen too.
     */
    @Test
    fun aLinkToAnHttpPageNeverShowsTheSecurePagesLock() {
        val tab = newTab()
        onMain { tab.load("https://example.com/") }
        await("example.com's lock", timeoutMs = 30_000) { !tab.isLoading && tab.url == "https://example.com/" && tab.security?.connection == PageSecurity.Connection.Secure }
        val plain = bank.url("/plain")
        val seen = java.util.Collections.synchronizedList(mutableListOf<PageSecurity.Connection?>())
        val watch = androidx.compose.runtime.snapshots.Snapshot.registerGlobalWriteObserver {
            androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
                if (tab.url == plain) seen += connectionOf(tab.url, tab.security)
            }
        }
        try {
            app.jrny.browser.TestPages.runInPage(tab, "location.href = '$plain'")
            await("the http page", timeoutMs = 15_000) { !tab.isLoading && tab.url == plain && tab.title == "plain" }
        } finally {
            watch.dispose()
        }
        assertEquals(true, seen.isNotEmpty())
        assertEquals("the http page showed another mark than the crossed lock", emptyList<Any?>(), seen.filter { it != PageSecurity.Connection.NotSecure })
    }

    @Test
    fun aStoppedLoadLeavesTheShownPagesAddress() {
        val evil = evil("location='${bank.url("/slow")}';setTimeout(function(){window.stop()},300)")
        val tab = newTab()
        loaded(tab, evil.url("/stay"), "stay")
        asked(tab, bank, "/slow")
        assertShows(tab, evil.url("/stay"), "stay")
    }

    @Test
    fun documentOpenDuringALoadLeavesTheShownPagesAddress() {
        val evil = evil(
            "location='${bank.url("/slow")}';" +
                "setTimeout(function(){document.open();document.write('<title>written</title>');document.close()},300)",
        )
        val tab = newTab()
        loaded(tab, evil.url("/stay"), "stay")
        await("written") { tab.title == "written" && !tab.isLoading }
        assertEquals(evil.url("/stay"), onMain { tab.url })
    }

    @Test
    fun aRedirectToNoPageLeavesTheShownPagesAddress() {
        val evil = evil("location='/hop'", mapOf("/hop" to "redirect:${bank.url("/nocontent")}"))
        val tab = newTab()
        loaded(tab, evil.url("/stay"), "stay")
        asked(tab, bank, "/nocontent")
        assertShows(tab, evil.url("/stay"), "stay")
    }

    @Test
    fun whileAPageLoadsTheShownPageKeepsItsAddressAndNamesItsOwnDialogs() {
        val evil = evil("location='${bank.url("/slow")}';setTimeout(function(){alert('x')},300)")
        val tab = newTab()
        loaded(tab, evil.url("/stay"), "stay")
        await("dialog") { tab.prompt != null }
        assertEquals(evil.url("/stay"), onMain { tab.url })
        assertEquals(displayHost(evil.url("/stay")), onMain { tab.prompt!!.site })
        onMain { tab.prompt!!.dismiss(); tab.closePrompt() }
        // Once the bank's page arrives, it is the page on screen.
        await("bank page") { !tab.isLoading && tab.url == bank.url("/slow") && tab.title == "bank" }
    }

    @Test
    fun aStepBackDuringALoadShowsThePageItGoesBackTo() {
        val evil = evil("location='${bank.url("/slow")}';setTimeout(function(){history.back()},300)")
        val tab = newTab()
        loaded(tab, evil.url("/quiet"), "quiet")
        loaded(tab, evil.url("/stay"), "stay")
        await("back") { !tab.isLoading && tab.url == evil.url("/quiet") }
        Thread.sleep(3_500)
        assertEquals(evil.url("/quiet"), onMain { tab.url })
    }

    @Test
    fun aLoadThePersonStartsShowsItsAddressWhileItLoads() {
        val evil = evil("")
        val tab = newTab()
        loaded(tab, evil.url("/quiet"), "quiet")
        onMain { tab.load(bank.url("/slow")) }
        await("loading") { tab.isLoading && bank.requests.any { it.first == "/slow" } }
        assertEquals(bank.url("/slow"), onMain { tab.url })
        await("bank page") { !tab.isLoading && tab.url == bank.url("/slow") && tab.title == "bank" }
    }

    @Test
    fun aLoadThePageStartsInPlaceOfThePersonsShowsTheShownPagesAddress() {
        // As the person leaves, the page sends the Tab to a page of its own, which takes the
        // place of the person's load. Its content stays on screen, so the bank's address mustn't.
        val evil = evil(
            "",
            mapOf(
                "/hook" to "<title>hook</title><script>onbeforeunload=function(){setTimeout(function(){location='/next'},0)}</script>",
                "/next" to "slow:3000:<title>next</title>",
            ),
        )
        val tab = newTab()
        loaded(tab, evil.url("/hook"), "hook")
        onMain { tab.load(bank.url("/slow")) }
        await("the page's own load") { evil.requests.any { it.first == "/next" } }
        Thread.sleep(500)
        assertEquals(evil.url("/hook"), onMain { tab.url })
        await("its page") { !tab.isLoading && tab.url == evil.url("/next") }
    }

    @Test
    fun aLoadThePersonStartsThatBringsNoPageGoesBackToTheShownPage() {
        val evil = evil("")
        val tab = newTab()
        loaded(tab, evil.url("/quiet"), "quiet")
        onMain { tab.load(bank.url("/nocontent")) }
        asked(tab, bank, "/nocontent")
        assertShows(tab, evil.url("/quiet"), "quiet")
    }
}
