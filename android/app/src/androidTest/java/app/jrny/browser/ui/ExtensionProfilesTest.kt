package app.jrny.browser.ui

import app.jrny.browser.tab.firstWindow

import androidx.compose.ui.test.assertTextEquals

import app.jrny.browser.TestPages.settle
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import app.jrny.browser.patientComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadSource
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.ExtensionLimits
import app.jrny.browser.engine.Extensions
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebExtension
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * An extension limited to some Profiles (SPEC, "Extensions", ADR 0009), with the real window,
 * BrowserState and engine, and a real extension from the debug build (`src/debug/assets/limit-test`):
 * it marks each page it runs in and keeps every web address it sees, from its requests and its
 * Tabs, in its own storage. Limited to Work, it must never see anything of Personal.
 */
@RunWith(AndroidJUnit4::class)
class ExtensionProfilesTest {

    @get:Rule
    val compose = patientComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val settingsFile = "test-extension-profiles-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = java.io.File(context.cacheDir, "test-extension-profiles-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private val downloader = FakeDownloader()
    private lateinit var browser: BrowserState
    private lateinit var services: BrowserServices

    private val server = TestServer(
        mapOf(
            "/personal" to "<title>personal</title>",
            "/personal-again" to "<title>personal again</title>",
            "/personal-new" to "<title>personal new</title>",
            "/work" to "<title>work</title>",
            "/work-again" to "<title>work again</title>",
        ),
    )

    @Before
    fun start() {
        uninstall(LIMITED)
        uninstall(COOKIES)
        runBlocking { repositories.profiles.ensureFirstProfile("Personal") }
        services = BrowserServices(context, repositories, downloader, PrivateTabs(), settings, linkWrappers, SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(iconFolder), scope = servicesScope)
        browser = onMain { BrowserState(context, services, scope) }
        compose.setContent { CompositionLocalProvider(LocalAuthenticator provides NoAuthenticator) { JrnyTheme { BrowserScreen(browser) } } }
    }

    @After
    fun close() {
        try {
            uninstall(LIMITED)
            uninstall(COOKIES)
            onMain { browser.destroy() }
            runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
            onMain { Extensions.limits = ExtensionLimits.NONE }
        } finally {
            database.close()
            context.deleteSharedPreferences(settingsFile)
            iconFolder.deleteRecursively()
            server.close()
        }
    }

    @Test
    fun anExtensionLimitedToWorkSeesNothingOfPersonal() {
        val limited = install(LIMITED)
        val personal = active()
        val (work, switchMs) = createWorkAndLimit(limited)
        // Turned on with Work's page open, it runs in that page too.
        assertEquals("\"on\"", mark(tabOfSelected()))

        // In Personal it is off before the page loads: no mark, and nothing of the page reaches it.
        switchTo(personal)
        val personalTab = loadInSelected("/personal", "personal")
        val personalId = browser.active.value!!.selected.id
        assertEquals("the limited extension ran in Personal", "\"none\"", mark(personalTab))

        // Back in Work it runs, and Personal's page was unloaded first, so no Tab lists it.
        val backMs = switchTo(work)
        val report = reportAfterLoading("/work-again", "work again")
        assertTrue("the extension saw nothing of Work: $report", report.toString().contains("/work-again"))
        assertNothingOfPersonal(report)
        assertFalse("Personal's Tab stayed live beside the extension", browser.isLive(personalId))

        // Personal's Tab loads again when shown, still without the extension.
        switchTo(personal)
        await("Personal's page again") { browser.tabFor(browser.active.value!!.selected).let { !it.isLoading && it.title == "personal" } }
        assertEquals("\"none\"", mark(tabOfSelected()))
        loadInSelected("/personal-again", "personal again")
        assertEquals("\"none\"", mark(tabOfSelected()))
        switchTo(work)
        assertNothingOfPersonal(reportAfterLoading("/work", "work"))
        status("switch to Work, extension limited: first ${switchMs}ms, back ${backMs}ms")
    }

