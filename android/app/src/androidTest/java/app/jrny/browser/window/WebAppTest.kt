package app.jrny.browser.window

import app.jrny.browser.TestPages.settle
import android.content.Intent
import app.jrny.browser.patientEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.jrny.browser.BrowsingData
import app.jrny.browser.AccessibleWindows
import app.jrny.browser.JrnyApplication
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.Profile
import app.jrny.browser.shortcut.HomeShortcut
import app.jrny.browser.shortcut.HomeShortcuts
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Web apps (SPEC, "Web apps"): a page's manifest makes it installable, and its Home Screen
 * Shortcut opens a window of its own, in its own task and Profile, with the app's name and color,
 * the address once a page leaves its scope, and its Profile's lock.
 */
@RunWith(AndroidJUnit4::class)
class WebAppTest {
    @get:Rule
    val compose = patientEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as JrnyApplication
    private val profiles = app.repositories.profiles
    private lateinit var personal: Profile

    private val manifest = """{"name": "Test Mail", "short_name": "Mail", "start_url": "/app/", "scope": "/app/", "display": "standalone", "theme_color": "#123456", "background_color": "#ffffff"}"""
    private val pages = mapOf(
        "/app/" to "<html><head><title>Inbox</title><link rel=manifest href=/app/manifest.json></head><body><a id=out href=/other>out</a></body></html>",
        "/app/manifest.json" to manifest,
        "/other" to "<title>Elsewhere</title>",
    )

    @Before
    fun setUp() {
        personal = runBlocking { profiles.activeProfile.filterNotNull().first() }
    }

    @After
    fun tearDown() {
        onMain { webApp()?.finish() }
        runBlocking { profiles.update(personal.copy(locked = false)) }
    }

    private fun webApp(): WebAppActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<WebAppActivity>().firstOrNull()

    /** Installs [server]'s app as Add to Home screen keeps it, and opens its shortcut as the launcher does. */
    private fun install(server: TestServer): HomeShortcut {
        val webApp = WebApp.of(server.url("/app/"), server.url("/app/"), server.url("/app/"), "Test Mail", null, "standalone", "#123456", null)!!
        val shortcut = runBlocking { app.repositories.shortcuts.add(personal.id, server.url("/app/"), "Inbox", webApp) }!!
        context.startActivity(HomeShortcuts.intent(context, shortcut).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        return shortcut
    }

    /**
     * Clearing the Profile's cookies loads the web app's page again, signed out: a page left
     * running would keep what it knew and could write it back (SPEC, "Clear browsing data").
     */
    @Test
    fun clearingTheProfilesCookiesLoadsTheWebAppAgainSignedOut() {
        TestServer(pages + mapOf("/app/set" to "set-cookie:mail=1", "/app/echo" to "echo-cookies")).use { server ->
            install(server)
            await("the web app shows its start", 20_000) { webApp()?.pages?.tab?.url == server.url("/app/") }
            val activity = onMain { webApp()!! }
            val window = onMain { activity.pages!! }
            try {
                onMain { window.tab.load(server.url("/app/set")) }
                await("signed in") { window.tab.title == "cookie set" }
                onMain { window.tab.load(server.url("/app/echo")) }
                // Another test can leave a cookie of its own for this host in the Profile.
                await("the page heard its cookie") { window.tab.title?.removePrefix("cookies:")?.split(';')?.map(String::trim)?.contains("mail=1") == true }
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    var browser: app.jrny.browser.BrowserState? = null
                    await("the browser") { scenario.onActivity { browser = it.browser }; browser?.active?.value != null }
                    onMain { browser!!.clearBrowsingData(personal, setOf(BrowsingData.Cookies)) }
                    // Nothing loads it but the clear.
                    await("the web app loaded again, signed out") { window.tab.title?.trim() == "cookies:" }
                }
            } finally {
                onMain { activity.finish() }
            }
        }
    }

