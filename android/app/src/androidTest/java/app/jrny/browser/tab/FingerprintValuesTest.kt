package app.jrny.browser.tab

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a page's script reads in an ordinary Profile (SPEC, "Fingerprinters and cryptominers"): the
 * engine's baseline protection, with the targets Okapi adds, gives each Profile its own canvas
 * reading, the same for one site within a Profile, so a script can't link one person's Profiles.
 */
@RunWith(AndroidJUnit4::class)
class FingerprintValuesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() = onMain { tabs.forEach(Tab::destroy) }

    /** Draws text and a gradient, as fingerprinting scripts do, and puts what it read in the title. */
    private val probe = """
        <title>probing</title><script>
        const c = document.createElement('canvas'); c.width = 220; c.height = 40;
        const g = c.getContext('2d');
        g.textBaseline = 'top'; g.font = '16px Arial'; g.fillStyle = '#f60'; g.fillRect(100, 1, 62, 20);
        g.fillStyle = '#069'; g.fillText('Okapi fingerprint, 1.0', 2, 15);
        g.fillStyle = 'rgba(102, 204, 0, 0.7)'; g.fillText('Okapi fingerprint, 1.0', 4, 17);
        const data = c.toDataURL();
        let h = 0; for (let i = 0; i < data.length; i++) h = (h * 31 + data.charCodeAt(i)) | 0;
        document.title = JSON.stringify({
          canvas: h,
          cores: navigator.hardwareConcurrency,
          touch: navigator.maxTouchPoints,
          screen: [screen.width, screen.height, screen.availWidth, screen.availHeight],
        });
        </script>
    """.trimIndent()

    private fun read(profile: WebProfile, url: String): JSONObject {
        val tab = onMain { Tab(context, profile).also { tabs += it; it.load(url) } }
        await("probed $url") { tab.title.startsWith("{") }
        return JSONObject(onMain { tab.title }).also { Log.i("FingerprintValues", "${profile.name} $it") }
    }

    @Test
    fun eachProfileReadsItsOwnCanvasAndOneProfileTheSameForASite() {
        TestServer(mapOf("/" to probe), loopback = true).use { site ->
            val settings = onMain { Engine.runtime(context).settings }
            Log.i(
                "FingerprintValues",
                "baseline=${onMain { settings.baselineFingerprintingProtection }} overrides=${onMain { settings.baselineFingerprintingProtectionOverrides }} " +
                    "fpp=${onMain { settings.fingerprintingProtection }} private=${onMain { settings.fingerprintingProtectionPrivateBrowsing }}",
            )
            val personal = WebProfile.of(ProfileId("test-fp-personal"))
            val work = WebProfile.of(ProfileId("test-fp-work"))
            // Without Okapi's targets, the engine's own baseline: recorded, to compare.
            onMain { settings.setBaselineFingerprintingProtectionOverrides("") }
            try {
                val plain = read(personal, site.url("/"))
                val plainOther = read(WebProfile.of(ProfileId("test-fp-plain-work")), site.url("/"))
                Log.i("FingerprintValues", "without the targets the Profiles read alike: ${plain.getInt("canvas") == plainOther.getInt("canvas")}")
            } finally {
                onMain { settings.setBaselineFingerprintingProtectionOverrides(Engine.BASELINE_FINGERPRINTING) }
            }
            val first = read(personal, site.url("/"))
            val again = read(personal, site.url("/"))
            val other = read(work, site.url("/"))
            assertEquals("one Profile reads one site's canvas the same", first.getInt("canvas"), again.getInt("canvas"))
            assertNotEquals("another Profile reads another canvas", first.getInt("canvas"), other.getInt("canvas"))
            // The page sees no more of the screen than the whole of it, as Firefox's baseline gives.
            val screen = first.getJSONArray("screen")
            assertEquals(screen.getInt(0), screen.getInt(2))
            assertEquals(screen.getInt(1), screen.getInt(3))
        }
    }
}
