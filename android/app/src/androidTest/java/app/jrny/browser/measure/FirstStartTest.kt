package app.jrny.browser.measure

import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.Extensions
import app.jrny.browser.engine.InsecureSites
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Measures the first start after the install: how long from the app's process start until the
 * engine has installed uBlock Origin and until its background page runs, which is how long the
 * first pages wait (SPEC, "uBlock Origin, installed by default"). It means something only as the
 * first class after a fresh install, so it runs only when asked:
 *
 *     adb shell am instrument -w -e measureFirstStart true \
 *         -e class app.jrny.browser.measure.FirstStartTest \
 *         app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
 *
 * It prints one line, "first start: …", with each step in milliseconds after the process started.
 */
@RunWith(AndroidJUnit4::class)
class FirstStartTest {

    @Test
    fun measureTheFirstStart() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Runs only with -e measureFirstStart true", arguments.getString("measureFirstStart") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val since = { SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() }
        val atTest = since()
        onMain { Engine.runtime(context) }
        val prefs = context.getSharedPreferences("extensions", Context.MODE_PRIVATE)
        var installed = -1L
        var listed = -1L
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < deadline && installed < 0) {
            if (listed < 0 && onMain { Extensions.installed.isNotEmpty() }) listed = since()
            if (prefs.getBoolean("default-offered:uBlock0@raymondhill.net", false)) installed = since()
            Thread.sleep(10)
        }
        val heard = CountDownLatch(1)
        var running = false
        onMain { InsecureSites.backgroundStarted("uBlock0@raymondhill.net") { running = it; heard.countDown() } }
        heard.await(60, TimeUnit.SECONDS)
        val started = since()
        val line = "first start: test began $atTest, uBlock Origin listed $listed, installed $installed, background running=$running at $started"
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\n$line\n") })
    }
}
