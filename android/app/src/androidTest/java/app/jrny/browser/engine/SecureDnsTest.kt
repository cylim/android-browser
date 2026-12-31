package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.ErrorPages
import org.junit.After
import app.jrny.browser.settings.HttpSearchSuggestions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Secure DNS reaches the engine (SPEC, "Secure DNS"). It needs the network. */
@RunWith(AndroidJUnit4::class)
class SecureDnsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() = onMain {
        tabs.forEach(Tab::destroy)
        dns(null, strict = false)
    }

    @Test
    fun withOnlySecureDnsAResolverThatCantBeReachedLoadsNothing() {
        // Nothing listens there, so no name can be looked up.
        onMain { dns("https://127.0.0.1:9/dns-query", strict = true) }
        // An address no run used before: a page in the cache opens without looking its name up.
        val tab = load("https://example.com/?${System.nanoTime()}")
        assertEquals("the name wasn't found", ErrorPages.Kind.NotFound, onMain { tab.loadError })
        Thread.sleep(1_000)
        assertEquals("the page didn't open", "", onMain { tab.title })
    }

    @Test
    fun aChosenResolverLooksUpSitesAndOffLeavesItToTheNetwork() {
        onMain { dns("https://mozilla.cloudflare-dns.com/dns-query", strict = true) }
        val com = load("https://example.com/")
        assertEquals("Example Domain", onMain { com.title })
        onMain { dns(null, strict = false) }
        val org = load("https://example.org/")
        assertEquals("Example Domain", onMain { org.title })
    }

    /**
     * Search suggestions look up the search engine's host through the chosen resolver too: with
     * one that can't be reached and "Only use secure DNS", the device's own resolver isn't asked,
     * so none come. With Secure DNS off, the same request gets them.
     */
    @Test
    fun suggestionsLookUpTheSearchEngineThroughTheChosenResolver() {
        val suggestions = HttpSearchSuggestions(context)
        val google = "https://suggestqueries.google.com/complete/search?client=firefox&q=%s"
        onMain { dns("https://127.0.0.1:9/dns-query", strict = true) }
        // The engine takes the setting on its own thread.
        Thread.sleep(2_000)
        assertEquals(emptyList<String>(), runBlocking { suggestions.fetch(google, "weather") })
        onMain { dns(null, strict = false) }
        val offered = runBlocking { suggestions.fetch(google, "weather") }
        assertTrue(offered.toString(), offered.isNotEmpty())
    }

    private fun load(url: String): Tab {
        val tab = onMain { Tab(context, WebProfile.of(ProfileId("test-dns"))).also { tabs += it; it.load(url) } }
        // A load that fails at once starts and stops between two looks, so its error counts too.
        await("loading $url", timeoutMs = 30_000) { tab.isLoading || tab.title.isNotEmpty() || tab.loadError != null }
        await("loaded $url", timeoutMs = 30_000) { !tab.isLoading }
        return tab
    }

    private fun dns(resolver: String?, strict: Boolean) =
        Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false, dnsResolver = resolver, dnsStrict = strict))
}
