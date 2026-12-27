package app.jrny.browser.media

import app.jrny.browser.LeavesTabsAsFound
import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * In the real window, a page's sound goes on with another app in front and with the screen off,
 * the media notification's Pause and Play reach it there, another app that takes the sound pauses
 * it, and unplugging headphones pauses it (SPEC, "Media playback").
 */
@RunWith(AndroidJUnit4::class)
class BackgroundPlaybackTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var server: TestServer? = null
    private lateinit var tab: Tab

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText().trim()

    @Before
    fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        // The screen comes back on for the next test, whatever this one left.
        if (!context.getSystemService(PowerManager::class.java).isInteractive) shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        if (::tab.isInitialized) onMain { tab.media?.controls?.pause() }
        server?.close()
    }

    /** Opens the tone page as a link from another app does, and taps it until it plays. */
    private fun play(page: String = tonePage("<audio id=a loop></audio>", onTap = "a.play()")) {
        val started = TestServer(mapOf("/page" to page)).also { server = it }
        val url = started.url("/page")
        compose.activityRule.scenario.onActivity { it.browser!!.openIncomingLink(url) }
        var shown: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                shown = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor)
            }
            shown != null
        }
        tab = shown!!
        await("page loaded") { tab.title == "song page" && !tab.isLoading }
        // The first Tab may open with the keyboard up for an address; a tap on the page is what plays.
        repeat(8) {
            if (!onMain { tab.media?.playing == true }) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { await("playing", 3_000) { tab.media?.playing == true } }
            }
        }
        await("playing") { tab.media?.playing == true }
        await("media notification") { notification() != null && MediaPlaybackService.running != null }
    }

    private fun notification(): Notification? = context.getSystemService(NotificationManager::class.java)
        .activeNotifications.firstOrNull { it.id == MediaPlayback.NOTIFICATION_ID }?.notification

    /** Where the page's tone is now, in seconds. The tone loops every 10. */
    private fun at(): Double = TestPages.runInPage(tab, "document.getElementById('a').currentTime")!!.toDouble()

    /** True when the page's tone moved on over three seconds. */
    private fun goesOn(): Boolean {
        val before = at()
        Thread.sleep(3_000)
        val after = at()
        // The tone loops, so a wrap counts as moving on too.
        return after != before
    }

    /** The button on the notification: Pause while the page plays, Play while it doesn't. */
    private fun pressNotificationButton() = notification()!!.actions.single().actionIntent.send()

    @Test
    fun soundGoesOnWithAnotherAppInFrontAndTheNotificationPausesIt() {
        play()
        // Another app comes in front: the window stops.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(3_000)
        assertTrue("the page stopped playing", onMain { tab.media?.playing == true })
        assertNotNull("the service ended", MediaPlaybackService.running)
        assertTrue("the tone stood still", goesOn())

        // The notification's Pause reaches the page with the window stopped, and Play again.
        pressNotificationButton()
        await("paused") { tab.media?.playing == false }
        assertEquals("true", TestPages.runInPage(tab, "document.getElementById('a').paused"))
        await("the button plays") { notification()?.actions?.singleOrNull()?.title?.toString() == "Play" }
        pressNotificationButton()
        await("playing again") { tab.media?.playing == true }
        assertTrue("the tone stood still", goesOn())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    /** A page that pauses its sound when it is told it is hidden, as YouTube's mobile site does. */
    private val pausesWhenHidden = tonePage(
        "<audio id=a loop></audio>",
        onTap = "a.play()",
    ) + "<script>document.addEventListener('visibilitychange',function(){if(document.hidden)a.pause()})</script>"

    /**
     * The worry: a page that pauses when it is hidden, as YouTube's mobile site does, would stop
     * when the person leaves Okapi. The engine doesn't tell a page that plays that it is hidden
     * when the window goes, so it plays on with no setting (SPEC, "Media playback"). An engine
     * update that starts to fails here.
     */
    @Test
    fun aPageThatPausesWhenHiddenPlaysOnWhenThePersonLeaves() {
        play(pausesWhenHidden)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(3_000)
        assertEquals("the page is still shown to itself", "false", TestPages.runInPage(tab, "document.hidden"))
        assertTrue("the page paused itself", onMain { tab.media?.playing == true })
        assertTrue("the tone stood still", goesOn())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        // The page does pause once the engine says it is hidden, as for a Tab in the background.
        onMain { tab.session.setActive(false) }
        await("the page paused itself once hidden") { tab.media?.playing == false }
        onMain { tab.session.setActive(true) }
    }

    @Test
    fun soundGoesOnWithTheScreenOff() {
        play()
        val power = context.getSystemService(PowerManager::class.java)
        shell("input keyevent KEYCODE_SLEEP")
        await("screen off") { !power.isInteractive }
        Thread.sleep(3_000)
        assertTrue("the page stopped playing", onMain { tab.media?.playing == true })
        assertNotNull("the service ended", MediaPlaybackService.running)
        assertTrue("the tone stood still", goesOn())
        pressNotificationButton()
        await("paused") { tab.media?.playing == false }
    }

    @Test
    fun anotherAppTakingTheSoundPausesThePage() {
        play()
        val audio = context.getSystemService(AudioManager::class.java)
        val other = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener { }
            .build()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(other))
        try {
            await("paused") { tab.media?.playing == false }
        } finally {
            audio.abandonAudioFocusRequest(other)
        }
        // A later play asks for the sound again, and keeps it.
        onMain { tab.media?.controls?.play() }
        await("playing again") { tab.media?.playing == true }
        Thread.sleep(2_000)
        assertTrue(onMain { tab.media?.playing == true })
    }

    /**
     * A notification's sound asks only to lower other sound for a moment. Android 12 can't lower
     * the engine's sound by itself and tells Okapi instead, which plays on: the screen going off
     * played such a sound on Android 12 and paused the page (g20 at f71773c6).
     */
    @Test
    fun aNotificationsSoundLetsThePagePlayOn() {
        play()
        val audio = context.getSystemService(AudioManager::class.java)
        val ding = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setOnAudioFocusChangeListener { }
            .build()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(ding))
        try {
            Thread.sleep(2_000)
            assertTrue("the page paused for a notification's sound", onMain { tab.media?.playing == true })
            assertTrue("the tone stood still", goesOn())
        } finally {
            audio.abandonAudioFocusRequest(ding)
        }
    }

    @Test
    fun unpluggingHeadphonesPausesThePage() {
        play()
        // Android sends this only to a receiver that is registered, and to no app's broadcast.
        assertTrue("no receiver for headphones", noisyReceivers() > 0)
        onMain { MediaPlayback.noisy.onReceive(context, Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) }
        await("paused") { tab.media?.playing == false }
        // Paused, the page has nothing to stop: the receiver goes.
        await("receiver gone") { noisyReceivers() == 0 }
    }

    @Test
    fun aTapOnTheNotificationShowsThePlayingTabInItsProfile() {
        play()
        var browser: app.jrny.browser.BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        val playing = browser!!.activeProfile.value!!
        // The person goes on in another Profile.
        compose.runOnUiThread { browser!!.create("Work", app.jrny.browser.profile.ProfileLook()) }
        try {
            await("Work active") { browser!!.activeProfile.value?.name == "Work" }
            // Another app's intent with a key this process didn't make shows nothing.
            context.startActivity(
                Intent(context, MainActivity::class.java).setAction(MediaPlayback.ACTION_SHOW).putExtra(Recording.EXTRA_KEY, "forged")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            Thread.sleep(2_000)
            assertEquals("Work", onMain { browser!!.activeProfile.value?.name })

            notification()!!.contentIntent.send()
            await("the playing Tab shows") {
                browser!!.activeProfile.value?.id == playing.id && browser!!.active.value?.selected?.let(browser!!::tabFor) === tab
            }
        } finally {
            // The app's own database outlives the test: Work goes again.
            compose.runOnUiThread { browser!!.profiles.value.filter { it.name == "Work" }.forEach { browser!!.delete(it) } }
            await("Work deleted") { browser!!.profiles.value.none { it.name == "Work" } }
        }
    }

    /** How many of Okapi's registered receivers listen for headphones going away, as Android lists them. */
    private fun noisyReceivers(): Int = shell("dumpsys activity broadcasts")
        .split("Receiver Resolver Table").first()
        // Each list starts "* ReceiverList{<hash> <pid> <process>/<uid>/...}".
        .split(Regex("\n\\s*\\* ReceiverList"))
        .count { " ${context.packageName}/" in it.substringBefore('\n') && "android.media.AUDIO_BECOMING_NOISY" in it }
}
