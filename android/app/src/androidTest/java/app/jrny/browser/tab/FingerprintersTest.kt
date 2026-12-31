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

    /** The same script, listed as a cryptominer and not as a fingerprinter. */
    @Test
    fun aListedCryptominerDoesntLoad() {
        onMain {
            GeckoPreferenceController.clearGeckoUserPref(LIST)
            GeckoPreferenceController.setGeckoPref(MINER_LIST, HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        }
        try {
            assertEquals("blocked", loaded(tab))
            assertTrue(fingerprinter.requests.none { it.first == "/fp.js" })
        } finally {
            onMain { GeckoPreferenceController.clearGeckoUserPref(MINER_LIST) }
        }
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
    fun clearingSitePermissionsBlocksThemAgainInThatProfileOnly() {
        val run = System.nanoTime()
        val store = WebProfile.of(ProfileId("test-fingerprinters-clear-$run"))
        val cleared = onMain { Tab(context, store) }
        val other = onMain { Tab(context, WebProfile.of(ProfileId("test-fingerprinters-kept-$run"))) }
        try {
            for (it in listOf(cleared, other)) {
                assertEquals("blocked", loaded(it))
                onMain { it.blockFingerprinters(false) }
                await("loaded with the site's exception", timeoutMs = 20_000) { it.title == "ran" }
            }

            onMain { store.clearTrackingExceptions(context) }
            val deadline = System.currentTimeMillis() + 20_000
            while (loadedAfresh(cleared) != "blocked") assertTrue("The exception outlived the clear", System.currentTimeMillis() < deadline)
            assertTrue(onMain { cleared.blocksFingerprinters })
            assertEquals("ran", loadedAfresh(other))
        } finally {
            onMain {
                other.blockFingerprinters(true)
                cleared.destroy()
                other.destroy()
            }
        }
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

    @Test
    fun aPrivateTabsExceptionNeverReachesDisk() {
        // Two names for the site, new on each run, so the engine's file holds neither yet.
        val run = System.nanoTime()
        val normalSite = "okapi-normal-$run.test"
        val privateSite = "okapi-private-$run.test"
        onMain { GeckoPreferenceController.setGeckoPref("network.dns.localDomains", "$HOST,$normalSite,$privateSite", GeckoPreferenceController.PREF_BRANCH_USER) }
        val id = ProfileId("test-fingerprinters-disk-$run")
        val private = onMain { Tab(context, WebProfile.privateOf(id, 1)) }
        val normal = onMain { Tab(context, WebProfile.of(id)) }
        try {
            assertEquals("blocked", loaded(private, site.url("/").replace("127.0.0.1", privateSite)))
            onMain { private.blockFingerprinters(false) }
            await("loaded with the private exception", timeoutMs = 20_000) { private.title == "ran" }
            assertEquals("blocked", loaded(normal, site.url("/").replace("127.0.0.1", normalSite)))
            onMain { normal.blockFingerprinters(false) }
            await("loaded with the normal exception", timeoutMs = 20_000) { normal.title == "ran" }

            // The engine writes its permissions in moments; the Profile's own exception shows it did.
            await("normal exception written", timeoutMs = 20_000) { permissionFiles().any { normalSite in it } }
            assertTrue("A Private Tab's exception was written to disk", permissionFiles().none { privateSite in it })
        } finally {
            onMain {
                normal.blockFingerprinters(true)
                private.destroy()
                normal.destroy()
            }
        }
    }

    /** The text of the engine's permission database and its write-ahead log, read as bytes. */
    private fun permissionFiles(): List<String> = context.filesDir.walkTopDown()
        .filter { it.isFile && it.name.startsWith("permissions.sqlite") }
        .map { String(it.readBytes(), Charsets.ISO_8859_1) }
        .toList()

    /** Loads the site in [into] and gives the title its page ends with: "blocked" or "ran". */
    private fun loaded(into: Tab, url: String = site.url("/")): String {
        onMain { into.load(url) }
        await("page loaded", timeoutMs = 20_000) { into.title == "blocked" || into.title == "ran" }
        return onMain { into.title }
    }

    /** [loaded], from an empty page, so the title of the page [into] showed before can't answer. */
    private fun loadedAfresh(into: Tab): String {
        onMain { into.load("about:blank") }
        await("empty page", timeoutMs = 20_000) { into.url == "about:blank" && !into.isLoading && into.title != "ran" && into.title != "blocked" }
        return loaded(into)
    }

    private companion object {
        const val HOST = "okapi-fingerprinter.test"
        const val LIST = "urlclassifier.features.fingerprinting.blacklistHosts"
        const val MINER_LIST = "urlclassifier.features.cryptomining.blacklistHosts"
    }
}
