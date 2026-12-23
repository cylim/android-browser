package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * The engine blocks the fingerprinters on its list, in ordinary Profiles too, and the page menu's
 * "Block fingerprinters" lets one site load them (SPEC, "Fingerprinters and cryptominers"). The
 * fingerprinter is [TestServer] on 127.0.0.1 under a name, [HOST], put on the engine's list by
 * its test preference, embedded in a page of another site.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class FingerprintersTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fingerprinter = TestServer(mapOf("/fp.js" to "script:document.title='ran'"), loopback = true)
    private val script = fingerprinter.url("/fp.js").replace("127.0.0.1", HOST)
    private val site = TestServer(
        mapOf(
            "/" to "<title>waiting</title><script src=\"$script\"></script>" +
                "<script>setTimeout(() => { if (document.title == 'waiting') document.title = 'blocked' }, 1500)</script>",
        ),
        // Also on 127.0.0.1, so the engine's local network blocking can't be what stops the script.
        loopback = true,
    )
    private lateinit var tab: Tab

    @Before
    fun listTheFingerprinter() = onMain {
        Engine.runtime(context)
        GeckoPreferenceController.setGeckoPref("network.dns.localDomains", HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        GeckoPreferenceController.setGeckoPref(LIST, HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        tab = Tab(context, WebProfile.of(ProfileId("test-fingerprinters-${System.nanoTime()}")))
    }

    @After
    fun cleanUp() {
        onMain {
            tab.destroy()
            GeckoPreferenceController.clearGeckoUserPref(LIST)
            GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
        }
        fingerprinter.close()
        site.close()
    }

    @Test
    fun aListedFingerprinterDoesntLoadInAnOrdinaryProfile() {
        onMain { tab.load(site.url("/")) }
        await("page loaded", timeoutMs = 20_000) { tab.title == "blocked" || tab.title == "ran" }
        assertEquals("blocked", onMain { tab.title })
        assertTrue(onMain { tab.blocksFingerprinters })
        assertTrue(fingerprinter.requests.none { it.first == "/fp.js" })
    }

    @Test
    fun turningBlockingOffForTheSiteLetsItLoadAndOnBlocksItAgain() {
        onMain { tab.load(site.url("/")) }
        await("blocked", timeoutMs = 20_000) { tab.title == "blocked" }

        onMain { tab.blockFingerprinters(false) }
        await("loaded with the site's exception", timeoutMs = 20_000) { tab.title == "ran" }
        assertTrue(!onMain { tab.blocksFingerprinters })

        onMain { tab.blockFingerprinters(true) }
        await("blocked again", timeoutMs = 20_000) { tab.title == "blocked" && tab.blocksFingerprinters }
    }

    @Test
    fun aPrivateTabsExceptionStaysInItsOwnStore() {
        val id = ProfileId("test-fingerprinters-private-${System.nanoTime()}")
        val private = onMain { Tab(context, WebProfile.privateOf(id, 1)) }
        val normal = onMain { Tab(context, WebProfile.of(id)) }
        try {
            assertEquals("blocked", loaded(private))
            onMain { private.blockFingerprinters(false) }
            await("loaded with the site's exception", timeoutMs = 20_000) { private.title == "ran" }

            // The Profile's own Tabs, and another Profile's, still block it.
            assertEquals("blocked", loaded(normal))
            assertEquals("blocked", loaded(tab))
        } finally {
            onMain {
                private.destroy()
                normal.destroy()
            }
        }
    }

    /** Loads the site in [into] and gives the title its page ends with: "blocked" or "ran". */
    private fun loaded(into: Tab): String {
        onMain { into.load(site.url("/")) }
        await("page loaded", timeoutMs = 20_000) { into.title == "blocked" || into.title == "ran" }
        return onMain { into.title }
    }

    private companion object {
        const val HOST = "okapi-fingerprinter.test"
        const val LIST = "urlclassifier.features.fingerprinting.blacklistHosts"
    }
}
