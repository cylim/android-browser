package app.jrny.browser.engine

import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.onMain
import org.junit.rules.ExternalResource
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * Makes the engine classify and purge bounce trackers within moments instead of after an hour
 * (SPEC, "Bounce tracking"), so a test sees within seconds what a purge would take.
 */
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class PurgeBounceTrackersAtOnce : ExternalResource() {
    override fun before() {
        onMain { Engine.runtime(InstrumentationRegistry.getInstrumentation().targetContext) }
        PREFS.forEach { (name, value) -> setAndWait(name, value) }
    }

    override fun after() = onMain { PREFS.keys.forEach { GeckoPreferenceController.clearGeckoUserPref(it) } }

    companion object {
        /**
         * Sets the engine preference [name] to [value] and returns once the engine reads it back:
         * the engine sets it on its own thread, and a test that goes on at once may run before it.
         */
        fun setAndWait(name: String, value: Any) {
            val set = onMain {
                when (value) {
                    is Int -> GeckoPreferenceController.setGeckoPref(name, value, GeckoPreferenceController.PREF_BRANCH_USER)
                    is String -> GeckoPreferenceController.setGeckoPref(name, value, GeckoPreferenceController.PREF_BRANCH_USER)
                    is Boolean -> GeckoPreferenceController.setGeckoPref(name, value, GeckoPreferenceController.PREF_BRANCH_USER)
                    else -> error("no engine preference of $value")
                }
            }
            set.poll(10_000)
            awaitPref(name, value)
        }

        /** Returns once the engine reads [value] for the preference [name]. */
        fun awaitPref(name: String, value: Any) {
            val deadline = System.currentTimeMillis() + 10_000
            while (onMain { GeckoPreferenceController.getGeckoPref(name) }.poll(10_000)?.value != value) {
                check(System.currentTimeMillis() < deadline) { "The engine never read $name = $value" }
                Thread.sleep(100)
            }
        }

        val PREFS = mapOf(
            "privacy.bounceTrackingProtection.bounceTrackingGracePeriodSec" to 0,
            "privacy.bounceTrackingProtection.bounceTrackingPurgeTimerPeriodSec" to 1,
            "privacy.bounceTrackingProtection.clientBounceDetectionTimerPeriodMS" to 1_000,
        )
    }
}
