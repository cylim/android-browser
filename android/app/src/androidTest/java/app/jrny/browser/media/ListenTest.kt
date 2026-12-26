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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.Tab
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Listen reads an article aloud through the test APK's own speech engine, in the real window
 * (SPEC, "Listen"): paragraph by paragraph, the one said marked on the reader page, with the
 * media notification, the bar's controls, the speed, the audio focus and the headphones. It never
 * reads with a voice that needs the network, and a Private Tab doesn't offer it.
 */
@RunWith(AndroidJUnit4::class)
class ListenTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val sentences = "Okapis live in the rainforest of the Congo. They eat leaves, fruit and fungi. Their stripes hide them in the shade. "
    private fun article(lang: String) =
        "<html lang=\"$lang\"><head><title>Okapis</title></head><body><nav>Home | News</nav><article><h1>Okapis</h1>" +
            (1..5).joinToString("") { "<p>Part $it. ${sentences.repeat(2)}</p>" } + "</article></body></html>"
    private val sounding = tonePage(
        "<audio id=a loop></audio><article><h1>Okapis</h1>" + (1..5).joinToString("") { "<p>Part $it. ${sentences.repeat(2)}</p>" } + "</article>",
        onTap = "a.play()",
    )
    private val server = TestServer(mapOf("/en" to article("en"), "/fr" to article("fr"), "/sound" to sounding, "/plain" to "<title>Plain</title><p>One short line.</p>"))
    private lateinit var browser: BrowserState
    private var tab: Tab? = null

    @Before
    fun setUp() {
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        Listen.engine = instrumentation.context.packageName
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
    }

    @After
    fun tearDown() {
        onMain { tab?.stopListening() }
        Listen.engine = null
        onMain { browser.updateSettings { it.copy(listenRate = 100) } }
        server.close()
    }

    /** Opens [path] as a link from another app does, in the Active Profile, once it has an article. */
    private fun open(path: String, private: Boolean = false): Tab {
        val url = server.url(path)
        compose.runOnUiThread {
            if (private) browser.openInPrivateTab(browser.activeProfile.value!!, url) else browser.openIncomingLink(url)
        }
        var shown: Tab? = null
        compose.waitUntil(15_000) {
            shown = onMain { browser.active.value?.selected?.takeIf { it.url == url && it.isPrivate == private }?.let(browser::tabFor) }
            shown != null
        }
        if (path != "/sound" && path != "/plain") await("the page has an article", 20_000) { shown!!.readerable }
        return shown!!.also { tab = it }
    }

    private fun menuListen() {
        compose.waitForIdle()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-listen").performScrollTo().performClick()
    }

    private fun listen(): Listen = onMain { tab!!.listen }!!

    /** Waits until Listen reads, and says what it does instead when it doesn't. */
    private fun awaitReading(tab: Tab) {
        await("Reader view shows", 20_000) { tab.reader != null }
        try {
            await("reading", 20_000) { tab.listen?.state == Listen.State.Reading && tab.listen?.media?.playing == true }
        } catch (e: AssertionError) {
            val said = onMain { "listen=${tab.listen?.state} playing=${tab.listen?.media?.playing} said=${tab.reader?.article?.say?.size}" }
            throw AssertionError("not reading: $said", e)
        }
    }

    private fun notification(): Notification? = context.getSystemService(NotificationManager::class.java)
        .activeNotifications.firstOrNull { it.id == MediaPlayback.NOTIFICATION_ID }?.notification

    /** The paragraph said now, once it moved past [after]. */
    private fun awaitParagraph(after: Int): Int {
        await("the next paragraph", 20_000) { tab!!.listen!!.paragraph > after }
        return onMain { tab!!.listen!!.paragraph }
    }

    @Test
    fun readsEachParagraphInTurnMarkedOnThePageAndControlledLikeAPagesSound() {
        val tab = open("/en")
        menuListen()
        awaitReading(tab)
        val listen = listen()
        assertEquals("the title comes first", "okapi-title", listen.paragraphs.first().id)
        assertEquals(6, listen.paragraphs.size)
        // The paragraph said is the one the reader page marks.
        val now = awaitParagraph(0)
        await("marked") { tab.reader?.marked == tab.listen?.paragraphs?.get(tab.listen!!.paragraph)?.id }
        assertTrue(onMain { listen.paragraphs[now].text.startsWith("Part ") })

        // The media notification is Listen's, and names the page.
        assertTrue(onMain { MediaPlayback.tab === tab })
        await("notification") { notification() != null }
        assertEquals("Okapis", notification()!!.extras.getString(Notification.EXTRA_TITLE))
        notification()!!.actions.single().actionIntent.send()
        await("paused") { !listen.media.playing }
        val paused = onMain { listen.paragraph }
        Thread.sleep(1_500)
        assertEquals("paused, it stays", paused, onMain { listen.paragraph })

        // The bar's Next goes on a paragraph, and marks it, while paused.
        compose.onNodeWithTag("listen-next").performClick()
        assertEquals(paused + 1, onMain { listen.paragraph })
        await("marked") { tab.reader?.marked == listen.paragraphs[paused + 1].id }
        compose.onNodeWithTag("listen-previous").performClick()
        assertEquals(paused, onMain { listen.paragraph })
        compose.onNodeWithTag("listen-play").performClick()
        await("playing") { listen.media.playing }

        // Headphones going away pause it, as they pause a page.
        onMain { MediaPlayback.noisy.onReceive(context, Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) }
        await("paused by the headphones") { !listen.media.playing }

        // The speed is the person's, kept in Settings.
        compose.onNodeWithTag("listen-speed").performClick()
        await("faster") { listen.rate == 125 }
        assertEquals(125, onMain { browser.settings.value.listenRate })

        compose.onNodeWithTag("listen-close").performClick()
        await("stopped") { tab.listen == null }
        await("notification gone") { notification() == null }
        assertNotNull("Reader view stays", onMain { tab.reader })
        await("no paragraph stays marked") { tab.reader?.marked == null }
    }

    @Test
    fun anotherAppTakingTheSoundPausesListenAndClosingReaderViewEndsIt() {
        val tab = open("/en")
        menuListen()
        awaitReading(tab)
        val audio = context.getSystemService(AudioManager::class.java)
        val other = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener { }
            .build()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(other))
        try {
            await("paused") { tab.listen?.media?.playing == false }
        } finally {
            audio.abandonAudioFocusRequest(other)
        }
        onMain { tab.listen!!.play() }
        await("playing again") { tab.listen?.media?.playing == true }
        onMain { tab.closeReader() }
        assertNull(onMain { tab.listen })
        await("notification gone") { notification() == null }
    }

    @Test
    fun aPagesOwnSoundPausesForListenAndGetsItsControlsBack() {
        val tab = open("/sound")
        await("page loaded") { tab.title == "song page" && !tab.isLoading }
        repeat(8) {
            if (!onMain { tab.media?.playing == true }) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { await("playing", 3_000) { tab.media?.playing == true } }
            }
        }
        await("the page plays") { tab.media?.playing == true }
        val page = onMain { tab.media!! }
        onMain { tab.listen(ReaderLook("#ffffff", "#000000", "#444444", "#0000ff"), 100) { throw AssertionError("no article") } }
        awaitReading(tab)
        await("the page paused") { !page.playing }
        assertTrue(onMain { tab.media === tab.listen!!.media })

        // Listen ends: the page's sound has its controls and notification back.
        onMain { tab.stopListening() }
        assertTrue(onMain { tab.media === page })
        await("the page's notification") { notification() != null && MediaPlayback.tab === tab }

        // The page plays again while Listen reads: the page's sound wins, and Listen stops.
        onMain { tab.listen(ReaderLook("#ffffff", "#000000", "#444444", "#0000ff"), 100) {} }
        awaitReading(tab)
        await("the page paused") { !page.playing }
        onMain { page.controls.play() }
        await("Listen stopped") { tab.listen == null }
        await("the page plays again") { tab.media === page && page.playing }
        onMain { page.controls.pause() }
    }

    @Test
    fun aLanguageWithOnlyANetworkVoiceIsNotRead() {
        val tab = open("/fr")
        menuListen()
        await("no voice", 20_000) { tab.listen?.state == Listen.State.NoVoice }
        compose.onNodeWithTag("listen-no-voice").assertExists()
        Thread.sleep(1_000)
        assertFalse(onMain { tab.listen!!.media.playing })
        assertTrue(onMain { MediaPlayback.tab !== tab })
    }

    @Test
    fun aProfileWithItsLockOnDoesNotOfferListenAndTurningTheLockOnStopsIt() {
        val tab = open("/en")
        menuListen()
        awaitReading(tab)
        val profile = onMain { browser.activeProfile.value!! }
        try {
            // The person turns the lock on while it reads: the text no longer goes to the speech app.
            compose.runOnUiThread { browser.update(profile.copy(locked = true)) }
            await("stopped by the lock") { tab.listen == null }
            await("notification gone") { notification() == null }
            // Unlocked to show the page again, the menu still offers no Listen.
            compose.runOnUiThread { browser.unlock(setOf(app.jrny.browser.profile.Lock.Profile(profile.id))) }
            compose.waitForIdle()
            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-find").assertExists()
            compose.onNodeWithTag("menu-listen").assertDoesNotExist()
        } finally {
            compose.runOnUiThread { browser.update(profile.copy(locked = false)) }
            await("lock off") { browser.activeProfile.value?.locked == false }
        }
    }

    /** On a page with no article, Listen is greyed out and says why. */
    @Test
    fun aPageWithoutAnArticleSaysWhyListenIsGreyedOut() {
        val shown = open("/plain")
        await("loaded") { !shown.isLoading && shown.title == "Plain" }
        compose.waitForIdle()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-listen").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Only for a page with an article, which Reader view can show").assertIsDisplayed()
    }

    @Test
    fun aPrivateTabDoesNotOfferListen() {
        open("/en", private = true)
        compose.waitForIdle()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-find").assertExists()
        compose.onNodeWithTag("menu-listen").assertDoesNotExist()
    }
}
