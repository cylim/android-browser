package app.jrny.browser.engine

import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.onMain
import org.junit.rules.ExternalResource
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * Makes the engine purge bounce trackers within moments instead of after an hour (SPEC,
 * "Bounce tracking"): a site that redirected the person on without being touched loses its
 * cookies a second after the redirect. The sign-in tests run under it, so a sign-in the purge
 * would break fails there.
 */
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class PurgeBounceTrackersAtOnce : ExternalResource() {
    override fun before() = onMain {
        Engine.runtime(InstrumentationRegistry.getInstrumentation().targetContext)
        PREFS.forEach { (name, value) -> GeckoPreferenceController.setGeckoPref(name, value, GeckoPreferenceController.PREF_BRANCH_USER) }
    }

    override fun after() = onMain { PREFS.keys.forEach { GeckoPreferenceController.clearGeckoUserPref(it) } }

    private companion object {
        val PREFS = mapOf(
            "privacy.bounceTrackingProtection.bounceTrackingGracePeriodSec" to 0,
            "privacy.bounceTrackingProtection.bounceTrackingPurgeTimerPeriodSec" to 1,
            "privacy.bounceTrackingProtection.clientBounceDetectionTimerPeriodMS" to 1_000,
        )
    }
}
