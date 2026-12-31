package app.jrny.browser.measure

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.Extensions
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Makes one extension update check, as the daily one does, for a capture of what the engine
 * sends (docs/security-observations.md, "What an extension update check sends"). On a fresh install
 * the first start's check finds no extension yet, since uBlock Origin installs after it, so
 * this waits for uBlock Origin and checks then. It runs only when asked, with the engine's
 * request log on in a GeckoView debug configuration:
 *
 *     adb shell am instrument -w -e captureExtensionUpdates true \
 *         -e class app.jrny.browser.measure.ExtensionUpdateCaptureTest \
 *         app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
 *
 * It logs "okapi-capture" lines around the check, to find it in logcat.
 */
@RunWith(AndroidJUnit4::class)
class ExtensionUpdateCaptureTest {

    @Test
    fun checkForExtensionUpdatesOnce() {
        assumeTrue("Runs only with -e captureExtensionUpdates true", InstrumentationRegistry.getArguments().getString("captureExtensionUpdates") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain { Engine.runtime(context) }
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < deadline && onMain { Extensions.installed.none { it.id == "uBlock0@raymondhill.net" } }) Thread.sleep(100)
        // The first start's own check, which found no extension, is over.
        while (onMain { Extensions.checkingUpdates }) Thread.sleep(100)
        Log.i("okapi-capture", "check begins")
        onMain { Extensions.checkUpdates(quiet = true) }
        val end = SystemClock.elapsedRealtime() + 120_000
        while (SystemClock.elapsedRealtime() < end && onMain { Extensions.checkingUpdates }) Thread.sleep(100)
        val finished = onMain { !Extensions.checkingUpdates }
        Log.i("okapi-capture", "check ends, finished=$finished")
        // Requests the check started, such as a download of a newer version, can still be on their way.
        Thread.sleep(30_000)
        Log.i("okapi-capture", "capture ends")
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\nextension update check finished=$finished\n") })
    }
}
