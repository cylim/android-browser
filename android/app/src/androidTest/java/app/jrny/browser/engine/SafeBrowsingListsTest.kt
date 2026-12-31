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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * With Safe Browsing off, the engine downloads none of Google's lists; on, it does (SPEC, "What
 * the engine contacts by itself"). The engine writes down when it last updated each provider's
 * lists, so this reads that while it runs for real. It needs the network, and takes 2 minutes.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class SafeBrowsingListsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var tab: Tab? = null

    @After
    fun turnBackOn() {
        onMain { tab?.destroy() }
        safeBrowsing(true)
    }

    private fun safeBrowsing(on: Boolean) = onMain { Engine.applyPageSettings(context, PageSettings(100, on, false)) }

    /** When the engine last updated the lists of Google's two providers, or null where it never did. */
    private fun googleUpdates(): List<Any?> = GOOGLE.map { provider ->
        onMain { GeckoPreferenceController.getGeckoPref("browser.safebrowsing.provider.$provider.lastupdatetime") }.poll(10_000)?.userValue
    }

    /** Makes Google's lists due now and forgets their last update, as on a fresh install, whatever tests ran before. */
    private fun googleListsDue() {
        for (provider in GOOGLE) {
            val prefix = "browser.safebrowsing.provider.$provider"
            val lists = onMain { GeckoPreferenceController.getGeckoPref("$prefix.lists") }.poll(10_000)?.value as? String
            for (name in lists.orEmpty().split(',').filter(String::isNotBlank).map { "$prefix.nextupdatetime.$it" } + "$prefix.lastupdatetime") {
                onMain { GeckoPreferenceController.clearGeckoUserPref(name) }.poll(10_000)
            }
            onMain { GeckoPreferenceController.setGeckoPref("$prefix.nextupdatetime", "1", GeckoPreferenceController.PREF_BRANCH_USER) }.poll(10_000)
        }
    }

    private companion object {
        val GOOGLE = listOf("google4", "google5")
    }

    @Test
    fun offTheEngineDownloadsNoneOfGooglesLists() {
        onMain { Engine.runtime(context) }
        safeBrowsing(false)
        googleListsDue()
        TestServer(mapOf("/page" to "<title>page</title>")).use { server ->
            // The engine starts its lists with the first page, and asks for them within 63 seconds.
            val page = onMain { Tab(context, WebProfile.of(ProfileId("test-safe-browsing-lists"))).also { tab = it } }
            onMain { page.load(server.url("/page")) }
            await("page loaded") { !page.isLoading && page.title == "page" }
        }
        Thread.sleep(90_000)
        assertEquals("Google's lists were downloaded with Safe Browsing off", listOf(null, null), googleUpdates())

        // On, they come, so the wait above was long enough to see them.
        safeBrowsing(true)
        val deadline = System.currentTimeMillis() + 150_000
        while (googleUpdates().all { it == null } && System.currentTimeMillis() < deadline) Thread.sleep(5_000)
        assertTrue("Google's lists didn't come with Safe Browsing on", googleUpdates().any { it != null })

        // Settings reads the time the engine wrote, and finds the lists fresh.
        val read = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { SafeBrowsingLists.lastUpdate() }
        assertTrue("read $read", read != null && System.currentTimeMillis() - read < 300_000)
        assertEquals(false, kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { SafeBrowsingLists.stale(context) })
    }

    /** The time Settings reads is the newer of the two providers' (SPEC, "Browsing features"). */
    @Test
    fun theLastUpdateIsTheNewerOfGooglesTwoProviders() {
        onMain { Engine.runtime(context) }
        val names = SafeBrowsingLists.LAST_UPDATES
        try {
            onMain { GeckoPreferenceController.setGeckoPref(names[0], "1000", GeckoPreferenceController.PREF_BRANCH_USER) }.poll(10_000)
            onMain { GeckoPreferenceController.setGeckoPref(names[1], "2000", GeckoPreferenceController.PREF_BRANCH_USER) }.poll(10_000)
            assertEquals(2000L, kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { SafeBrowsingLists.lastUpdate() })
        } finally {
            names.forEach { name -> onMain { GeckoPreferenceController.clearGeckoUserPref(name) }.poll(10_000) }
        }
    }
}