    @Test
    fun withTwoWindowsAnExtensionLimitedToWorkRunsOnlyWhileTheOtherWindowsPersonalPageIsAway() {
        val limited = install(LIMITED)
        val personal = active()
        val (work) = createWorkAndLimit(limited)
        fun on() = Extensions.installed.first { it.id == LIMITED_ID }.metaData.enabled
        assertTrue(onMain { on() })
        // A second window shows Personal beside Work's window (SPEC, "Two browser windows").
        val second = onMain { BrowserState(context, services, scope, restoredProfile = personal.id) }
        try {
            await("Personal in the second window") { second.active.value?.profile?.id == personal.id }
            val shown = onMain { second.active.value!!.selected }
            val page = onMain {
                second.started()
                second.tabFor(shown).also { second.shown(shown.id) }
            }
            await("off beside Personal's page", timeoutMs = 30_000) { !on() }
            // Work's window takes the focus: the extension stays off while Personal's page is on screen.
            onMain { browser.focused() }
            Thread.sleep(2_000)
            assertFalse("the extension ran beside Personal's page", onMain { on() })
            assertTrue(onMain { second.isLive(shown.id) })
            // Its row in Work's window says why it is off.
            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
            compose.onNodeWithTag("setting-extensions").performScrollTo().performClick()
            compose.onNodeWithTag("extension-state-$LIMITED_ID", useUnmergedTree = true).performScrollTo()
                .assertTextEquals("Paused while Personal shows in the other window")

            // The second window leaves the screen: its page unloads, and then the extension runs.
            onMain { second.stopped() }
            await("on once Personal's page is gone", timeoutMs = 30_000) { on() && !second.isLive(shown.id) }
            assertNothingOfPersonal(reportAfterLoading("/work-again", "work again"))

            // Back on screen, its Tab is shown again, and the extension stops before its page loads.
            onMain { second.started() }
            await("the shown Tab asked for again") { second.shownReloads == 1 }
            val again = onMain { second.tabFor(shown).also { second.shown(shown.id) } }
            assertTrue(again !== page)
            await("off again", timeoutMs = 30_000) { !on() }
        } finally {
            onMain { second.destroy() }
        }
    }

    @Test
    fun whateverStateTheEngineWasLeftInAnotherProfilesPageLoadsOnlyOnceTheExtensionStopped() {
        val limited = install(LIMITED)
        val personal = active()
        val (work) = createWorkAndLimit(limited)
        switchTo(personal)
        // As after a crash between the gate's steps: the engine still runs it while Personal shows.
        onMain { scope.launch { Extensions.setAppOn(LIMITED_ID, true) } }
        await("on again") { Extensions.installed.first { it.id == LIMITED_ID }.metaData.enabled }

        // A Tab of Personal goes live without being shown, so nothing else turns the extension off.
        onMain { browser.openInNewTab(browser.active.value!!.selected, server.url("/personal-new")) }
        await("opened behind") { browser.openedBehind != null }
        val behind = onMain { browser.tabFor(browser.openedBehind!!) }
        await("new page", timeoutMs = 30_000) { !behind.isLoading && behind.title == "personal new" }
        assertEquals("\"none\"", mark(behind))
        assertFalse(Extensions.installed.first { it.id == LIMITED_ID }.metaData.enabled)
        switchTo(work)
        assertNothingOfPersonal(reportAfterLoading("/work", "work"))
    }

    @Test
    fun aPageOpenedWhileASavedPageWaitsForTheExtensionToStopStays() {
        val limited = install(LIMITED)
        val personal = active()
        val (work) = createWorkAndLimit(limited)
        switchTo(personal)
        loadInSelected("/personal", "personal")
        switchTo(work)
        val saved = runBlocking { repositories.tabs.tabs(firstWindow(personal.id)).first().single() }
        await("Personal's Tab unloaded") { !browser.isLive(saved.id) }

        // Shown again, its saved page waits until the extension stops. Another page opens in it at once.
        onMain { browser.switchTo(personal) }
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (onMain { browser.activeProfile.value?.id } != personal.id) {
            check(SystemClock.elapsedRealtime() < deadline) { "Personal didn't become the Active Profile" }
            Thread.sleep(2)
        }
        val tab = onMain {
            assertNull("the extension already stopped: the test is too late", browser.extensionGate.serving.value)
            browser.tabFor(saved).also { it.load(server.url("/personal-new")) }
        }
        await("serving Personal", timeoutMs = 30_000) { browser.extensionGate.serving.value == personal.id }
        try {
            await("new page", timeoutMs = 30_000) { !tab.isLoading && tab.title == "personal new" }
            Thread.sleep(2_000)
        } catch (e: AssertionError) {
            throw AssertionError("The Tab shows ${onMain { tab.url }}, titled \"${onMain { tab.title }}\"", e)
        }
        assertEquals("the saved page replaced the one opened since", "personal new", onMain { tab.title })
        assertEquals(server.url("/personal-new"), onMain { tab.url })
    }

