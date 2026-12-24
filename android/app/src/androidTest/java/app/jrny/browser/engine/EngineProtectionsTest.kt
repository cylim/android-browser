package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.onMain
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController
import java.util.concurrent.TimeUnit

/**
 * What the engine itself does about certificates, bounce trackers and downloads, read from its
 * own preferences in the running app: the engine's release default and the value Okapi runs with
 * (SPEC, "Bounce tracking", "Connection security", "Safe Browsing").
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class EngineProtectionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun pref(name: String): GeckoPreferenceController.GeckoPreference<*> {
        val result = onMain {
            Engine.runtime(context)
            GeckoPreferenceController.getGeckoPref(name)
        }
        return result.poll(TimeUnit.SECONDS.toMillis(20))!!
    }

    @Test
    fun certificatesThatWereNeverLoggedAreRefused() {
        // 2: a certificate from a CA in Mozilla's root program needs proof that it was logged publicly.
        assertEquals(2, pref("security.pki.certificate_transparency.mode").value)
    }

    @Test
    fun bounceTrackersAreOnlyRecordedAsTheEnginesReleaseDefaultDoes() {
        val mode = pref("privacy.bounceTrackingProtection.mode")
        // 3: watch only, without deleting anything.
        assertEquals("the engine's default", 3, mode.defaultValue)
        assertEquals(3, mode.value)
    }

    @Test
    fun downloadedFilesArentCheckedBySafeBrowsing() {
        // The check sends each file's hash to Google; GeckoView keeps it off, as Firefox for Android does.
        assertEquals(false, pref("browser.safebrowsing.downloads.enabled").value)
    }
}
