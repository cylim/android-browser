package app.jrny.browser.ui

import app.jrny.browser.TestPages.settle
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.JrnyApplication
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.Profile
import app.jrny.browser.shortcut.HomeShortcut
import app.jrny.browser.shortcut.HomeShortcuts
import app.jrny.browser.window.WebApp
import app.jrny.browser.window.WebAppActivity
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Unlock on an Android 10 phone with a PIN and no fingerprint, face or iris sensor (SPEC, "Locks"):
 * Android's prompt can't ask there, so the screen lock's own check does. The emulator has a
 * fingerprint sensor, so the test says it has none, sets a PIN, and types into Android's real PIN
 * screen. Runs on Android 10 only.
 */
@RunWith(AndroidJUnit4::class)
class ScreenLockUnlockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as JrnyApplication
    private val profiles = app.repositories.profiles
    private lateinit var personal: Profile
    private val made = mutableListOf<HomeShortcut>()
    private val sensor = BiometricSensor.present

    @Before
    fun setUp() {
        assumeTrue("Android 10 only", Build.VERSION.SDK_INT < 30)
        BiometricSensor.present = { false }
        shell("locksettings set-pin $PIN")
        assertTrue("no PIN was set", secure())
        personal = runBlocking { profiles.activeProfile.filterNotNull().first() }
        runBlocking { profiles.update(personal.copy(locked = true)) }
    }

    @After
    fun tearDown() {
        if (Build.VERSION.SDK_INT >= 30) return
        onMain { windows().forEach { it.finish() } }
        // No PIN stays behind: the other tests expect a device without a screen lock.
        shell("locksettings clear --old $PIN")
        BiometricSensor.present = sensor
        runBlocking {
            made.forEach { app.repositories.shortcuts.remove(it) }
            profiles.update(personal.copy(locked = false))
        }
        assertTrue("the PIN stayed", !secure())
    }

    @Test
    fun theRightPinUnlocksAndAWrongPinOrBackDoesNot() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(15_000) { count("locked-screen") == 1 }

            compose.onNodeWithTag("unlock").performClick()
            awaitPinScreen()
            typePin("0000")
            Thread.sleep(2_000)
            assertTrue("a wrong PIN left the PIN screen", onPinScreen())
            // The first Back puts the keyboard away, the next leaves the PIN screen.
            repeat(3) { if (onPinScreen()) shell("input keyevent KEYCODE_BACK").also { Thread.sleep(1_000) } }
            awaitBack()
            compose.waitUntil(15_000) { count("unlock") == 1 }
            assertEquals("Back unlocked the Profile", 1, count("locked-screen"))
            assertTrue(onMain { browser()!!.activeProfile.value!!.locked })

            compose.onNodeWithTag("unlock").performClick()
            awaitPinScreen()
            typePin(PIN)
            awaitBack()
            compose.waitUntil(15_000) { count("locked-screen") == 0 && count("address") == 1 }
        }
    }

    @Test
    fun aWaitingWebAppWindowUnlocksWithThePin() {
        TestServer(mapOf("/app/" to "<title>Inbox</title>")).use { server ->
            val webApp = WebApp.of(server.url("/app/"), server.url("/app/"), server.url("/app/"), "Test Mail", null, "standalone", null, null)!!
            val shortcut = runBlocking { app.repositories.shortcuts.add(personal.id, server.url("/app/"), "Inbox", webApp) }!!.also { made += it }
            context.startActivity(HomeShortcuts.intent(context, shortcut).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            compose.waitUntil(15_000) { count("locked-screen") == 1 }

            compose.onNodeWithTag("unlock").performClick()
            awaitPinScreen()
            typePin("0000")
            settle(compose, 2_000)
            assertTrue("a wrong PIN left the PIN screen", onPinScreen())
            assertTrue("the window loaded behind a wrong PIN", server.requests.none { it.first.startsWith("/app/") })

            typePin(PIN)
            await("the web app shows its start", 30_000) { windows().firstOrNull()?.pages?.tab?.title == "Inbox" }
        }
    }

    private fun browser() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()?.browser

    private fun windows(): List<WebAppActivity> =
        Stage.values().flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }.filterIsInstance<WebAppActivity>().distinct()

    private fun count(tag: String): Int = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun secure() = onMain { context.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure }

    /** The window in front, as Android names it. */
    private fun focus() = (shell("dumpsys window").lineSequence() + shell("dumpsys activity activities").lineSequence())
        .filter { "mCurrentFocus" in it || "mResumedActivity" in it }.joinToString(" | ") { it.trim() }

    /** Android's PIN screen, which Settings shows, is the window in front. */
    private fun onPinScreen() = "com.android.settings" in focus()

    private fun awaitPinScreen() {
        val end = System.currentTimeMillis() + 15_000
        while (!onPinScreen()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Android's PIN screen didn't show: ${focus()}")
            Thread.sleep(250)
        }
    }

    private fun awaitBack() {
        val end = System.currentTimeMillis() + 15_000
        while (onPinScreen()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Android's PIN screen stayed: ${focus()}")
            Thread.sleep(250)
        }
    }

    private fun typePin(pin: String) {
        shell("input text $pin")
        shell("input keyevent KEYCODE_ENTER")
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private companion object {
        const val PIN = "1357"
    }
}