    @Test
    fun aPageWithAStandaloneManifestIsAWebAppItsShortcutKeeps() {
        TestServer(pages).use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var browser: app.jrny.browser.BrowserState? = null
                await("the browser") { scenario.onActivity { browser = it.browser }; browser?.active?.value != null }
                // Opened in the Active Profile, whatever Site Rules other tests left.
                onMain { browser!!.openLinkInProfile(browser!!.active.value!!.profile, server.url("/app/")) }
                fun live() = browser!!.active.value?.tabs?.firstOrNull { it.url == server.url("/app/") && it.selected }?.let(browser!!::tabFor)
                await("the page's manifest is read", 30_000) { live()?.webApp != null }
                val found = onMain { live()!!.webApp!! }
                assertEquals("Test Mail", found.name)
                assertEquals(server.url("/app/"), found.start)
                assertEquals(server.url("/app/"), found.scope)
                assertEquals(0xFF123456.toInt(), found.themeColor)
                // The shortcut keeps the app.
                val kept = runBlocking { app.repositories.shortcuts.add(personal.id, server.url("/app/"), "Inbox", found)!!.let { app.repositories.shortcuts.find(it.id) } }!!
                assertEquals(found.copy(icon = null, iconMaskable = false), kept.webApp)
            }
        }
    }

    /**
     * A game's manifest asks for the whole screen, held in landscape, with a maskable icon: the
     * engine's manifest gives all three, the shortcut keeps them, and its window has no bars on
     * the app's own pages, Okapi's or Android's, until a page outside the scope shows its site.
     */
    @Test
    fun aFullscreenAppFillsTheScreenAndTurnsAsItsManifestAsks() {
        val game = mapOf(
            "/app/" to "<html><head><title>Game</title><link rel=manifest href=/app/manifest.json></head><body>game</body></html>",
            "/app/manifest.json" to """{"name": "Game", "start_url": "/app/", "scope": "/app/", "display": "fullscreen", "orientation": "landscape", "icons": [{"src": "/app/icon.png", "sizes": "192x192", "purpose": "maskable"}]}""",
            "/other" to "<title>Elsewhere</title>",
        )
        TestServer(game).use { server ->
            val found = ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var browser: app.jrny.browser.BrowserState? = null
                await("the browser") { scenario.onActivity { browser = it.browser }; browser?.active?.value != null }
                onMain { browser!!.openLinkInProfile(browser!!.active.value!!.profile, server.url("/app/")) }
                fun live() = browser!!.active.value?.tabs?.firstOrNull { it.url == server.url("/app/") && it.selected }?.let(browser!!::tabFor)
                await("the page's manifest is read", 30_000) { live()?.webApp != null }
                onMain { live()!!.webApp!! }
            }
            assertTrue(found.fullscreen)
            assertEquals(WebApp.Orientation.Landscape, found.orientation)
            assertEquals(server.url("/app/icon.png"), found.icon)
            assertTrue(found.iconMaskable)
            val shortcut = runBlocking { app.repositories.shortcuts.add(personal.id, server.url("/app/"), "Game", found) }!!
            assertEquals(found.copy(icon = null, iconMaskable = false), runBlocking { app.repositories.shortcuts.find(shortcut.id) }!!.webApp)

            context.startActivity(HomeShortcuts.intent(context, shortcut).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            await("the app shows its start", 20_000) { webApp()?.pages?.tab?.url == server.url("/app/") }
            val activity = onMain { webApp()!! }
            val window = onMain { activity.pages!! }
            await("the page has loaded") { !window.tab.isLoading }
            assertEquals("true", TestPages.runInPage(window.tab, "matchMedia('(display-mode: fullscreen)').matches"))
            assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, onMain { activity.requestedOrientation })
            // The test's clock draws the window's frames, so the wait runs on it.
            // Before Android 11 the window's flag says whether the bars show.
            fun barsShown() = onMain {
                if (android.os.Build.VERSION.SDK_INT < 30) {
                    @Suppress("DEPRECATION")
                    activity.window.decorView.systemUiVisibility and android.view.View.SYSTEM_UI_FLAG_FULLSCREEN == 0
                } else {
                    androidx.core.view.ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                }
            }
            compose.waitUntil(10_000) { barsShown() == false }
            compose.waitForIdle()
            assertTrue(compose.onAllNodesWithTagCount("window-bar") == 0)
            // A page outside the scope shows its site, with a way back.
            onMain { window.tab.load(server.url("/other")) }
            await("the page outside the scope") { window.tab.url == server.url("/other") }
            compose.waitUntil(10_000) { compose.onAllNodesWithTagCount("window-close") == 1 }
            compose.onNodeWithTag("site-security").assertExists()
        }
    }

    /**
     * A maskable icon fills the shape the launcher cuts, out to its edge; a plain icon sits in
     * the middle of a white square.
     */
    @Test
    fun aMaskableIconFillsTheLaunchersShape() {
        val red = androidx.core.graphics.createBitmap(96, 96).apply { eraseColor(android.graphics.Color.RED) }
        fun drawn(maskable: Boolean) = HomeShortcuts.icon(red, "G", android.graphics.Color.BLUE, android.graphics.Color.GREEN, "W", maskable)
        // Just inside the launcher's circle, two thirds of the icon wide, above the middle.
        val (x, y) = 96 to 96 - 60
        assertEquals(android.graphics.Color.RED, drawn(maskable = true).getPixel(x, y))
        assertEquals(android.graphics.Color.WHITE, drawn(maskable = false).getPixel(x, y))
        // One that leaves its corners clear sits on white, not black, at the icon's edge.
        val clear = androidx.core.graphics.createBitmap(96, 96).apply { eraseColor(android.graphics.Color.TRANSPARENT); setPixel(48, 48, android.graphics.Color.RED) }
        assertEquals(android.graphics.Color.WHITE, HomeShortcuts.icon(clear, "G", android.graphics.Color.BLUE, android.graphics.Color.GREEN, "W", maskable = true).getPixel(96, 2))
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    @Test
    fun itsWindowPassesTheAccessibilityChecksInsideAndOutsideItsScope() {
        TestServer(pages).use { server ->
            install(server)
            await("the web app shows its start", 20_000) { webApp()?.pages?.tab?.let { it.url == server.url("/app/") && !it.isLoading } == true }
            val window = onMain { webApp()!!.pages!! }
            compose.onNodeWithTag("window-app-name").assertExists()
            TestPages.settle(compose, 500)
            AccessibleWindows.check("the web app")
            onMain { window.tab.load(server.url("/other")) }
            await("the page outside the scope") { window.tab.url == server.url("/other") && !window.tab.isLoading }
            compose.waitUntil(10_000) { compose.onAllNodesWithTagCount("window-close") == 1 }
            TestPages.settle(compose, 500)
            AccessibleWindows.check("a page outside its scope")
        }
    }

    @Test
    fun itsShortcutOpensAStandaloneWindowInItsOwnTaskAndProfile() {
        TestServer(pages).use { server ->
            install(server)
            await("the web app shows its start", 20_000) { webApp()?.pages?.tab?.url == server.url("/app/") }
            val activity = onMain { webApp()!! }
            val window = onMain { activity.pages!! }
            assertEquals(personal.id, window.profile.id)
            assertEquals("jrny-profile-${personal.id.value}", window.tab.profile.name)
            // The page sees a window of its own.
            await("the page has loaded") { !window.tab.isLoading }
            assertEquals("true", TestPages.runInPage(window.tab, "matchMedia('(display-mode: standalone)').matches"))
            // Only the app's name shows, in its color: no address, no close.
            compose.onNodeWithTag("window-app-name").assertExists()
            compose.onNodeWithText("Test Mail").assertExists()
            assertTrue(compose.onAllNodesWithTagCount("window-close") == 0)
            // In a task of its own, which Recents names after the app.
            assertEquals("Test Mail", onMain { activity.taskDescriptionLabel() })
            // A page outside its scope shows its site and a way back.
            onMain { window.tab.load(server.url("/other")) }
            await("the page outside the scope") { window.tab.url == server.url("/other") }
            compose.waitUntil(10_000) { compose.onAllNodesWithTagCount("window-close") == 1 }
            compose.onNodeWithTag("site-security").assertExists()
            compose.onNodeWithTag("window-close").performClick()
            await("back at the app's start") { window.tab.url == server.url("/app/") }
            compose.waitUntil(10_000) { compose.onAllNodesWithTagCount("window-app-name") == 1 }
        }
    }

    @Test
    fun itsOwnTaskIsNotTheBrowserWindows() {
        TestServer(pages).use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var browserTask = -1
                scenario.onActivity { browserTask = it.taskId }
                install(server)
                await("the web app opens", 20_000) { webApp()?.pages != null }
                assertNotEquals(browserTask, onMain { webApp()!!.taskId })
            }
        }
    }

    @Test
    fun aLockedProfilesWebAppLoadsNothingBeforeTheUnlock() {
        TestServer(pages).use { server ->
            runBlocking { profiles.update(personal.copy(locked = true)) }
            install(server)
            compose.waitUntil(15_000) { compose.onAllNodesWithTagCount("locked-screen") == 1 }
            settle(compose, 1_000)
            assertTrue(server.requests.none { it.first.startsWith("/app/") })
            assertNull(onMain { webApp()?.pages })
            // The emulator has no screen lock, so Android's prompt lets the person through at once.
            compose.onNodeWithTag("unlock").performClick()
            await("the web app shows its start", 20_000) { webApp()?.pages?.tab?.url == server.url("/app/") }
        }
    }

    @Test
    fun aShortcutTheAppDoesntKnowOpensNothing() {
        context.startActivity(
            android.content.Intent(context, WebAppActivity::class.java).setAction(HomeShortcuts.ACTION_OPEN)
                .putExtra(HomeShortcuts.EXTRA_ID, "okapi-not-a-shortcut").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        settle(compose, 3_000)
        assertNull(onMain { webApp()?.pages })
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}

/** The label Recents shows for the activity's task. */
private fun android.app.Activity.taskDescriptionLabel(): String? =
    getSystemService(android.app.ActivityManager::class.java).appTasks.firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo?.taskDescription?.label?.toString()
