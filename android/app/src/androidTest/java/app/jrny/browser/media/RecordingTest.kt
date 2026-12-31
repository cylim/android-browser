package app.jrny.browser.media

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.LiveTabLimit
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A page that uses the camera marks its Tab and gets a notification that names its site and
 * Profile, never a Private Tab's or a locked Profile's, and whose "Stop" ends the recording and
 * makes the site ask again (SPEC, "Camera and microphone").
 */
@RunWith(AndroidJUnit4::class)
class RecordingTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val settingsFile = "test-settings-${System.nanoTime()}"
    private val iconFolder = java.io.File(context.cacheDir, "test-site-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private var browser: BrowserState? = null
    private val server = TestServer(mapOf("/cam" to CAMERA_PAGE), loopback = true)

    @Before
    fun setUp() {
        // Android's own prompt is a system dialog a test can't answer, so the app already has the camera.
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { repositories.profiles.ensureFirstProfile("Personal") }
    }

    @After
    fun tearDown() {
        onMain { browser?.destroy() }
        // The recording ended with its Tab: the notification goes.
        await("no recording notification") { notification() == null }
        runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        server.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
    }

    private fun newBrowser(): BrowserState {
        val preferences = context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE)
        val services = BrowserServices(
            context, repositories, FakeDownloader(), PrivateTabs(), SettingsRepository(preferences), LinkWrapperRepository(preferences),
            SearchSuggestions { _, _ -> emptyList() }, app.jrny.browser.icons.SiteIconStore(iconFolder), LiveTabLimit.MOST,
            scope = servicesScope,
        )
        return onMain { BrowserState(context, services, scope) }.also { browser = it }
    }

    private fun shownTab(browser: BrowserState): Pair<TabId, Tab> {
        await("active Profile") { browser.active.value != null }
        val id = onMain { browser.active.value!!.selected.id }
        return id to onMain { browser.tabFor(browser.active.value!!.selected).also { browser.shown(id) } }
    }

    /** Loads the camera page in [tab] and answers its ask, until the page records. */
    private fun record(tab: Tab) {
        onMain { tab.load(server.url("/cam")) }
        await("asked") { tab.permissionAsk != null }
        // As the window answers it: granted, and closed.
        onMain {
            tab.permissionAsk!!.grant()
            tab.closePermissionAsk()
        }
        await("recording") { tab.title == "recording" && tab.recording == setOf(RecordingDevice.Camera) }
        await("recording notification") { notification() != null }
    }

    private fun notification(): Notification? = context.getSystemService(NotificationManager::class.java)
        .activeNotifications.firstOrNull { it.id == Recording.ID }?.notification

    private fun shownText(): String = notification()!!.extras.let {
        "${it.getCharSequence(Notification.EXTRA_TITLE)} | ${it.getCharSequence(Notification.EXTRA_TEXT)}"
    }

    @Test
    fun aNotificationAnEndedProcessLeftGoesWhenTheAppStarts() {
        // As a process that Android ended while a page recorded leaves it, naming the site and Profile.
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(Recording.CHANNEL, "recording", NotificationManager.IMPORTANCE_LOW))
        val leftOver = Notification.Builder(context, Recording.CHANNEL).setSmallIcon(app.jrny.browser.R.drawable.ic_notification)
            .setContentTitle("Using your camera").setContentText("meet.example in Work").setOngoing(true).build()
        manager.notify("left-over", Recording.ID, leftOver)
        await("left over shown") { manager.activeNotifications.any { it.tag == "left-over" } }

        val browser = newBrowser()
        await("left over gone") { manager.activeNotifications.none { it.tag == "left-over" } }

        // A page that records now still gets its own.
        val (_, tab) = shownTab(browser)
        val profile = onMain { browser.active.value!!.profile }
        runBlocking { repositories.siteSettings.set(profile.id, SiteOrigin.of(server.url("/"))!!, SiteSetting.Camera, true) }
        record(tab)
        assertEquals("Using your camera | 127.0.0.1 in Personal", shownText())
    }

    @Test
    fun aRecordingTabIsMarkedAndNamedAndStopEndsItAndAsksAgain() {
        val browser = newBrowser()
        val (id, tab) = shownTab(browser)
        val profile = onMain { browser.active.value!!.profile }
        runBlocking { repositories.siteSettings.set(profile.id, SiteOrigin.of(server.url("/"))!!, SiteSetting.Camera, true) }
        record(tab)

        assertEquals(setOf(RecordingDevice.Camera), onMain { browser.recordingIn(id) })
        assertEquals("Using your camera | 127.0.0.1 in Personal", shownText())
        // The lock screen says only which device is on.
        assertEquals("Using your camera", notification()!!.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

        // "Stop" on the notification ends it: the page loads again, and the site the Profile
        // allows asks the person before it records again.
        notification()!!.actions.single().actionIntent.send()
        await("stopped") { tab.recording.isEmpty() }
        await("notification gone") { notification() == null }
        await("asked again") { tab.permissionAsk?.decided == false }
        assertTrue(onMain { browser.recordingIn(id) }.isEmpty())
    }

    /** Opening more Tabs than the limit keeps live never ends a recording, nor does a memory warning (SPEC, "Tabs"). */
    @Test
    fun aRecordingTabStaysLiveWhenOtherTabsOpenAndThroughAMemoryWarning() {
        val browser = newBrowser()
        val (id, tab) = shownTab(browser)
        record(tab)
        val profile = onMain { browser.active.value!!.profile }
        val others = (0..onMain { browser.liveTabLimit }).map {
            val before = onMain { browser.active.value!!.selected.id }
            onMain { browser.openTab(profile) }
            await("a new Tab shown") { browser.active.value?.selected?.id != before }
            shownTab(browser).first
        }
        assertEquals(others.size, others.toSet().size)
        assertTrue(onMain { browser.isLive(id) })
        assertFalse(onMain { browser.isLive(others.first()) })
        onMain { browser.memoryWarning(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
        assertTrue(onMain { browser.isLive(id) })
        assertEquals(setOf(RecordingDevice.Camera), onMain { tab.recording })
    }

    @Test
    fun aLockedProfilesRecordingNamesNoSiteOrProfile() {
        val browser = newBrowser()
        val (_, tab) = shownTab(browser)
        val profile = onMain { browser.active.value!!.profile }
        record(tab)
        assertTrue(shownText().contains("in Personal"))

        onMain { browser.update(profile.copy(locked = true)) }
        await("relabelled") { shownText() == "Using your camera | In a locked Profile" }
        onMain { browser.update(profile.copy(locked = false)) }
        await("named again") { shownText() == "Using your camera | 127.0.0.1 in Personal" }
    }

    @Test
    fun aPrivateTabsRecordingNamesNoSiteOrProfile() {
        val browser = newBrowser()
        shownTab(browser)
        val profile = onMain { browser.active.value!!.profile }
        onMain { browser.openPrivateTab(profile) }
        await("private tab selected") { browser.active.value?.selected?.isPrivate == true }
        val (_, tab) = shownTab(browser)
        record(tab)

        assertEquals("Using your camera | In a Private Tab", shownText())
        assertFalse(shownText().contains("127.0.0.1"))
    }

    companion object {
        /** A page on 127.0.0.1, a secure origin, that keeps the camera once it has it. */
        const val CAMERA_PAGE = "<title>asking</title><script>navigator.mediaDevices.getUserMedia({video:true})" +
            ".then(function(s){window.kept=s;document.title='recording'},function(e){document.title='denied'})</script>"
    }
}
