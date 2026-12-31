package app.jrny.browser

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.engine.Engine
import app.jrny.browser.window.SecondWindowActivity
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/** What the installed app and its engine are set up to send, or not, as they really run (ADR 0002). */
@RunWith(AndroidJUnit4::class)
class ManifestTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun nothingIsBackedUp() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test
    fun nothingGoesToCloudBackupOrDeviceTransfer() {
        // Web data holds signed-in sessions (SPEC, "Data protection").
        var rules = 0
        context.assets.openXmlResourceParser("AndroidManifest.xml").use { manifest ->
            while (manifest.next() != XmlPullParser.END_DOCUMENT) {
                if (manifest.eventType == XmlPullParser.START_TAG && manifest.name == "application") {
                    rules = manifest.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "dataExtractionRules", 0)
                }
            }
        }
        assertEquals(R.xml.data_extraction_rules, rules)
        val excluded = mutableMapOf<String, MutableSet<String>>()
        context.resources.getXml(R.xml.data_extraction_rules).use { xml ->
            var section = ""
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "cloud-backup", "device-transfer" -> section = xml.name
                    "include" -> throw AssertionError("$section includes ${xml.getAttributeValue(null, "domain")}")
                    "exclude" -> excluded.getOrPut(section) { mutableSetOf() } += xml.getAttributeValue(null, "domain")
                }
            }
        }
        val every = setOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
        assertEquals(mapOf("cloud-backup" to every, "device-transfer" to every), excluded)
    }

    @Test
    @androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    fun theEngineKeepsItsSecurityLists() {
        onMain { Engine.runtime(context) }
        // Remote Settings carries revoked and intermediate certificates, blocked extensions and
        // Mozilla's lists; none of this may be turned off as "not needed" (SPEC, "What the engine
        // contacts by itself"). The Google lists follow the Safe Browsing switch: BrowserStateTest.
        val on = listOf(
            "browser.safebrowsing.features.harmfuladdon.update",
            "security.remote_settings.crlite_filters.enabled",
            "security.remote_settings.intermediates.enabled",
            "extensions.blocklist.enabled",
        )
        for (name in on) {
            val pref = onMain { GeckoPreferenceController.getGeckoPref(name) }.poll(10_000)
            assertEquals(name, true, pref?.value)
        }
        val server = onMain { GeckoPreferenceController.getGeckoPref("services.settings.server") }.poll(10_000)
        assertEquals("Remote Settings' server was changed", null, server?.userValue)
    }

    @Test
    fun eachSiteEmbeddedInAnotherGetsItsOwnCookieJar() {
        // Total Cookie Protection, in Private Tabs too (SPEC, "Data protection").
        val cookies = onMain { Engine.runtime(context).settings.contentBlocking }
        val isolated = org.mozilla.geckoview.ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        assertEquals(isolated, cookies.cookieBehavior)
        assertEquals(isolated, cookies.cookieBehaviorPrivateMode)
    }

    @Test
    fun googlesFidoLibraryIsLeftOut() {
        // GeckoView declares it for passkeys; the build excludes it.
        val found = runCatching { Class.forName("com.google.android.gms.fido.Fido") }.isSuccess
        assertFalse("play-services-fido is in the app", found)
    }

    @Test
    fun theEngineReportsNoCrashesAndLogsNoPages() {
        val settings = onMain { Engine.runtime(context).settings }
        assertEquals("a crash reporter is set up", null, settings.crashHandler)
        assertFalse("page console output reaches the log", settings.consoleOutputEnabled)
        assertTrue("remote debugging outside debug builds", !settings.remoteDebuggingEnabled || BuildConfig.DEBUG)
    }

    @Test
    @androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    fun theEngineOffersPdfAttachmentsAsDownloadsAndSkipsRequestsOkapiDoesNotNeed() {
        onMain { Engine.runtime(context) }
        // The capture in SPEC, "What the engine contacts by itself", shows these requests gone.
        val expected = mapOf(
            "browser.download.open_pdf_attachments_inline" to false,
            "pdfjs.handleOctetStream" to false,
            "pdfjs.openAttachmentsInNewTab" to false,
            "network.connectivity-service.enabled" to false,
            "extensions.getAddons.cache.enabled" to false,
            "browser.formfill.enable" to false,
        )
        for ((name, value) in expected) {
            val pref = onMain { GeckoPreferenceController.getGeckoPref(name) }.poll(10_000)
            assertEquals(name, value, pref?.value)
        }
    }

    @Test
    fun noOtherAppCanOpenTheSecondWindow() {
        // Its Intent carries a Profile id; only Okapi's own Profile switcher and Ctrl+N start it.
        val info = context.packageManager.getActivityInfo(ComponentName(context, SecondWindowActivity::class.java), 0)
        assertFalse("the second window is exported", info.exported)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
        assertEquals("app.jrny.browser.window2", info.taskAffinity)
    }
}
