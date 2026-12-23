package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.Settings
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Find in page, the Desktop site switch, and the page settings (SPEC, "Pages"). */
@RunWith(AndroidJUnit4::class)
class PageToolsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val words = TestServer(mapOf("/words" to "<title>words</title><p>okapi one</p><p>okapi two</p>"))

    /** A test's own pages. */
    private var server: TestServer? = null
    private val desktopChoices = mutableListOf<Boolean>()
    private var settings by mutableStateOf(Settings())

    @Before
    fun createTab() {
        compose.runOnUiThread { tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-page-tools"))) }
        compose.runOnUiThread { tab.load(words.url("/words")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "words" }
    }

    @After
    fun destroy() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server?.close()
        words.close()
    }

    private fun show(size: DpSize) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(),
                    TestProfiles.ui(),
                    settings = SettingsUi(settings, update = { settings = it(settings) }),
                    links = LinksUi(setDesktopSite = { desktopChoices += it }),
                )
            }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun openFind() {
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-find").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("find-bar").assertExists()
    }

    @Test
    fun onAPhoneFindTakesTheAddressBarsPlaceAndCountsMatches() {
        show(PHONE_PORTRAIT)
        openFind()
        compose.onNodeWithTag("address").assertDoesNotExist()
        compose.onNodeWithTag("find-field").performTextInput("okapi")
        compose.waitUntil(10_000) { tab.findInPage.state?.total == 2 }
        compose.onNodeWithText("1 of 2").assertExists()
        compose.onNodeWithTag("find-next").performClick()
        compose.waitUntil(10_000) { tab.findInPage.state?.current == 2 }

        // Closing brings the address bar back.
        compose.onNodeWithTag("find-close").performClick()
        compose.onNodeWithTag("find-bar").assertDoesNotExist()
        compose.onNodeWithTag("address").assertExists()
    }

    @Test
    fun onATabletFindRunsAcrossTheTopOfThePageAndBackClosesIt() {
        show(TABLET_LANDSCAPE)
        openFind()
        // The Sidebar keeps its address field.
        compose.onNodeWithTag("address").assertExists()
        // The first Back would put the keyboard away; the next one closes Find in page.
        Espresso.closeSoftKeyboard()
        Espresso.pressBack()
        compose.waitUntil(5_000) { !exists("find-bar") }
        assertEquals(null, tab.findInPage.state)
    }

    @Test
    fun theDesktopSiteSwitchAsksForTheOtherVersion() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-desktop-site").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf(true), desktopChoices)
    }

    @Test
    fun thePageSettingsChangeTextSizeDarkPagesAndPullToRefresh() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
        compose.onNodeWithTag("setting-text-size").performScrollTo().assertExists()
        compose.onNodeWithText("100%").assertExists()
        compose.onNodeWithTag("setting-darken-pages").performScrollTo().performClick()
        compose.onNodeWithTag("setting-pull-to-refresh").performScrollTo().performClick()
        assertEquals(true, settings.darkenPages)
        assertEquals(false, settings.pullToRefresh)
    }

    /** A page named [name] and how it was loaded: "navigate", or "reload" after a pull. */
    private fun named(name: String, body: String = "") =
        "<title>$name</title>$body<script>document.title='$name '+performance.getEntriesByType('navigation')[0].type</script>"

    private fun loadPage(url: String, title: String) {
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
    }

    /**
     * Drags a finger down from the top quarter of the page, through its pull-to-refresh layout, as
     * a person pulls. The engine answers what the page does with the touch a moment after it
     * starts, so the finger rests there first.
     */
    private fun pullDown() {
        compose.waitForIdle()
        val layout = compose.runOnUiThread { SessionViews.viewOf(tab.session)!!.parent as android.view.View }
        val x = layout.width / 2f
        val top = layout.height / 4f
        val down = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = compose.runOnUiThread {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            layout.dispatchTouchEvent(event)
            event.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, top)
        Thread.sleep(150)
        for (step in 1..20) {
            send(android.view.MotionEvent.ACTION_MOVE, top + step * 40)
            Thread.sleep(16)
        }
        send(android.view.MotionEvent.ACTION_UP, top + 800)
    }

    @Test
    fun pullingDownAPageAtItsTopReloadsIt() {
        val pages = TestServer(mapOf("/plain" to named("plain", "<p>A page that scrolls as a whole.</p>"))).also { server = it }
        show(PHONE_PORTRAIT)
        loadPage(pages.url("/plain"), "plain navigate")
        pullDown()
        compose.waitUntil(15_000) { tab.title == "plain reload" }
    }

    /** Pulls down on the page [body] named [name], and checks that it didn't load again. */
    private fun pullDoesntReload(name: String, body: String) {
        val pages = TestServer(mapOf("/$name" to named(name, body))).also { server = it }
        show(PHONE_PORTRAIT)
        loadPage(pages.url("/$name"), "$name navigate")
        pullDown()
        Thread.sleep(2_000)
        assertEquals("$name navigate", tab.title)
    }

    @Test
    fun pullingDownInAPartThatScrollsByItselfScrollsItAndDoesntReload() {
        // A chat's message list that scrolls inside the page, scrolled down: the pull scrolls it up.
        pullDoesntReload(
            "inner",
            "<body style='margin:0;overflow:hidden'><div id=list style='height:100vh;overflow:auto'><div style='height:400vh'>messages</div></div>" +
                "<script>list.scrollTop=1000</script></body>",
        )
        val scrolled = TestPages.runInPage(tab, "document.getElementById('list').scrollTop")!!.toDouble()
        assertTrue("the list didn't scroll: $scrolled", scrolled < 1000)
    }

    @Test
    fun pullingDownOnAMapDoesntReload() {
        // A map takes every touch itself.
        pullDoesntReload(
            "map",
            "<body style='margin:0'><div id=map style='height:100vh;touch-action:none'>map</div>" +
                "<script>map.addEventListener('touchstart',function(e){e.preventDefault()},{passive:false})</script></body>",
        )
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
