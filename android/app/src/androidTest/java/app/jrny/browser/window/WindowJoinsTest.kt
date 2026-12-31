package app.jrny.browser.window

import app.jrny.browser.TestPages.settle
import android.content.Intent
import androidx.compose.ui.test.hasTestTag
import app.jrny.browser.patientEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.jrny.browser.BrowserState
import app.jrny.browser.JrnyApplication
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.ExtensionLimits
import app.jrny.browser.engine.Extensions
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.shortcut.HomeShortcut
import app.jrny.browser.shortcut.HomeShortcuts
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A web app or Custom Tab window holds the same rules as the browser window (SPEC, "Locks",
 * "Extensions"): a closed lock unloads a locked Profile's window, and an extension limited to
 * some Profiles never sees a window of another Profile, whichever Profile the browser shows.
 */
@RunWith(AndroidJUnit4::class)
class WindowJoinsTest {
    @get:Rule
    val compose = patientEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as JrnyApplication
    private val profiles = app.repositories.profiles
    private lateinit var personal: Profile
    private val made = mutableListOf<HomeShortcut>()
    private var work: Profile? = null

    private val pages = mapOf(
        "/app/" to "<title>Inbox</title>",
        "/app/second" to "<title>Second</title>",
        "/personal" to "<title>personal</title>",
    )

    @Before
    fun setUp() {
        uninstall()
        personal = runBlocking { profiles.activeProfile.filterNotNull().first() }
    }

    @After
    fun tearDown() {
        onMain { windows().forEach { it.finish() } }
        uninstall()
        onMain { Extensions.limits = ExtensionLimits.NONE }
        runBlocking {
            made.forEach { app.repositories.shortcuts.remove(it) }
            profiles.update(personal.copy(locked = false))
            work?.let { profiles.delete(it.id) }
            profiles.activate(personal.id)
        }
    }

    @Test
    fun anExtensionLimitedToPersonalSeesNoWindowOfWork() {
        TestServer(pages).use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var found: BrowserState? = null
                await("the browser") { scenario.onActivity { found = it.browser }; found?.active?.value != null }
                val browser = found!!
                val created = TestPages.createBehind(app.services, personal.id) { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).also { work = it } }
                await("Personal shown") { browser.activeProfile.value?.id == personal.id }
                val limited = install()
                onMain { browser.setExtensionProfiles(limited, setOf(personal.id)) }
                await("limit saved") { Extensions.limits.isLimited(LIMITED_ID) }
                await("serving Personal", 30_000) { browser.extensionGate.serving.value == personal.id }

                // Work's web app opens over the browser: the extension is off before its page loads.
                open(server, created)
                await("the web app shows its start", 30_000) { window()?.pages?.tab?.let { !it.isLoading && it.title == "Inbox" } == true }
                val shown = onMain { window()!! }
                assertEquals("the limited extension ran in Work's window", "\"none\"", mark(onMain { shown.pages!!.tab }))

                // Back in the browser, Work's window unloads before the extension runs again.
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                await("serving Personal again", 30_000) { browser.extensionGate.serving.value == personal.id }
                assertNull("Work's window stayed live beside the extension", onMain { shown.pages })
                val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
                onMain { tab.load(server.url("/personal")) }
                await("Personal's page", 60_000) { !tab.isLoading && tab.title == "personal" }
                val report = report(tab)
                assertTrue("the extension didn't run in Personal: $report", report.contains("/personal"))
                // Another test's Personal web app may still be open: only Work's address counts.
                assertFalse("the extension saw Work's window: $report", report.contains(server.url("/app/")))

