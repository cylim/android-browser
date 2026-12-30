package app.jrny.browser.engine

import android.content.Context
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.R
import app.jrny.browser.TestServer
import app.jrny.browser.stopClockUntilShown
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.BrowserWindow
import app.jrny.browser.ui.ContentBlockerWaitPrompt
import app.jrny.browser.ui.TestProfiles
import app.jrny.browser.ui.TestTabs
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * At the first start after the install, a page waits until uBlock Origin holds its requests,
 * with its progress bar running, and after a few seconds a bar that offers to load it without
 * blocking (SPEC, "uBlock Origin, installed by default").
 * The app's first start can't be made again inside a test, so these hold pages as it does.
 */
@RunWith(AndroidJUnit4::class)
class ContentBlockerStartTest {

    @get:Rule
    val compose = createComposeRule()

    private val tabs = mutableListOf<Tab>()

    /**
     * When this class runs first after the install, the app's own first start holds pages too, and
     * its release when uBlock Origin starts would end a test's hold early. So each test waits until
     * the app has added uBlock Origin and heard that its background page runs, then ends any hold
     * still left.
     */
    @Before
    fun theAppsOwnFirstStartIsOver() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain { Engine.runtime(context) }
        val prefs = context.getSharedPreferences("extensions", Context.MODE_PRIVATE)
        await("the app has added uBlock Origin", 60_000) { prefs.getBoolean("default-offered:uBlock0@raymondhill.net", false) }
        // The app asked first on the same line, so its answer comes before this one.
        val heard = CountDownLatch(1)
        onMain { InsecureSites.backgroundStarted("uBlock0@raymondhill.net") { heard.countDown() } }
        assertTrue("the background script answers", heard.await(30, TimeUnit.SECONDS))
        onMain { ContentBlockerStart.release() }
    }

    @After
    fun cleanUp() = onMain {
        ContentBlockerStart.release()
        ContentBlockerStart.closeFailureNote()
        tabs.forEach(Tab::destroy)
    }

    private fun newTab() = onMain { Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-blocker-start"))).also { tabs += it } }

    @Test
    fun aPageWaitsUntilTheContentBlockerHoldsItsRequests() {
        TestServer(mapOf("/held" to "<title>held</title>")).use { server ->
            val tab = newTab()
            onMain { ContentBlockerStart.hold() }
            onMain { tab.load(server.url("/held")) }
            await("the page waits") { tab.waitsForContentBlocker }
            Thread.sleep(1_000)
            assertEquals("the site heard nothing", emptyList<String>(), server.requests.map { it.first })
            onMain { ContentBlockerStart.release() }
            await("the page loads") { tab.title == "held" }
            assertFalse(onMain { tab.waitsForContentBlocker })
        }
    }

    /**
     * On a device so slow that uBlock Origin takes long to start, the page still never loads
     * unblocked on its own: a bar says that it waits, and only "Load without blocking" lets it go.
     */
    @Test
    fun aSlowStartSaysThePageWaitsAndLoadsItUnblockedOnlyWhenAsked() {
        // The page redirects, as example.com does to www.example.com: one tap lets the redirect go too.
        TestServer(mapOf("/start" to "redirect:/slow", "/slow" to "<title>slow</title>")).use { server ->
            val tab = newTab()
            onMain { ContentBlockerStart.hold() }
            onMain { tab.load(server.url("/start")) }
            compose.setContent { JrnyTheme { ContentBlockerWaitPrompt(tab) } }
            await("the page waits") { tab.waitsForContentBlocker }
            compose.onNodeWithTag("content-blocker-wait-prompt").assertDoesNotExist()
            compose.waitUntil(ContentBlockerStart.SLOW_MS + 5_000) { compose.onAllNodesWithTag("content-blocker-wait-prompt").fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(3_000)
            assertEquals("the site heard nothing", emptyList<String>(), server.requests.map { it.first })
            assertTrue(onMain { tab.waitsForContentBlocker })
            compose.stopClockUntilShown("content-blocker-wait-action")
            compose.onNodeWithTag("content-blocker-wait-action").performClick()
            compose.mainClock.autoAdvance = true
            await("the page loads") { tab.title == "slow" }
            assertFalse(onMain { tab.waitsForContentBlocker })
            compose.onNodeWithTag("content-blocker-wait-prompt").assertDoesNotExist()
        }
    }

    /** Closing the bar leaves the page waiting, and it loads once uBlock Origin runs. */
    @Test
    fun closingTheBarKeepsThePageWaitingForTheContentBlocker() {
        TestServer(mapOf("/kept" to "<title>kept</title>")).use { server ->
            val tab = newTab()
            onMain { ContentBlockerStart.hold() }
            onMain { tab.load(server.url("/kept")) }
            compose.setContent { JrnyTheme { ContentBlockerWaitPrompt(tab) } }
            compose.waitUntil(ContentBlockerStart.SLOW_MS + 5_000) { compose.onAllNodesWithTag("content-blocker-wait-prompt").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.dismiss)).performClick()
            compose.onNodeWithTag("content-blocker-wait-prompt").assertDoesNotExist()
            Thread.sleep(2_000)
            assertEquals("the site heard nothing", emptyList<String>(), server.requests.map { it.first })
            onMain { ContentBlockerStart.release() }
            await("the page loads") { tab.title == "kept" }
            assertFalse(onMain { ContentBlockerStart.slow })
        }
    }

    /**
     * An install of uBlock Origin that fails at the first start lets the waiting page load, and a
     * bar over it says that pages load their ads and trackers until the next start. Closed, it
     * stays closed in this run. uBlock Origin that the person removed or turned off is never
     * installed again, so nothing is said then. The file is pointed at one the APK doesn't have.
     */
    @Test
    fun aFailedInstallLetsPagesLoadAndABarSaysTheyLoadUnblocked() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("extensions", Context.MODE_PRIVATE)
        val offered = "default-offered:uBlock0@raymondhill.net"
        val missing = listOf(DefaultExtension("uBlock0@raymondhill.net", "resource://android/assets/extensions/missing.xpi", privateTabs = true))
        TestServer(mapOf("/unblocked" to "<title>unblocked</title>")).use { server ->
            val tab = newTab()
            onMain { ContentBlockerStart.hold() }
            onMain { tab.load(server.url("/unblocked")) }
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    JrnyTheme { BrowserWindow(tab, TestTabs.ui(), TestProfiles.ui()) }
                }
            }
            await("the page waits") { tab.waitsForContentBlocker }
            // Added once already, as after the person removed it: not tried again, nothing said.
            onMain { Extensions.addDefaults(emptyList(), missing) }
            assertFalse(onMain { ContentBlockerStart.installFailed })
            assertTrue(onMain { tab.waitsForContentBlocker })
            prefs.edit().remove(offered).commit()
            try {
                onMain { Extensions.addDefaults(emptyList(), missing) }
                await("the page loads", 30_000) { tab.title == "unblocked" }
            } finally {
                prefs.edit().putBoolean(offered, true).commit()
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("content-blocker-failed-prompt").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(context.getString(R.string.content_blocker_install_failed)).assertIsDisplayed()
            assertEquals("uBlock Origin stays installed", true, onMain { Extensions.installed.any { it.id == "uBlock0@raymondhill.net" } })
            compose.onNode(hasContentDescription(context.getString(R.string.dismiss)) and hasAnyAncestor(hasTestTag("content-blocker-failed-prompt"))).performClick()
            compose.onNodeWithTag("content-blocker-failed-prompt").assertDoesNotExist()
            assertFalse(onMain { ContentBlockerStart.installFailed })
        }
    }

    /** uBlock Origin turned on in the same run, as after the person added it from addons.mozilla.org: the bar goes. */
    @Test
    fun theFailureBarGoesOnceUBlockOriginRuns() {
        val ublock = onMain { Extensions.installed.first { it.id == "uBlock0@raymondhill.net" } }
        val tab = newTab()
        onMain { ContentBlockerStart.failed() }
        compose.setContent { JrnyTheme { BrowserWindow(tab, TestTabs.ui(), TestProfiles.ui()) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("content-blocker-failed-prompt").fetchSemanticsNodes().isNotEmpty() }
        try {
            onMain { Extensions.setEnabled(ublock, false) }
            await("uBlock Origin is off") { Extensions.installed.any { it.id == ublock.id && !it.metaData.enabled } }
            compose.onNodeWithTag("content-blocker-failed-prompt").assertIsDisplayed()
            onMain { Extensions.setEnabled(Extensions.installed.first { it.id == ublock.id }, true) }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("content-blocker-failed-prompt").fetchSemanticsNodes().isEmpty() }
            assertFalse(onMain { ContentBlockerStart.installFailed })
        } finally {
            onMain { Extensions.installed.firstOrNull { it.id == ublock.id && !it.metaData.enabled }?.let { Extensions.setEnabled(it, true) } }
            await("uBlock Origin is on again") { Extensions.installed.any { it.id == ublock.id && it.metaData.enabled } }
        }
    }

    /** The engine says when an extension's background page runs, which is when uBlock Origin holds requests itself. */
    @Test
    fun theEngineSaysWhetherAnExtensionsBackgroundPageRuns() {
        fun started(id: String): Boolean? {
            val done = CountDownLatch(1)
            var answer: Boolean? = null
            onMain { InsecureSites.backgroundStarted(id) { answer = it; done.countDown() } }
            done.await(15, TimeUnit.SECONDS)
            return answer
        }
        await("uBlock Origin is installed", 60_000) { Extensions.installed.any { it.id == "uBlock0@raymondhill.net" } }
        assertEquals(true, started("uBlock0@raymondhill.net"))
        assertEquals(false, started("no-such-extension@okapi.jrny.app"))
    }
}