    @Test
    fun anotherProfilesDownloadEndsBeforeTheExtensionStarts() {
        val limited = install(LIMITED)
        val personal = active()
        val (work) = createWorkAndLimit(limited)
        switchTo(personal)
        loadInSelected("/personal", "personal")
        // A file of Personal still coming from the engine.
        val sender = PipedOutputStream()
        val body = PipedInputStream(sender)
        val personalTab = tabOfSelected()
        onMain {
            val shown = browser.active.value!!.selected
            browser.saveDownload(shown, personalTab, DownloadRequest(server.url("/personal"), "big.zip", "application/zip", -1, source = DownloadSource.Response(body)))
        }
        try {
            onMain { browser.switchTo(work) }
            await("Work active") { browser.activeProfile.value?.id == work.id }
            settle(compose, 2_000)
            assertNull("the extension started beside Personal's download", browser.extensionGate.serving.value)
            assertFalse(Extensions.installed.first { it.id == LIMITED_ID }.metaData.enabled)
            sender.write("the file".toByteArray())
        } finally {
            // The download's reader waits on it: a failure must not leave it waiting.
            sender.close()
        }
        await("serving Work") { browser.extensionGate.serving.value == work.id }
        await("on in Work") { Extensions.installed.first { it.id == LIMITED_ID }.metaData.enabled }
        assertEquals("the file", String(downloader.received.single().bytes))
    }

    @Test
    fun anExtensionThatReadsCookiesCantBeLimitedAndSaysWhy() {
        val cookies = install(COOKIES)
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        val work = active()
        onMain { browser.setExtensionProfiles(cookies, setOf(work.id)) }
        Thread.sleep(500)
        assertFalse(onMain { browser.extensionLimits.value!!.isLimited(COOKIES_ID) })

        openPanelOf(COOKIES_ID)
        compose.onNodeWithTag("extension-cannot-limit").performScrollTo()
        compose.onNodeWithTag("extension-profile-${work.id.value}").assertDoesNotExist()
        // Its own settings and data are one set for every Profile, and the panel says so.
        compose.onNodeWithTag("extension-one-store").performScrollTo().assertIsDisplayed()
    }

    /** A backup made by hand can't limit an extension that reads cookies either; others keep theirs. */
    @Test
    fun aRestoredBackupCantLimitAnExtensionThatReadsCookies() {
        install(COOKIES)
        active()
        val made = runBlocking { services.backups.snapshot() }
        val handMade = made.copy(
            extensionLimits = listOf(
                app.jrny.browser.backup.BackupExtensionLimit(COOKIES_ID, listOf(0)),
                app.jrny.browser.backup.BackupExtensionLimit(LIMITED_ID, listOf(0)),
            ),
        )
        runBlocking { services.backups.restore(handMade, app.jrny.browser.backup.ImportMode.Replace, allows = false) }
        val kept = runBlocking { repositories.extensionLimits.limits.first { LIMITED_ID in it.chosen } }
        assertFalse("the backup limited the extension that reads cookies: $kept", kept.isLimited(COOKIES_ID))
    }

    @Test
    fun untickingAProfileLimitsTheExtensionAndTheLastTickStays() {
        install(LIMITED)
        val personal = active()
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        val work = active()
        openPanelOf(LIMITED_ID)
        compose.onNodeWithTag("extension-profile-${personal.id.value}").performScrollTo().performClick()
        await("limited to Work") { browser.extensionLimits.value?.chosen?.get(LIMITED_ID) == setOf(work.id) }
        compose.onNodeWithTag("extension-profile-${work.id.value}").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("It keeps one set of settings and data for all the Profiles it works in. What it saves in one, the others can see.").performScrollTo().assertIsDisplayed()
        // Ticking every Profile again is every Profile, new ones too.
        compose.onNodeWithTag("extension-profile-${personal.id.value}").performScrollTo().performClick()
        await("every Profile") { browser.extensionLimits.value?.isLimited(LIMITED_ID) == false }
    }

    @Test
    fun withNothingLimitedASwitchAsksTheEngineNothing() {
        install(LIMITED)
        val personal = active()
        loadInSelected("/personal", "personal")
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        val ms = switchTo(personal)
        assertEquals(0, browser.extensionGate.engineCalls)
        assertEquals("\"on\"", mark(tabOfSelected()))
        status("switch, nothing limited: ${ms}ms")
    }

    // ---- Helpers ----

    /** Makes Work, shows a page there, and limits [limited] to it; how long until it ran. */
    private fun createWorkAndLimit(limited: WebExtension): Pair<Profile, Long> {
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        val work = active()
        // The extensions follow the page shown: a Start Page leaves the last Profile's on screen.
        loadInSelected("/work", "work")
        val start = SystemClock.elapsedRealtime()
        onMain { browser.setExtensionProfiles(limited, setOf(work.id)) }
        await("limit saved") { Extensions.limits.isLimited(LIMITED_ID) }
        compose.waitForIdle()
        await("serving Work") { browser.extensionGate.serving.value == work.id }
        return work to SystemClock.elapsedRealtime() - start
    }

