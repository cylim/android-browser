package app.jrny.browser.media

import android.app.Notification
import android.app.NotificationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.jrny.browser.patientComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A page that plays sound gets the media notification and the lock screen's controls, which
 * play and pause it, and a Private Tab's page is never named there (SPEC, "Media playback").
 */
@RunWith(AndroidJUnit4::class)
class MediaPlaybackTest {

    @get:Rule
    val compose = patientComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tab: Tab
    private var server: TestServer? = null
    private var shown by mutableStateOf<Tab?>(null)

    @After
    fun destroy() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server?.close()
        // The page's media ended with its Tab: the notification goes.
        TestPages.await("no media notification") { notification() == null }
    }

    /** Shows [tab] with [tonePage], played after a tap, or by itself with [autoplay], [muted] or not. */
    private fun show(tab: Tab, autoplay: Boolean = false, muted: Boolean = false) {
        val first = shown == null
        this.tab = tab
        compose.runOnUiThread { shown = tab }
        // A test sets its content once; a later Tab takes the first one's place.
        if (first) compose.setContent { shown?.let { key(it) { SessionHost(it.session) } } }
        val started = TestServer(mapOf("/page" to tonePage("<audio id=a loop${if (autoplay) " autoplay" else ""}${if (muted) " muted" else ""}></audio>", onTap = "a.play()")))
        server = started
        compose.runOnUiThread { tab.load(started.url("/page")) }
        TestPages.await("page loaded") { tab.title == "song page" && !tab.isLoading }
    }

    /** Shows [profile]'s Tab with the tone page, and taps it until it plays. */
    private fun playIn(profile: WebProfile) {
        show(TestPages.onMain { Tab(context, profile) })
        // A page that has only just loaded may not take touches yet: a person would tap again.
        repeat(5) {
            if (!TestPages.onMain { tab.media?.playing == true }) {
                TestPages.tapPage(tab)
                runCatching { TestPages.await("playing", 3_000) { tab.media?.playing == true } }
            }
        }
        TestPages.await("playing") { tab.media?.playing == true }
        TestPages.await("media notification") { notification() != null }
    }

    private fun notification(): Notification? = context.getSystemService(NotificationManager::class.java)
        .activeNotifications.firstOrNull { it.id == MediaPlayback.NOTIFICATION_ID }?.notification

    private fun lockScreen(): MediaController = TestPages.onMain { MediaController(context, MediaPlayback.session!!.sessionToken) }

    @Test
    fun aPlayingPageGetsControlsThatPauseAndPlayIt() {
        playIn(WebProfile.of(ProfileId("test-media")))

        assertEquals("song page", notification()!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        val controls = lockScreen()
        assertEquals("song page", controls.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE))

        // The lock screen's and a headset's buttons reach the page.
        controls.transportControls.pause()
        TestPages.await("paused") { tab.media?.playing == false }
        controls.transportControls.play()
        TestPages.await("playing again") { tab.media?.playing == true }
    }

    @Test
    fun aSiteAllowedSoundAutoplayPlaysByItselfAndOthersWaitForATap() {
        show(TestPages.onMain { Tab(context, WebProfile.of(ProfileId("test-media"))) }, autoplay = true)
        Thread.sleep(3_000)
        assertEquals("true", TestPages.runInPage(tab, "document.getElementById('a').paused"))
        // The address field can say so.
        assertTrue(TestPages.onMain { tab.autoplayBlocked })
        // The next page starts unmarked.
        compose.runOnUiThread { tab.load("data:text/html,<title>next</title>") }
        TestPages.await("next page") { tab.title == "next" && !tab.autoplayBlocked }
        compose.runOnUiThread { tab.destroy() }
        server?.close()

        // Each page comes from a server of its own, on a port of its own: the site is the one the Tab shows.
        val allowed = { site: SiteOrigin, _: Boolean -> site == SiteOrigin.of(server!!.url("/")) }
        show(TestPages.onMain { Tab(context, WebProfile.of(ProfileId("test-media")), autoplayFor = allowed) }, autoplay = true)
        TestPages.await("plays by itself") { tab.media?.playing == true }
        assertFalse(TestPages.onMain { tab.autoplayBlocked })
    }

    @Test
    fun mutedMediaPlaysByItselfUnlessAutoplayBlocksAudioAndVideo() {
        show(TestPages.onMain { Tab(context, WebProfile.of(ProfileId("test-media"))) }, autoplay = true, muted = true)
        // Once, on GitHub's slow Android 10 machine, the engine left a page's allowed media paused.
        // The cause isn't known, so the page gets three loads. A block would stop it on each.
        var played = mutedMediaPlays()
        repeat(2) {
            if (!played) {
                compose.runOnUiThread { tab.reload() }
                played = mutedMediaPlays()
            }
        }
        assertTrue("muted media stays paused", played)
        compose.runOnUiThread { tab.destroy() }
        server?.close()

        // Settings → Autoplay, "Block audio and video", for a site without its own choice.
        val blockAll = { _: SiteOrigin, audible: Boolean -> app.jrny.browser.site.Autoplay.BlockAll.allows(audible, site = null, cellular = false) }
        show(TestPages.onMain { Tab(context, WebProfile.of(ProfileId("test-media")), autoplayFor = blockAll) }, autoplay = true, muted = true)
        Thread.sleep(3_000)
        assertEquals("true", TestPages.runInPage(tab, "document.getElementById('a').paused"))
    }

    /** Whether the page's media starts within five seconds. Asked from this thread: the engine answers on the main one. */
    private fun mutedMediaPlays(): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (TestPages.runInPage(tab, "document.getElementById('a')?.paused") == "false") return true
            Thread.sleep(200)
        }
        return false
    }

    @Test
    fun aLockedProfilesPageIsNeverNamed() {
        TestPages.onMain { MediaPlayback.locked = { true } }
        try {
            playIn(WebProfile.of(ProfileId("test-media")))
            val shown = notification()!!.extras
            val metadata = lockScreen().metadata!!
            assertEquals("A page is playing", shown.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            assertEquals("A page is playing", metadata.getString(MediaMetadata.METADATA_KEY_TITLE))
            assertEquals(null, metadata.getString(MediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(null, shown.getCharSequence(Notification.EXTRA_TEXT))
        } finally {
            TestPages.onMain { MediaPlayback.locked = { false } }
        }
    }

    @Test
    fun aLockTurnedOnWhileAPagePlaysTakesItsNameOff() {
        playIn(WebProfile.of(ProfileId("test-media")))
        assertEquals("song page", notification()!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        try {
            // The page plays on behind the lock: no play, pause or title change comes after it.
            TestPages.onMain {
                MediaPlayback.locked = { true }
                MediaPlayback.relabel(context)
            }
            TestPages.await("unnamed") { notification()?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "A page is playing" }
            assertEquals("A page is playing", lockScreen().metadata!!.getString(MediaMetadata.METADATA_KEY_TITLE))
            assertEquals(null, lockScreen().metadata!!.getString(MediaMetadata.METADATA_KEY_ARTIST))
        } finally {
            TestPages.onMain { MediaPlayback.locked = { false } }
        }
    }

    @Test
    fun aPrivateTabsPageIsNeverNamed() {
        playIn(WebProfile.privateOf(ProfileId("test-media"), session = 1))

        val shown = notification()!!.extras
        val metadata = lockScreen().metadata!!
        val seen = listOf(
            shown.getCharSequence(Notification.EXTRA_TITLE),
            shown.getCharSequence(Notification.EXTRA_TEXT),
            metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
            metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
            metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
        ).joinToString(" | ")
        assertEquals("A Private Tab is playing", shown.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertFalse("the page is named: $seen", seen.contains("song") || seen.contains("127.0.0.1") || seen.contains(server!!.url("/").substringAfter("//").substringBefore(":")))
    }
}

/**
 * A page titled "song page" with [media], an element `a` that plays ten seconds of a 440 Hz tone,
 * and [onTap] run on a tap. The engine gives controls only to media that is audible and long
 * enough to be worth them.
 */
internal fun tonePage(media: String, onTap: String): String =
    "<title>song page</title>$media<script>" +
        "var rate=8000,n=rate*10,b=new Uint8Array(44+n),d=new DataView(b.buffer);" +
        "function s(o,t){for(var i=0;i<t.length;i++)b[o+i]=t.charCodeAt(i)}" +
        "s(0,'RIFF');d.setUint32(4,36+n,true);s(8,'WAVEfmt ');d.setUint32(16,16,true);d.setUint16(20,1,true);d.setUint16(22,1,true);" +
        "d.setUint32(24,rate,true);d.setUint32(28,rate,true);d.setUint16(32,1,true);d.setUint16(34,8,true);s(36,'data');d.setUint32(40,n,true);" +
        "for(var i=0;i<n;i++)b[44+i]=128+100*Math.sin(2*Math.PI*440*i/rate);" +
        "var a=document.getElementById('a');a.src=URL.createObjectURL(new Blob([b],{type:'audio/wav'}));" +
        "document.onclick=function(){$onTap}</script>"
