package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Who starts an extension's install (SPEC, "Extensions"): an extension file the person asked for,
 * by a typed address or a tap, goes to the engine, which fetches it again to install it and asks
 * first. One a page loads by itself is dropped, so a page can't raise the question again and again.
 * The file here isn't a real extension: the engine's second fetch is what shows it was handed over.
 */
@RunWith(AndroidJUnit4::class)
class ExtensionInstallAskTest {

    private var tab: Tab? = null

    @After
    fun destroyTab() {
        onMain {
            tab?.destroy()
            Extensions.dismissNotice()
        }
    }

    private fun newTab(): Tab = onMain {
        Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-extension-install"))).also { tab = it }
    }

    private fun TestServer.fetches(path: String): Int = requests.count { it.first == path }

    @Test
    fun anExtensionAddressThePersonTypedGoesToTheEngine() = TestServer(mapOf("/typed.xpi" to "xpi:not an extension")).use { server ->
        val page = newTab()
        onMain { page.load(server.url("/typed.xpi")) }
        await("the engine fetched it again to install it", timeoutMs = 30_000) { server.fetches("/typed.xpi") >= 2 }
        // The engine refuses the file a moment later. Its notice must come before this test dismisses it,
        // or it shows in the next test's window and takes the focus.
        await("the engine refused the file", timeoutMs = 30_000) { Extensions.notice is ExtensionNotice.Failed }
    }

    @Test
    fun anExtensionAPageLoadsByItselfIsDropped() = TestServer(
        mapOf(
            "/start" to "<title>start</title><script>setTimeout(() => location = '/sent.xpi', 300)</script>",
            "/sent.xpi" to "xpi:not an extension",
        ),
    ).use { server ->
        val page = newTab()
        onMain { page.load(server.url("/start")) }
        await("the page sent the file", timeoutMs = 30_000) { server.fetches("/sent.xpi") >= 1 }
        Thread.sleep(3_000)
        assertEquals(1, server.fetches("/sent.xpi"))
    }

    /** The Tab loads a redirect's address again without its tracking parameters: that load is still the page's. */
    @Test
    fun anExtensionAPageRedirectsToWithATrackingParameterIsDropped() = TestServer(
        mapOf(
            "/start" to "<title>start</title><script>setTimeout(() => location = '/hop', 300)</script>",
            "/hop" to "redirect:/sent.xpi?fbclid=1",
            "/sent.xpi" to "xpi:not an extension",
        ),
    ).use { server ->
        val page = newTab()
        onMain { page.load(server.url("/start")) }
        await("the page sent the file", timeoutMs = 30_000) { server.fetches("/sent.xpi") >= 1 }
        Thread.sleep(3_000)
        assertEquals(1, server.fetches("/sent.xpi"))
    }
}
