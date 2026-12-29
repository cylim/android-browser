package app.jrny.browser.ui

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.WindowCompat
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestServer
import app.jrny.browser.settings.ThemeChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The status bar over the window (SPEC, "Layout"): it hides, except under a camera cutout along
 * the top edge, and shows over the app for a moment after a swipe from the top. Whenever it shows,
 * its icons are dark on a light theme and light on a dark one, over a page, the Start Page and
 * Settings alike, so they never vanish into the window's own color.
 */
@RunWith(AndroidJUnit4::class)
class SystemBarsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private lateinit var browser: BrowserState
    private val server = TestServer(mapOf("/light" to "<title>light</title><body style='background:#fff'>light</body>"), loopback = true)

    @Before
    fun setUp() {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
    }

    @After
    fun cleanUp() {
        compose.runOnUiThread { browser.updateSettings { it.copy(theme = ThemeChoice.System) } }
        server.close()
    }

    /**
     * Whether the status bar's icons are dark, as the window asks, and whether the status bar shows.
     * From Android 11 the window's insets say whether it shows. Before, a flag hides it, and a dialog
     * with the focus sets its own while the window's flag is cleared, so the flags Android last
     * applied to the screen say it, as `dumpsys window` reports them.
     */
    private fun statusBar(): Pair<Boolean, Boolean> {
        var light = false
        var visible = false
        compose.activityRule.scenario.onActivity { activity ->
            val window = activity.window
            light = WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                visible = window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.statusBars())
            }
        }
        if (android.os.Build.VERSION.SDK_INT < 30) {
            val dump = android.os.ParcelFileDescriptor.AutoCloseInputStream(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window"),
            ).use { it.readBytes().decodeToString() }
            val flags = Regex("mLastSystemUiFlags=0x([0-9a-f]+)").find(dump)?.groupValues?.get(1)?.toInt(16)
                ?: throw AssertionError("dumpsys window names no mLastSystemUiFlags")
            @Suppress("DEPRECATION")
            visible = flags and android.view.View.SYSTEM_UI_FLAG_FULLSCREEN == 0
        }
        return light to visible
    }

    /** True when a camera cutout sits along the top edge, where the status bar stays. */
    private fun topCutout(): Boolean {
        var cutout = false
        compose.activityRule.scenario.onActivity { cutout = (it.window.decorView.rootWindowInsets.displayCutout?.safeInsetTop ?: 0) > 0 }
        return cutout
    }

    private fun check(place: String, dark: Boolean) {
        compose.waitForIdle()
        await("$place: dark icons on a light theme, light ones on a dark theme") { statusBar().first == !dark }
        val cutout = topCutout()
        runCatching { await("$place: the status bar shows only under a top cutout", 5_000) { statusBar().second == cutout } }
        assertEquals("$place: the status bar shows only under a top cutout", cutout, statusBar().second)
    }

    @Test
    fun theStatusBarsIconsFollowTheThemeOverAPageTheStartPageAndSettings() {
        for (dark in listOf(false, true)) {
            compose.runOnUiThread { browser.updateSettings { it.copy(theme = if (dark) ThemeChoice.Dark else ThemeChoice.Light) } }
            compose.runOnUiThread { browser.openIncomingLink(server.url("/light")) }
            await("the page") { browser.active.value?.selected?.url == server.url("/light") }
            Espresso.closeSoftKeyboard()
            check("over a light page, dark=$dark", dark)

            compose.runOnUiThread { browser.openTab(browser.activeProfile.value!!) }
            await("the Start Page") { browser.active.value?.selected?.url == null }
            Espresso.closeSoftKeyboard()
            check("over the Start Page, dark=$dark", dark)

            compose.onNodeWithTag("page-menu").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("menu-settings").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
            runCatching { compose.waitUntil(10_000) { compose.onAllNodesWithTag("panel-Settings").fetchSemanticsNodes().isNotEmpty() } }
                .onFailure { throw AssertionError("Settings didn't open, dark=$dark", it) }
            check("over Settings, dark=$dark", dark)
            compose.onNodeWithTag("close-panel").performClick()
        }
    }

    /** A dialog laid out in the whole window, such as the New Profile editor, keeps the status bar hidden too. */
    @Test
    fun aWholeWindowDialogKeepsTheStatusBarHidden() {
        compose.runOnUiThread { browser.openIncomingLink(server.url("/light")) }
        await("the page") { browser.active.value?.selected?.url == server.url("/light") }
        Espresso.closeSoftKeyboard()
        val switcher = if (compose.onAllNodesWithTag("profile-switcher").fetchSemanticsNodes().isNotEmpty()) "profile-switcher" else "profile-avatar"
        compose.onNodeWithTag(switcher).performClick()
        compose.onNodeWithTag("new-profile").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("profile-editor").fetchSemanticsNodes().isNotEmpty() }
        Espresso.closeSoftKeyboard()
        Thread.sleep(1_000)
        val cutout = topCutout()
        runCatching { await("the status bar shows only under a top cutout", 5_000) { statusBar().second == cutout } }
        assertEquals("with the dialog, the status bar shows only under a top cutout", cutout, statusBar().second)
        Espresso.pressBack()
    }

    /**
     * The window's own color, which shows behind the status bar of a window in split screen,
     * follows Okapi's theme, whatever Android's dark mode was when the window was made.
     */
    @Test
    fun theWindowsOwnColorFollowsTheTheme() {
        for (dark in listOf(true, false, true)) {
            compose.runOnUiThread { browser.updateSettings { it.copy(theme = if (dark) ThemeChoice.Dark else ThemeChoice.Light) } }
            compose.waitForIdle()
            var seen = ""
            try {
                await("the window's color, dark=$dark") {
                    var color = 0
                    compose.activityRule.scenario.onActivity {
                        val background = it.window.decorView.background
                        seen = "$background " + Integer.toHexString((background as? android.graphics.drawable.ColorDrawable)?.color ?: 0)
                        color = (background as? android.graphics.drawable.ColorDrawable)?.color ?: 0
                    }
                    color != 0 && (androidx.core.graphics.ColorUtils.calculateLuminance(color) < 0.5) == dark
                }
            } catch (e: AssertionError) {
                throw AssertionError("dark=$dark, the window's background: $seen", e)
            }
        }
    }
}
