package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * A check for extension updates asks each extension's own update server only. The engine would also
 * send the IDs of every installed extension to the store's API for listings Okapi never shows
 * (SPEC, "What the engine contacts by itself").
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class ExtensionListingTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun anUpdateCheckSendsNoExtensionIdsForListings() {
        onMain { Engine.runtime(context) }
        // A fresh install lists uBlock Origin once it has installed it, which can take a while.
        await("extensions listed", timeoutMs = 60_000) { Extensions.installed.isNotEmpty() }
        await("an earlier check done", timeoutMs = 60_000) { !Extensions.checkingUpdates }
        TestServer(emptyMap()).use { server ->
            val listingsUrl = "extensions.getAddons.get.url"
            val original = onMain { GeckoPreferenceController.getGeckoPref(listingsUrl) }.poll(10_000)!!.value as String
            try {
                // The store's API is this server now, and the engine's listings are a day old.
                onMain { GeckoPreferenceController.setGeckoPref(listingsUrl, server.url("/listings?guid=%IDS%"), GeckoPreferenceController.PREF_BRANCH_USER) }.poll(10_000)
                onMain { GeckoPreferenceController.setGeckoPref("extensions.getAddons.cache.lastUpdate", 0, GeckoPreferenceController.PREF_BRANCH_USER) }.poll(10_000)
                onMain { Extensions.checkUpdates(quiet = true) }
                await("update check done", timeoutMs = 60_000) { !Extensions.checkingUpdates }
                assertEquals(emptyList<String>(), server.requests.map { it.first }.filter { it.startsWith("/listings") })
            } finally {
                onMain { GeckoPreferenceController.setGeckoPref(listingsUrl, original, GeckoPreferenceController.PREF_BRANCH_USER) }.poll(10_000)
            }
        }
    }
}