                // The window loads its page again when it comes back, still without the extension.
                open(server, created, clear = false)
                await("the web app shows its page again", 30_000) { shown.pages?.tab?.let { !it.isLoading && it.title == "Inbox" } == true }
                assertEquals("\"none\"", mark(onMain { shown.pages!!.tab }))
            }
        }
    }

    @Test
    fun aClosedLockUnloadsALockedProfilesWindow() {
        TestServer(pages).use { server ->
            runBlocking { profiles.update(personal.copy(locked = true)) }
            open(server, personal.copy(locked = true))
            compose.waitUntil(15_000) { count("locked-screen") == 1 }
            compose.onNodeWithTag("unlock").performClick()
            await("the web app shows its start", 30_000) { window()?.pages?.tab?.title == "Inbox" }
            val shown = onMain { window()!! }
            val tab = onMain { shown.pages!!.tab }
            onMain { tab.load(server.url("/app/second")) }
            await("its second page") { !tab.isLoading && tab.title == "Second" }

            // The person leaves the window: its lock closes, and no page of it stays live.
            onMain { shown.moveTaskToBack(true) }
            await("the window unloads", 15_000) { shown.pages == null }
            val asked = server.requests.size

            // Back, it is covered, and loads nothing until the unlock, then the page it showed.
            open(server, personal.copy(locked = true), clear = false)
            compose.waitUntil(15_000) { count("locked-screen") == 1 }
            settle(compose, 1_000)
            assertEquals("the window loaded before the unlock", asked, server.requests.size)
            compose.onNodeWithTag("unlock").performClick()
            await("the page it showed", 30_000) { shown.pages?.tab?.let { !it.isLoading && it.title == "Second" } == true }
        }
    }

    /**
     * A lock turned on while the web app is behind closes it with its task, which takes its old
     * picture out of Recents. Opened again, it shows the lock and loads nothing before the unlock.
     */
    @Test
    fun aLockTurnedOnLaterCoversAnOpenWindow() {
        TestServer(pages).use { server ->
            open(server, personal)
            await("the web app shows its start", 30_000) { window()?.pages?.tab?.title == "Inbox" }
            val shown = onMain { window()!! }
            onMain { shown.moveTaskToBack(true) }
            await("the window is behind") { !shown.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }

            // The person turns the lock on in the browser while the window waits behind.
            runBlocking { profiles.update(personal.copy(locked = true)) }
            await("the window closes", 15_000) { shown.isDestroyed }
            val tasks = context.getSystemService(android.app.ActivityManager::class.java).appTasks
            assertTrue("the web app's task and its picture stayed in Recents", tasks.none { it.taskInfo?.baseActivity?.className == WebAppActivity::class.java.name })
            val asked = server.requests.size

            open(server, personal, clear = false)
            compose.waitUntil(15_000) { count("locked-screen") == 1 }
            settle(compose, 1_000)
            assertEquals("the window loaded before the unlock", asked, server.requests.size)
        }
    }

    private fun windows(): List<WebAppActivity> =
        Stage.values().flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }.filterIsInstance<WebAppActivity>().distinct()

    /** The web app on screen. Call it on the main thread, as [await] does. */
    private fun window(): WebAppActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<WebAppActivity>().firstOrNull()

    private fun count(tag: String): Int = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    /** Opens [profile]'s web app at [server]'s `/app/` as its Home Screen Shortcut does; [clear] starts its task anew. */
    private fun open(server: TestServer, profile: Profile, clear: Boolean = true) {
        val shortcut = made.firstOrNull { it.profileId == profile.id } ?: run {
            val webApp = WebApp.of(server.url("/app/"), server.url("/app/"), server.url("/app/"), "Test Mail", null, "standalone", null, null)!!
            runBlocking { app.repositories.shortcuts.add(profile.id, server.url("/app/"), "Inbox", webApp) }!!.also { made += it }
        }
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or if (clear) Intent.FLAG_ACTIVITY_CLEAR_TASK else 0
        context.startActivity(HomeShortcuts.intent(context, shortcut).addFlags(flags))
    }

    /** "on" once the limited extension's content script ran in [tab]'s page, else "none". */
    private fun mark(tab: Tab): String {
        Thread.sleep(1_500)
        return runInPage(tab, "document.documentElement.dataset.limitTest || 'none'").orEmpty()
    }

    /** What the limited extension has seen, as its content script leaves it on [tab]'s page. */
    private fun report(tab: Tab): String {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            val report = runInPage(tab, "document.documentElement.dataset.limitTestReport || ''")?.let { org.json.JSONArray("[$it]").getString(0) }
            if (!report.isNullOrEmpty()) return report
            Thread.sleep(250)
        }
        throw AssertionError("the extension left no report")
    }

    private fun install(): org.mozilla.geckoview.WebExtension {
        val done = CountDownLatch(1)
        onMain { Engine.runtime(context).webExtensionController.installBuiltIn(LOCATION).accept({ done.countDown() }, { done.countDown() }) }
        assertTrue("not installed", done.await(30, TimeUnit.SECONDS))
        await("listed", 30_000) { Extensions.installed.any { it.id == LIMITED_ID } }
        return onMain { Extensions.installed.first { it.id == LIMITED_ID } }
    }

    private fun uninstall() {
        val done = CountDownLatch(1)
        onMain {
            Engine.runtime(context).webExtensionController.list().accept({ all ->
                val found = all.orEmpty().firstOrNull { it.id == LIMITED_ID }
                if (found == null) done.countDown() else Engine.runtime(context).webExtensionController.uninstall(found).accept({ done.countDown() }, { done.countDown() })
            }, { done.countDown() })
        }
        done.await(30, TimeUnit.SECONDS)
        runBlocking { app.repositories.extensionLimits.forget(LIMITED_ID) }
    }

    private companion object {
        const val LIMITED_ID = "limit-test@okapi.jrny.app"
        const val LOCATION = "resource://android/assets/limit-test/"
    }
}