    /** Switches to [profile] and waits until its extensions are as chosen; how long that took. */
    private fun switchTo(profile: Profile): Long {
        val start = SystemClock.elapsedRealtime()
        onMain { browser.switchTo(profile) }
        await("${profile.name} active") { browser.activeProfile.value?.id == profile.id && browser.active.value?.profile?.id == profile.id }
        compose.waitForIdle()
        await("serving ${profile.name}", timeoutMs = 30_000) { browser.extensionGate.serving.value == profile.id }
        return SystemClock.elapsedRealtime() - start
    }

    private fun active(): Profile {
        // Its Tabs come a moment after the Profile itself. Until then a page would load in the last one's.
        await("active Profile and its Tabs") { browser.active.value.let { it != null && it.profile.id == browser.activeProfile.value?.id } }
        // The window draws the Active Profile's Tab, and says it is shown, only as it composes.
        compose.waitForIdle()
        return onMain { browser.activeProfile.value!! }
    }

    private fun tabOfSelected(): Tab = onMain { browser.tabFor(browser.active.value!!.selected) }

    private fun loadInSelected(path: String, title: String): Tab {
        await("Tab shown") { browser.active.value != null }
        val tab = tabOfSelected()
        onMain { tab.load(server.url(path)) }
        // The engine may hold the first request until the content blocker's lists are read.
        await("$path loaded", timeoutMs = 60_000) { !tab.isLoading && tab.title == title }
        return tab
    }

    /** "on" once the limited extension's content script ran in [tab]'s page, else "none". */
    private fun mark(tab: Tab): String {
        // Its content script runs when the page is done; give it the time it takes in Work.
        Thread.sleep(1_500)
        return runInPage(tab, "document.documentElement.dataset.limitTest || 'none'").orEmpty()
    }

    /** What the extension has seen, as its content script leaves it on the page at [path]. */
    private fun reportAfterLoading(path: String, title: String): JSONObject {
        val tab = loadInSelected(path, title)
        val end = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < end) {
            // The page's answer comes as JSON: here, a string.
            val report = runInPage(tab, "document.documentElement.dataset.limitTestReport || ''")?.let { org.json.JSONArray("[$it]").getString(0) }
            if (!report.isNullOrEmpty()) return JSONObject(report)
            Thread.sleep(250)
        }
        throw AssertionError("the extension left no report on $path")
    }

    private fun assertNothingOfPersonal(report: JSONObject) {
        assertFalse("the extension saw Personal: $report", report.toString().contains("/personal"))
    }

    private fun openPanelOf(id: String) {
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-extensions").performScrollTo().performClick()
        compose.onNodeWithTag("extension-$id").performScrollTo().performClick()
        compose.onNodeWithTag("panel-Extension").assertExists()
    }

    private fun install(id: String): WebExtension {
        val done = CountDownLatch(1)
        onMain { Engine.runtime(context).webExtensionController.installBuiltIn(LOCATIONS.getValue(id)).accept({ done.countDown() }, { done.countDown() }) }
        assertTrue("not installed", done.await(30, TimeUnit.SECONDS))
        await("listed", timeoutMs = 30_000) { Extensions.installed.any { it.id == id } }
        return onMain { Extensions.installed.first { it.id == id } }
    }

    private fun uninstall(id: String) {
        val present = onMain { Extensions.installed.firstOrNull { it.id == id } }
        val done = CountDownLatch(1)
        onMain {
            Engine.runtime(context).webExtensionController.list().accept({ all ->
                val found = all.orEmpty().firstOrNull { it.id == id }
                if (found == null) done.countDown() else Engine.runtime(context).webExtensionController.uninstall(found).accept({ done.countDown() }, { done.countDown() })
            }, { done.countDown() })
        }
        done.await(30, TimeUnit.SECONDS)
        if (present != null) await("removed") { Extensions.installed.none { it.id == id } }
    }

    /** Shows [text] in the test run's output, as a timing. */
    private fun status(text: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "\n$text\n") })
    }

    private object NoAuthenticator : Authenticator {
        override val available = false
        override fun ask(title: String, onUnlocked: () -> Unit) {}
    }

    private companion object {
        const val LIMITED_ID = "limit-test@okapi.jrny.app"
        const val COOKIES_ID = "limit-test-cookies@okapi.jrny.app"
        const val LIMITED = LIMITED_ID
        const val COOKIES = COOKIES_ID
        val LOCATIONS = mapOf(
            LIMITED_ID to "resource://android/assets/limit-test/",
            COOKIES_ID to "resource://android/assets/limit-test-cookies/",
        )
    }
}
