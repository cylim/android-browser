package app.jrny.browser.window

import app.jrny.browser.autofill.CheckoutForms
import app.jrny.browser.tab.firstWindow

import app.jrny.browser.TestPages.settle
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import app.jrny.browser.patientEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.jrny.browser.AccessibleWindows
import app.jrny.browser.BrowsingData
import app.jrny.browser.JrnyApplication
import app.jrny.browser.MainActivity
import app.jrny.browser.MemoryPressure
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.media.tonePage
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.ui.SessionViews
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import app.jrny.browser.BrowserState
import app.jrny.browser.LeavesTabsAsFound
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Custom Tabs (SPEC, "Custom Tabs") opened by another app, [TestCustomTabClient], which runs as an
 * app of its own: the Profile a Site Rule names, the caller's bar and items, "Open in Okapi", a
 * locked Profile, and that the caller learns nothing and can't preload a page.
 */
@RunWith(AndroidJUnit4::class)
class CustomTabTest {
    @get:Rule
    val compose = patientEmptyComposeRule()

    // "Open in Okapi" moves the page to a Tab of the browser, which the next class would find.
    // No window of this class is left when the rule runs, so it closes those Tabs in the database.
    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { error("a Custom Tab test has no browser window of its own") }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as JrnyApplication
    private val profiles = app.repositories.profiles
    private val results = CopyOnWriteArrayList<Intent>()
    private val items = CopyOnWriteArrayList<Intent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == TestCustomTabClient.ACTION_RESULT) results += intent else items += intent
        }
    }
    private lateinit var personal: Profile
    private var work: Profile? = null

    @Before
    fun setUp() {
        val filter = IntentFilter(TestCustomTabClient.ACTION_RESULT).apply { addAction(TestCustomTabClient.ACTION_ITEM) }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        // The app makes its first Profile as it starts.
        personal = runBlocking { profiles.activeProfile.filterNotNull().first() }
    }

    @After
    fun tearDown() {
        context.unregisterReceiver(receiver)
        onMain {
            customTab()?.finish()
            // "Open in Okapi" leaves the browser window over the next test class's window.
            listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED).forEach { stage ->
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).filterIsInstance<MainActivity>().forEach(Activity::finish)
            }
        }
        runBlocking {
            work?.let { profiles.delete(it.id) }
            profiles.activate(personal.id)
        }
    }

    private fun customTab(): CustomTabActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<CustomTabActivity>().firstOrNull()

    /** Waits for the Custom Tab to show [url], and gives its window. */
    private fun shown(url: String): PageWindowState {
        await("the Custom Tab shows $url", 20_000) {
            results.firstNotNullOfOrNull { it.getStringExtra("error") }?.let { throw AssertionError("The client failed: $it") }
            customTab()?.pages?.tab?.url == url
        }
        return onMain { customTab()!!.pages!! }
    }

    private fun makeWork(): Profile =
        TestPages.createBehind(app.services, personal.id) { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).also { work = it } }

    @Test
    fun aSiteRulesAddressOpensInItsProfileAndLeavesTheActiveProfile() {
        TestServer(mapOf("/work" to "<title>Work page</title>")).use { server ->
            val work = makeWork()
            val pattern = SitePattern.parse(android.net.Uri.parse(server.url("/work")).host!!)!!
            runBlocking { app.repositories.siteRules.save(null, pattern, work.id) }
            try {
                TestCustomTabClient.start(context, server.url("/work"), true)
                val window = shown(server.url("/work"))
                assertEquals(work.id, window.profile.id)
                // The page is in the Work Profile's store and history, and Personal stays the Active Profile.
                assertEquals("jrny-profile-${work.id.value}", window.tab.profile.name)
                await("the visit is in Work's history") { runBlocking { app.repositories.history.visits(work.id).first() }.any { it.url == server.url("/work") } }
                assertEquals(personal.id, runBlocking { profiles.activeProfile.first() }!!.id)
                // The caller's title and colors show, with its button.
                compose.waitUntil(10_000) { runCatching { compose.onNodeWithText("Work page").assertExists() }.isSuccess }
                compose.onNodeWithTag("window-action").assertExists()
            } finally {
                runBlocking { app.repositories.siteRules.ruleFor(server.url("/work"), app.services.linkWrappers.list.value.wrappers)?.let { app.repositories.siteRules.delete(it) } }
            }
        }
    }

    /**
     * With two browser windows, a Custom Tab without a Site Rule opens in the Profile of the window
     * used last (SPEC, "Two browser windows"), whichever is the database's Active Profile.
     */
    /** A Custom Tab hands a checkout form to the password manager as the browser window does (SPEC, "Filling forms"). */
    @Test
    fun aCustomTabsCheckoutFormIsHandedToThePasswordManagerWhichFillsIt() {
        val before = CheckoutForms.usePasswordManager()
        try {
            CheckoutForms.server().use { server ->
                TestCustomTabClient.start(context, server.url("/checkout"), false)
                val tab = shown(server.url("/checkout")).tab
                await("the checkout page loaded") { tab.title == "checkout" && !tab.isLoading }
                // The rule's clock drives every composition here, the Custom Tab's too, so let it run.
                compose.waitUntil(10_000) { SessionViews.viewOf(tab.session) != null }
                val host = android.net.Uri.parse(server.url("/checkout")).host!!
                assertEquals(CheckoutForms.expected(host), CheckoutForms.tapName(tab))
                CheckoutForms.pickTestAddress()
                CheckoutForms.assertFilled(tab)
            }
        } finally {
            CheckoutForms.restore(before)
        }
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    @Test
    fun itsBarMenuAndFindBarPassTheAccessibilityChecks() {
        TestServer(mapOf("/a" to "<title>A</title><p>Page")).use { server ->
            TestCustomTabClient.start(context, server.url("/a"), true)
            val window = shown(server.url("/a"))
            await("the page loaded") { !window.tab.isLoading && window.tab.title == "A" }
            settle(compose, 500)
            AccessibleWindows.check("the Custom Tab")
            compose.onNodeWithTag("window-menu").performClick()
            compose.onNodeWithTag("window-find").assertExists()
            settle(compose, 500)
            AccessibleWindows.check("its menu")
            compose.onNodeWithTag("window-find").performClick()
            settle(compose, 500)
            AccessibleWindows.check("Find in page")
        }
    }

    @Test
    fun aCustomTabOpensItsAddressWithoutTrackingParameters() {
        TestServer(mapOf("/c?id=7" to "<title>C</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/c?id=7&fbclid=1"), false)
            shown(server.url("/c?id=7"))
            assertEquals(emptyList<String>(), server.requests.map { it.first }.filter { "fbclid" in it })
        }
    }

    @Test
    fun withTwoWindowsACustomTabOpensInTheProfileOfTheWindowUsedLast() {
        TestServer(mapOf("/a" to "<title>A</title>", "/b" to "<title>B</title>")).use { server ->
            val work = makeWork()
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
            val first = onMain { BrowserState(context, app.services, scope, restoredProfile = personal.id) }
            val second = onMain { BrowserState(context, app.services, scope, restoredProfile = work.id) }
            try {
                await("both windows show their Profile") { first.active.value?.profile?.id == personal.id && second.active.value?.profile?.id == work.id }
                onMain { second.focused() }
                TestCustomTabClient.start(context, server.url("/a"), true)
                assertEquals("the window used last shows Work", work.id, shown(server.url("/a")).profile.id)
                assertEquals(personal.id, runBlocking { profiles.activeProfile.first() }!!.id)
                onMain { customTab()?.finish() }
                await("the Custom Tab closed") { customTab() == null }

                onMain { first.focused() }
                TestCustomTabClient.start(context, server.url("/b"), true)
                assertEquals(personal.id, shown(server.url("/b")).profile.id)
            } finally {
                onMain {
                    first.destroy()
                    second.destroy()
                }
                runBlocking { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin() }
            }
        }
    }

    @Test
    fun theCallersItemGetsOnlyTheAddressAndTheCallerHearsOnlyNavigationEvents() {
        TestServer(mapOf("/a" to "<title>A</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/a"), true)
            val window = shown(server.url("/a"))
            assertEquals(personal.id, window.profile.id)
            // The load ends before the person acts, so its "finished" is told before the result.
            await("the page loaded") { !window.tab.isLoading && window.tab.title == "A" }
            compose.onNodeWithTag("window-menu").performClick()
            compose.onNodeWithTag("window-item-0").performClick()
            await("the caller's item opens") { items.isNotEmpty() }
            assertEquals(server.url("/a"), items.single().getStringExtra("data"))
            // Closing gives the caller no result and no data.
            await("the Custom Tab is back after the item") { customTab() != null }
            compose.onNodeWithTag("window-close").performClick()
            await("the caller hears the Custom Tab closed") { results.isNotEmpty() }
            assertEquals(Activity.RESULT_CANCELED, results.single().getIntExtra("code", 99))
            assertNull(results.single().getStringExtra("data"))
            // Its session heard only what Chrome tells, with no extras: shown, then the load
            // started and finished. What it hears after the result reaches it isn't counted.
            val events = results.single().getStringArrayListExtra("events").orEmpty()
            assertTrue(events.toString(), events.all { it.startsWith("nav ") && it.endsWith(" 0") })
            val kinds = events.map { it.split(' ')[1].toInt() }
            assertEquals(listOf(CustomTabEvents.TAB_SHOWN, CustomTabEvents.NAVIGATION_STARTED, CustomTabEvents.NAVIGATION_FINISHED), kinds.take(3))
        }
    }

    /** A load that fails tells the caller so, with no address, as Chrome does. */
    @Test
    fun aFailedLoadTellsTheCallerOnlyThatItFailed() {
        val gone = TestServer(emptyMap(), loopback = true)
        val address = gone.url("/gone")
        gone.close()
        TestCustomTabClient.start(context, address, true)
        val window = shown(address)
        await("the load failed", 30_000) { window.tab.loadError != null && !window.tab.isLoading }
        onMain { customTab()?.finish() }
        await("the caller hears the Custom Tab closed") { results.isNotEmpty() }
        val kinds = results.single().getStringArrayListExtra("events").orEmpty().map { it.split(' ')[1].toInt() }
        assertTrue(kinds.toString(), CustomTabEvents.NAVIGATION_FAILED in kinds && CustomTabEvents.NAVIGATION_FINISHED !in kinds)
    }

    /** A load cut short by its page process crashing tells the caller it failed, not that it finished. */
    @Test
    fun aLoadWhosePageProcessCrashesTellsTheCallerItFailed() =
        aLoadWhosePageProcessEndsTellsTheCallerItFailed { it.contentDelegate!!.onCrash(it) }

    /** A load cut short by Android ending its page process for memory tells the caller it failed. */
    @Test
    fun aLoadWhosePageProcessAndroidEndsTellsTheCallerItFailed() =
        aLoadWhosePageProcessEndsTellsTheCallerItFailed { it.contentDelegate!!.onKill(it) }

    private fun aLoadWhosePageProcessEndsTellsTheCallerItFailed(end: (org.mozilla.geckoview.GeckoSession) -> Unit) {
        TestServer(mapOf("/slow" to "slow:20000:<title>slow</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/slow"), true)
            val window = shown(server.url("/slow"))
            await("the load started") { window.tab.isLoading }
            onMain { end(window.tab.session) }
            await("the load ended") { !window.tab.isLoading }
            onMain { customTab()?.finish() }
            await("the caller hears the Custom Tab closed") { results.isNotEmpty() }
            val kinds = results.single().getStringArrayListExtra("events").orEmpty().map { it.split(' ')[1].toInt() }
            assertTrue(kinds.toString(), CustomTabEvents.NAVIGATION_STARTED in kinds && CustomTabEvents.NAVIGATION_FAILED in kinds && CustomTabEvents.NAVIGATION_FINISHED !in kinds)
        }
    }

    /**
     * GeckoView 162 keeps a closed session that a page view showed for good. A window that stayed
     * behind it would keep its screen and pages' objects, and a long run of Custom Tabs filled the
     * memory until Android ended the app.
     */
    @Test
    fun aClosedCustomTabLeavesNothingOfItsWindowInMemory() {
        TestServer(mapOf("/gone" to "<title>Gone</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/gone"), false)
            shown(server.url("/gone"))
            val closed = onMain { java.lang.ref.WeakReference(customTab()!!).also { it.get()!!.finish() } }
            // The wait is Compose's: the window's effects end on the test's clock, which holds the
            // window until it moves.
            compose.waitUntil(20_000) {
                Runtime.getRuntime().gc()
                closed.get() == null
            }
        }
    }

    @Test
    fun aCustomTabWhosePageCrashesSaysSoAndCloseClosesIt() {
        // Each load names itself anew, so the test sees that the page loaded again.
        TestServer(mapOf("/dies" to "<title>Dies</title><script>document.title='loaded '+performance.timeOrigin</script>")).use { server ->
            TestCustomTabClient.start(context, server.url("/dies"), false)
            val tab = shown(server.url("/dies")).tab
            // Twice at once: the first end counts as Android's and loads the page again once the
            // window shows the new session, the second as a crash (TabTest). The test's clock
            // draws the window's frames, so the waits are Compose's.
            var before = ""
            repeat(2) {
                compose.waitUntil(15_000) { onMain { tab.title.startsWith("loaded ") && tab.title != before && !tab.isLoading } }
                before = onMain { tab.title }
                val dying = onMain { tab.session }
                onMain { dying.load(org.mozilla.geckoview.GeckoSession.Loader().uri("about:crashcontent").flags(org.mozilla.geckoview.GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE)) }
                compose.waitUntil(15_000) { onMain { tab.session !== dying } }
            }
            compose.waitUntil(5_000) { onMain { tab.crashed } }
            compose.waitUntil(15_000) { runCatching { compose.onNodeWithTag("page-crashed").assertIsDisplayed() }.isSuccess }
            compose.onNodeWithTag("page-crashed-close").performClick()
            await("the Custom Tab closed") { customTab() == null }
        }
    }

    @Test
    fun openInOkapiOpensTheAddressAsAFullTabOfTheProfile() {
        TestServer(mapOf("/o" to "<title>O</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/o"), false)
            shown(server.url("/o"))
            compose.onNodeWithTag("window-menu").performClick()
            compose.onNodeWithTag("window-open-in-okapi").performClick()
            await("a Tab of Personal opens the address", 20_000) {
                runBlocking { app.repositories.tabs.tabs(firstWindow(personal.id)).first() }.any { it.url == server.url("/o") && it.selected }
            }
            await("the Custom Tab closed") { customTab() == null }
        }
    }

    /**
     * A locked Profile's window floats with its fullscreen video, as the browser's does, and
     * opening the floating window again closes the lock and unloads the page (SPEC, "Locks").
     */
    @Test
    fun aPlayingFullscreenVideoFloatsWhenThePersonLeavesAndTheLockClosesOnReturn() {
        val page = tonePage("<video id=a loop style='width:100%;height:50vh'></video>", onTap = "a.play();a.requestFullscreen()")
        TestServer(mapOf("/video" to page)).use { server ->
            runBlocking { profiles.update(personal.copy(locked = true)) }
            try {
                TestCustomTabClient.start(context, server.url("/video"), false)
                compose.waitUntil(15_000) { runCatching { compose.onNodeWithTag("unlock").assertExists() }.isSuccess }
                // The emulator has no screen lock, so Android's prompt lets the person through at once.
                compose.onNodeWithTag("unlock").performClick()
                val tab = shown(server.url("/video")).tab
                await("loaded") { tab.title == "song page" && !tab.isLoading }
                // The test's clock draws the window's frames, so the page view comes in a compose wait.
                compose.waitUntil(15_000) { onMain { SessionViews.viewOf(tab.session) != null } }
                repeat(5) {
                    if (!onMain { tab.fullscreen != null && tab.media?.playing == true }) {
                        TestPages.tapPage(tab)
                        runCatching { await("fullscreen and playing", 3_000) { tab.fullscreen != null && tab.media?.playing == true } }
                    }
                }
                await("fullscreen and playing") { tab.fullscreen != null && tab.media?.playing == true }
                val window = onMain { customTab()!! }
                // The window learns that it may float at its next frame.
                compose.waitForIdle()
                // Home, as the person presses it. Read to the end, so the key has been sent when the wait starts.
                InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME")
                    .let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { out -> out.readBytes() } }
                await("floating") { window.isInPictureInPictureMode }
                // The video plays on in the floating window, and nothing covers it.
                Thread.sleep(1_000)
                await("still playing") { tab.media?.playing == true }
                assertTrue(onMain { window.pages != null })
                // The person opens it again. A test can't tap Android's floating window, so it gives
                // the activity the call Android makes then.
                onMain { window.onPictureInPictureModeChanged(false, window.resources.configuration) }
                assertNull(onMain { window.pages })
                onMain { window.finish() }
            } finally {
                runBlocking { profiles.update(personal.copy(locked = false)) }
            }
        }
    }

    @Test
    fun aCustomTabOfAProfileWithoutALockStaysOutOfTheCallersRecentsPicture() {
        assumeTrue("Android 10 to 12 could only block screenshots too", Build.VERSION.SDK_INT >= 33)
        TestServer(mapOf("/open" to "<title>Open</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/open"), false)
            assertFalse(shown(server.url("/open")).profile.locked)
            assertFalse("a lock turned on later can't reach the caller's card", onMain { customTab()!!.recentsPreview })
        }
    }

    @Test
    fun aLockedProfileAsksForTheUnlockBeforeAnythingLoads() {
        TestServer(mapOf("/locked" to "<title>Secret</title>")).use { server ->
            runBlocking { profiles.update(personal.copy(locked = true)) }
            try {
                TestCustomTabClient.start(context, server.url("/locked"), false)
                compose.waitUntil(15_000) { runCatching { compose.onNodeWithTag("locked-screen").assertExists() }.isSuccess }
                settle(compose, 1_000)
                assertTrue("nothing loads behind the lock", server.requests.none { it.first == "/locked" })
                assertNull(onMain { customTab()?.pages })
                // The emulator has no screen lock, so Android's prompt lets the person through at once.
                compose.onNodeWithTag("unlock").performClick()
                shown(server.url("/locked"))
            } finally {
                runBlocking { profiles.update(personal.copy(locked = false)) }
            }
        }
    }

    /** Behind the lock nothing loads, so the caller's session hears only that the Custom Tab shows. */
    @Test
    fun aLockedProfilesCustomTabTellsItsCallerOnlyThatItShows() {
        TestServer(mapOf("/locked" to "<title>Secret</title>")).use { server ->
            runBlocking { profiles.update(personal.copy(locked = true)) }
            try {
                TestCustomTabClient.start(context, server.url("/locked"), true)
                compose.waitUntil(15_000) { runCatching { compose.onNodeWithTag("locked-screen").assertExists() }.isSuccess }
                settle(compose, 1_000)
                onMain { customTab()?.finish() }
                await("the caller hears the Custom Tab closed") { results.isNotEmpty() }
                // "Hidden" comes as the window stops, which may be after the result.
                val kinds = results.single().getStringArrayListExtra("events").orEmpty().map { it.split(' ')[1].toInt() }
                assertEquals(listOf(CustomTabEvents.TAB_SHOWN), kinds.filter { it != CustomTabEvents.TAB_HIDDEN })
            } finally {
                runBlocking { profiles.update(personal.copy(locked = false)) }
            }
        }
    }

    @Test
    fun aWindowBehindTheBrowserUnloadsWhenMemoryRunsShortAndLoadsAgainWhenShown() {
        TestServer(mapOf("/page" to "<title>Window page</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/page"), false)
            shown(server.url("/page"))
            val window = onMain { customTab()!! }
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()

            /** The browser's own window comes in front of it, runs [warn], and goes, and the window's page loads again. */
            fun behindTheBrowser(what: String, warn: () -> Unit) {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                await("the window behind the browser") { monitor.getLifecycleStageOf(window) == Stage.STOPPED }
                onMain(warn)
                await("the window unloaded on $what") { window.pages == null }
                assertEquals(0, onMain { OpenWindows.livePages })
                onMain { monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().forEach(Activity::finish) }
                val again = shown(server.url("/page"))
                await("the page loaded again") { again.tab.title == "Window page" && !again.tab.isLoading }
            }
            // Android's own warning, which reaches a hidden window on every version.
            behindTheBrowser("Android's warning") { window.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) }
            // In front the browser hears nothing from Android since Android 14. The engine's page
            // process ending is the sign.
            behindTheBrowser("the page process ending") { MemoryPressure.pageProcessEnded() }
        }
    }

    @Test
    fun aWindowInFrontKeepsItsPageThroughAMemoryWarning() {
        TestServer(mapOf("/page" to "<title>Window page</title>")).use { server ->
            TestCustomTabClient.start(context, server.url("/page"), false)
            val pages = shown(server.url("/page"))
            onMain { customTab()!!.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
            onMain { MemoryPressure.pageProcessEnded() }
            Thread.sleep(500)
            assertEquals(pages, onMain { customTab()?.pages })
            assertEquals(1, onMain { OpenWindows.livePages })
        }
    }

    @Test
    fun aCustomTabOfAnythingButAWebPageOpensNothing() {
        val before = runBlocking { app.repositories.tabs.tabs(firstWindow(personal.id)).first() }.map { it.id }
        val hostile = listOf(
            "javascript:alert(document.cookie)",
            "file:///data/data/${context.packageName}/databases/jrny.db",
            "content://${context.packageName}.files/shared/a.png",
            "intent://x#Intent;scheme=https;package=${context.packageName};end",
            "data:text/html,<script>alert(1)</script>",
            "about:config",
        )
        for (address in hostile) {
            val session = android.os.Bundle().apply { putBinder(CustomTabRequest.EXTRA_SESSION, null) }
            context.startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address)).setClass(context, LinkActivity::class.java)
                    .putExtras(session).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        settle(compose, 3_000)
        assertNull(onMain { customTab() })
        assertEquals(before, runBlocking { app.repositories.tabs.tabs(firstWindow(personal.id)).first() }.map { it.id })
    }

    @Test
    fun aPlainLinkStillOpensAsATabInTheBrowserWindow() {
        TestServer(mapOf("/plain" to "<title>plain</title>")).use { server ->
            // As another app sends a link without asking for a Custom Tab.
            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(server.url("/plain"))).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("a Tab of Personal opens the link", 20_000) {
                runBlocking { app.repositories.tabs.tabs(firstWindow(personal.id)).first() }.any { it.url == server.url("/plain") && it.selected }
            }
            assertNull(onMain { customTab() })
        }
    }

    /**
     * An ephemeral Custom Tab (SPEC, "Custom Tabs") has a private store of its own: it meets none
     * of the Profile's cookies, the next one meets none of its own, and it writes no history. Its
     * window can't be captured, and "Open in Private Tab" takes its page to a Private Tab.
     */
    /**
     * Clearing the Profile's cookies loads the Custom Tab's page again, signed out: a page left
     * running would keep what it knew and could write it back (SPEC, "Clear browsing data").
     */
    @Test
    fun clearingTheProfilesCookiesLoadsTheCustomTabAgainSignedOut() {
        TestServer(mapOf("/set" to "set-cookie:shop=1", "/echo" to "echo-cookies")).use { server ->
            TestCustomTabClient.start(context, server.url("/set"), false)
            val window = shown(server.url("/set"))
            val activity = onMain { customTab()!! }
            await("signed in") { window.tab.title == "cookie set" }
            onMain { window.tab.load(server.url("/echo")) }
            // Another test can leave a cookie of its own for this host in the Profile.
            await("the page heard its cookie") { window.tab.title?.removePrefix("cookies:")?.split(';')?.map(String::trim)?.contains("shop=1") == true }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    var browser: app.jrny.browser.BrowserState? = null
                    await("the browser") { scenario.onActivity { browser = it.browser }; browser?.active?.value != null }
                    onMain { browser!!.clearBrowsingData(personal, setOf(BrowsingData.Cookies)) }
                    // Nothing loads it but the clear.
                    await("the Custom Tab loaded again, signed out") { window.tab.title?.trim() == "cookies:" }
                }
            } finally {
                onMain { activity.finish() }
            }
        }
    }

    @Test
    fun anEphemeralCustomTabSharesNoCookieWithTheProfileAndKeepsNothing() {
        TestServer(
            mapOf("/profile" to "set-cookie:profile=1", "/own" to "set-cookie:own=1", "/echo" to "echo-cookies"),
        ).use { server ->
            // The service says it can, as androidx.browser's CustomTabsClient.isEphemeralBrowsingSupported asks.
            val service = Intent("android.support.customtabs.action.CustomTabsService").setPackage(context.packageName)
            val filter = context.packageManager.queryIntentServices(service, android.content.pm.PackageManager.GET_RESOLVED_FILTER).single().filter
            assertTrue(filter.hasCategory("androidx.browser.customtabs.category.EphemeralBrowsing"))

            TestCustomTabClient.start(context, server.url("/profile"), false)
            await("the Profile's cookie is set") { customTab()?.pages?.tab?.title == "cookie set" }
            onMain { customTab()!!.finish() }
            await("the Custom Tab closed") { customTab() == null }

            val ephemeral = android.os.Bundle().apply { putBoolean(CustomTabRequest.EXTRA_ENABLE_EPHEMERAL_BROWSING, true) }
            TestCustomTabClient.start(context, server.url("/echo"), false, ephemeral)
            val window = shown(server.url("/echo"))
            assertTrue(window.private)
            assertTrue(window.store.isPrivate && window.store.name.startsWith("jrny-ephemeral-"))
            await("the page heard its cookies") { window.tab.title?.startsWith("cookies:") == true }
            assertFalse(onMain { window.tab.title }!!.contains("profile=1"))
            // Set once the window's pages are drawn.
            await("the window can't be captured") { customTab()!!.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0 }
            onMain { window.tab.load(server.url("/own")) }
            await("its own cookie is set") { window.tab.title == "cookie set" }

            val store = window.store
            try {
                compose.onNodeWithTag("window-menu").performClick()
                compose.onNodeWithTag("window-open-in-okapi").performClick()
                await("a Private Tab of Personal opens the page", 20_000) { app.privateTabs.current(personal.id)?.tabs?.any { it.url == server.url("/own") } == true }
                await("the Custom Tab closed") { customTab() == null }

                // The next ephemeral Custom Tab starts empty: its store is a new one, and the closed one's is never used again.
                TestCustomTabClient.start(context, server.url("/echo"), false, ephemeral)
                val next = shown(server.url("/echo"))
                assertTrue(next.store.isPrivate && next.store != store)
                await("the next one heard its cookies") { next.tab.title?.startsWith("cookies:") == true }
                assertFalse(onMain { next.tab.title }!!.contains("own=1"))
                assertFalse(onMain { next.tab.title }!!.contains("profile=1"))
            } finally {
                onMain { app.privateTabs.closeAll(personal.id) }
            }
            val visits = runBlocking { app.repositories.history.visits(personal.id).first() }.map { it.url }
            assertFalse(server.url("/echo") in visits)
            assertFalse(server.url("/own") in visits)
        }
    }

    /** Opens an ephemeral Custom Tab that holds the cookie own=1, on /echo, and gives the window. */
    private fun ephemeralSignedIn(server: TestServer): CustomTabActivity {
        val ephemeral = android.os.Bundle().apply { putBoolean(CustomTabRequest.EXTRA_ENABLE_EPHEMERAL_BROWSING, true) }
        TestCustomTabClient.start(context, server.url("/own"), false, ephemeral)
        val window = shown(server.url("/own"))
        await("its own cookie is set") { window.tab.title == "cookie set" }
        onMain { window.tab.load(server.url("/echo")) }
        await("the page heard its cookie") { window.tab.title == "cookies: own=1" }
        return onMain { customTab()!! }
    }

    /** Leaves [activity], as the person does for another app, and waits until it is stopped. */
    private fun leave(activity: CustomTabActivity) {
        onMain { activity.moveTaskToBack(true) }
        await("the window is behind") { !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
    }

    private fun comeBack(activity: CustomTabActivity) {
        onMain { activity.startActivity(Intent(activity, activity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        await("the window is back", 15_000) { activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
    }

    /**
     * A sign-in in an ephemeral Custom Tab survives the unload Android's memory warning brings
     * while the person reads a code in another app: the window keeps its store until it closes,
     * and with no Private Tab open in the browser, a session without a page keeps its cookies.
     */
    @Test
    fun anEphemeralCustomTabUnloadedForMemoryStaysSignedIn() {
        TestServer(mapOf("/own" to "set-cookie:own=1", "/echo" to "echo-cookies")).use { server ->
            assertNull(onMain { app.privateTabs.current(personal.id) })
            val activity = ephemeralSignedIn(server)
            val store = onMain { activity.pages!!.store }
            leave(activity)
            onMain { activity.unloadIfHidden() }
            await("the pages unloaded") { activity.pages == null }
            comeBack(activity)
            await("the page loaded again", 20_000) { activity.pages?.tab?.let { !it.isLoading && it.title?.startsWith("cookies:") == true } == true }
            assertEquals(store, onMain { activity.pages!!.store })
            assertEquals("cookies: own=1", onMain { activity.pages!!.tab.title })
        }
    }

    /** Okapi closing with a clear of the Profile closes its window too while the window's pages are unloaded. */
    @Test
    fun aWindowWhosePagesAreUnloadedClosesWithItsClearedProfile() {
        TestServer(mapOf("/own" to "set-cookie:own=1", "/echo" to "echo-cookies")).use { server ->
            val activity = ephemeralSignedIn(server)
            leave(activity)
            onMain { activity.unloadIfHidden() }
            await("the pages unloaded") { activity.pages == null }
            onMain { OpenWindows.close(setOf(personal.id)) }
            await("the window closed") { activity.isFinishing || activity.isDestroyed }
        }
    }

    /** "Lock Private Tabs when you leave" covers an ephemeral Custom Tab too, as it covers a Private Tab. */
    @Test
    fun anEphemeralCustomTabIsCoveredOnceThePersonLeavesWhilePrivateTabsLock() {
        TestServer(mapOf("/own" to "set-cookie:own=1", "/echo" to "echo-cookies")).use { server ->
            app.services.settings.update { it.copy(lockPrivateTabs = true) }
            try {
                val activity = ephemeralSignedIn(server)
                // Opened by the person just now, it shows until they leave.
                assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasTestTag("locked-screen")).fetchSemanticsNodes().size)
                leave(activity)
                await("the pages unloaded") { activity.pages == null }
                comeBack(activity)
                compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("locked-screen")).fetchSemanticsNodes().size == 1 }
                settle(compose, 1_000)
                assertNull("the page loaded behind the lock", onMain { activity.pages })
            } finally {
                app.services.settings.update { it.copy(lockPrivateTabs = false) }
            }
        }
    }

    /**
     * The trip to Android's file picker that the page's own file field starts keeps the page
     * loaded behind a lock that closes as the person leaves, so the page gets the picker's answer.
     */
    @Test
    fun aFilePickerTheWindowOpensKeepsItsPageBehindTheLock() {
        val field = "<title>upload</title><input id=f type=file accept='text/plain' style='position:fixed;inset:0;width:100%;height:100%'>" +
            "<script>f.oncancel = () => { document.title = 'none' }; f.onchange = () => { document.title = 'got' }</script>"
        TestServer(mapOf("/file" to field)).use { server ->
            app.services.settings.update { it.copy(lockPrivateTabs = true) }
            try {
                val ephemeral = android.os.Bundle().apply { putBoolean(CustomTabRequest.EXTRA_ENABLE_EPHEMERAL_BROWSING, true) }
                TestCustomTabClient.start(context, server.url("/file"), false, ephemeral)
                val window = shown(server.url("/file"))
                await("loaded") { window.tab.title == "upload" && !window.tab.isLoading }
                val activity = onMain { customTab()!! }
                val events = CopyOnWriteArrayList<androidx.lifecycle.Lifecycle.Event>()
                onMain { activity.lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event -> events += event }) }
                compose.waitUntil(15_000) { onMain { SessionViews.viewOf(window.tab.session) != null } }
                repeat(5) {
                    if (onMain { window.tab.fileChooser == null && activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }) {
                        TestPages.tapPage(window.tab)
                        runCatching { await("the field asks", 3_000) { window.tab.fileChooser != null } }
                    }
                }
                await("the field asks") { window.tab.fileChooser != null }
                assertTrue(onMain { window.waitsForAnotherApp })
                // Android's picker shows over the window. The test's clock runs the window's frames,
                // so the wait goes through compose, which advances it.
                compose.waitUntil(45_000) { androidx.lifecycle.Lifecycle.Event.ON_PAUSE in events }
                // The person leaves from there, or the picker covers the window whole: the window stops.
                leave(activity)
                Thread.sleep(1_000)
                assertTrue("the page unloaded while the picker was open", onMain { activity.pages === window })
                comeBack(activity)
                compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("locked-screen")).fetchSemanticsNodes().size == 1 }
                assertTrue(onMain { activity.pages === window })
                // The picker's answer still reaches the page behind the lock.
                onMain { window.tab.answerFileChooser(null) }
                await("the page heard the answer") { window.tab.title == "none" }
            } finally {
                app.services.settings.update { it.copy(lockPrivateTabs = false) }
            }
        }
    }

    /**
     * A lock of the Profile that ends while an ephemeral Custom Tab is open leaves the window
     * secure: before Android 13 the lock's own ask for a secure window ends then.
     */
    @Test
    fun anEphemeralCustomTabStaysSecureAfterItsProfilesLockGoes() {
        TestServer(mapOf("/own" to "set-cookie:own=1", "/echo" to "echo-cookies")).use { server ->
            val activity = ephemeralSignedIn(server)
            val secure = { activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0 }
            await("the window can't be captured") { secure() }
            try {
                runBlocking { profiles.update(personal.copy(locked = true)) }
                settle(compose, 1_000)
                runBlocking { profiles.update(personal.copy(locked = false)) }
                settle(compose, 1_000)
                assertTrue("the window can be captured again", onMain { secure() })
            } finally {
                runBlocking { profiles.update(personal.copy(locked = false)) }
            }
        }
    }

    /**
     * An app that asks for a height gets a sheet along the bottom edge, never under half the
     * window, with Okapi's handle over the bar that names the site. The handle makes it full
     * height and back. An app without a session of its own gets a full-height Custom Tab.
     */
    @Test
    fun aCustomTabOpensAtTheHeightItsAppAsksAndThePersonMakesItFullHeight() {
        TestServer(mapOf("/s" to "<title>Sheet</title>")).use { server ->
            val low = android.os.Bundle().apply { putInt(CustomTabRequest.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX, 10) }
            TestCustomTabClient.start(context, server.url("/s"), true, low)
            shown(server.url("/s"))
            val sheet = onMain { customTab() as PartialCustomTabActivity }
            val bounds = onMain {
                if (android.os.Build.VERSION.SDK_INT >= 30) sheet.windowManager.maximumWindowMetrics.bounds
                else sheet.resources.displayMetrics.let { android.graphics.Rect(0, 0, it.widthPixels, it.heightPixels) }
            }
            org.junit.Assume.assumeTrue("A window wider than tall opens full height", bounds.height() > bounds.width())
            assertEquals(bounds.height() / 2, onMain { sheet.window.attributes.height })
            assertTrue(onMain { sheet.window.attributes.flags } and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
            compose.onNodeWithTag("window-bar").assertIsDisplayed()
            compose.onNodeWithTag("sheet-handle").assertIsDisplayed()

            compose.onNodeWithTag("sheet-handle").performClick()
            await("full height") { sheet.window.attributes.height == android.view.WindowManager.LayoutParams.MATCH_PARENT }
            assertEquals(0, onMain { sheet.window.attributes.flags } and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            // The status bar now sits over the handle's light strip: its icons are dark.
            compose.waitForIdle()
            assertTrue(onMain { androidx.core.view.WindowCompat.getInsetsController(sheet.window, sheet.window.decorView).isAppearanceLightStatusBars })
            compose.onNodeWithTag("sheet-handle").performClick()
            await("back to the sheet") { sheet.window.attributes.height == bounds.height() / 2 }
            onMain { sheet.finish() }
            await("the sheet closed") { customTab() == null }

            TestCustomTabClient.start(context, server.url("/s"), false, low)
            shown(server.url("/s"))
            assertEquals(CustomTabActivity::class, onMain { customTab()!!::class })
        }
    }

    @Test
    fun theServiceRefusesToPreloadOrTalkToPages() {
        TestServer(mapOf("/pre" to "<title>pre</title>")).use { server ->
            val callback = RecordingCallback()
            CustomTabsClient.bind(context).use {
                assertTrue(it.warmup())
                assertTrue(it.newSession(callback))
                assertFalse(it.mayLaunchUrl(callback, server.url("/pre")))
                assertFalse(it.requestPostMessageChannel(callback, server.url("/pre")))
            }
            settle(compose, 2_000)
            assertTrue(server.requests.isEmpty())
            assertEquals(emptyList<Int>(), callback.calls)
        }
    }
}
