package app.jrny.browser.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.then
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
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Find in page, the page menu and its switches, and the page settings (SPEC, "Pages", "Page menu"). */
@RunWith(AndroidJUnit4::class)
class PageToolsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val words = TestServer(mapOf("/words" to "<title>words</title><p>okapi one</p><p>okapi two</p>"))

    /** A test's own pages. */
    private var server: TestServer? = null
    private val desktopChoices = mutableListOf<Boolean>()
    private val zooms = mutableListOf<Int>()
    private var pdfs = 0
    private val shortcutNames = mutableListOf<String>()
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

    private fun show(size: DpSize, fontScale: Float = 1f) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size) then DeviceConfigurationOverride.FontScale(fontScale)) {
            JrnyTheme {
                BrowserWindow(
                    tab,
                    TestTabs.ui(),
                    TestProfiles.ui(),
                    settings = SettingsUi(settings, update = { settings = it(settings) }),
                    links = LinksUi(setDesktopSite = { desktopChoices += it }, setZoom = { zooms += it }, savePdf = { pdfs++ }, addToHomeScreen = { shortcutNames += it }),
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
    fun thePageMenuOpensAtItsTopEachTime() {
        show(PHONE_PORTRAIT, fontScale = 2f)
        compose.onNodeWithTag("page-menu").performClick()
        // The menu's last section, and its first row, which a phone at twice the font size can't show together.
        compose.onNodeWithTag("menu-reading-list").performScrollTo()
        compose.onNodeWithTag("menu-history").assertIsNotDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("menu-history").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("page-menu").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("menu-history").assertIsDisplayed()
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
        // A screen reader is told each change of the count, in words.
        val count = compose.onNodeWithTag("find-count").fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, count.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals(listOf("Match 2 of 2"), count.getOrNull(SemanticsProperties.ContentDescription))
        compose.onNodeWithTag("find-field").performTextInput("zzz")
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("find-count").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription) == listOf("No matches") }
        // On screen too, in words, not "0 of 0".
        compose.onNodeWithText("No matches", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("0 of 0").assertDoesNotExist()

        // Closing brings the address bar back.
        compose.onNodeWithTag("find-close").performClick()
        compose.onNodeWithTag("find-bar").assertDoesNotExist()
        compose.onNodeWithTag("address").assertExists()
    }

    /**
     * Every match is marked, not only the current one. The words are white on white, so the
     * page shows a band of colored rows only where the engine marks a match.
     */
    @Test
    fun findMarksEveryMatchOnThePage() {
        val words = (0..2).joinToString("") { "<p style='position:absolute;left:16px;top:${40 + it * 200}px;margin:0;font:48px monospace;color:#fff'>okapi</p>" }
        server = TestServer(mapOf("/marks" to "<meta name=color-scheme content=light><title>marks</title><body style='background:#fff;margin:0'>$words"))
        loadPage(server!!.url("/marks"), "marks")
        show(PHONE_PORTRAIT)
        compose.waitForIdle()
        assertEquals("marks before any find", 0, markedBands(capture()))
        openFind()
        compose.onNodeWithTag("find-field").performTextInput("okapi")
        compose.waitUntil(10_000) { tab.findInPage.state?.total == 3 }
        assertEquals("matches marked on the page", 3, bandsOnceSettled())
        // Moving to the next match keeps the others marked.
        compose.onNodeWithTag("find-next").performClick()
        compose.waitUntil(10_000) { tab.findInPage.state?.current == 2 }
        assertEquals("matches marked after the next one", 3, bandsOnceSettled())
    }

    /** The marked bands once there are 3, or what shows after 5 seconds. */
    private fun bandsOnceSettled(): Int {
        var bands = markedBands(capture())
        val until = SystemClock.uptimeMillis() + 5_000
        while (bands != 3 && SystemClock.uptimeMillis() < until) {
            Thread.sleep(200)
            bands = markedBands(capture())
        }
        return bands
    }

    private fun capture(): Bitmap {
        var view: PageGeckoView? = null
        compose.runOnUiThread { view = SessionViews.viewOf(tab.session) as PageGeckoView }
        var shot: Bitmap? = null
        compose.runOnUiThread { view!!.capturePixels().accept { shot = it } }
        compose.waitUntil(10_000) { shot != null }
        return shot!!
    }

    /** How many separate runs of rows of [shot] hold a pixel that isn't white. */
    private fun markedBands(shot: Bitmap): Int {
        val row = IntArray(shot.width)
        var bands = 0
        var inBand = false
        for (y in 0 until shot.height) {
            shot.getPixels(row, 0, shot.width, 0, y, shot.width, 1)
            val marked = row.any { Color.red(it) < 230 || Color.green(it) < 230 || Color.blue(it) < 230 }
            if (marked && !inBand) bands++
            inBand = marked
        }
        return bands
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
        // A screen reader hears whether it is on.
        compose.onNodeWithTag("menu-desktop-site").performScrollTo().assertIsEnabled().assertIsOff().performClick()
        assertEquals(listOf(true), desktopChoices)
    }

    @Test
    fun theZoomRowStepsTheSitesZoomAndStaysOpen() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-zoom-level").performScrollTo().assertTextEquals("100%")
        // At 100% there is nothing to reset.
        compose.onNodeWithTag("menu-zoom-level").assertIsNotEnabled()
        compose.onNodeWithTag("menu-zoom-in").assertIsDisplayed().performClick()
        compose.onNodeWithTag("menu-zoom-out").assertIsDisplayed().performClick()
        assertEquals(listOf(110, 90), zooms)
        compose.onNodeWithContentDescription("Zoom in").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zoom out").assertIsDisplayed()
    }

    @Test
    fun atTwiceTheFontSizeThePageMenuHoldsEveryRowInItsGroup() {
        show(PHONE_PORTRAIT, fontScale = 2f)
        compose.onNodeWithTag("page-menu").performClick()
        val rows = listOf(
            "menu-history", "menu-downloads", "menu-settings",
            "menu-copy-link", "menu-find", "menu-reading-list-add", "menu-desktop-site", "menu-zoom", "menu-fingerprinters", "menu-print", "menu-save-pdf", "menu-share-image", "menu-add-to-home",
            "menu-extensions",
            "menu-move", "menu-open-in",
            "menu-new-tab", "menu-new-private-tab", "menu-bookmarks", "menu-reading-list",
        )
        val shown = compose.onAllNodes(SemanticsMatcher("a page menu row") { it.config.getOrNull(SemanticsProperties.TestTag) in rows })
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        assertEquals(rows, shown)
        rows.forEach { compose.onNodeWithTag(it).performScrollTo().assertIsDisplayed() }
        // Both switches say whether they are on.
        compose.onNodeWithTag("menu-desktop-site").assertIsOff()
        compose.onNodeWithTag("menu-fingerprinters").assertIsOn()
    }

    /** "Share as image" is in the page menu after Save as PDF, and never in a Private Tab, whose window Android keeps out of screenshots. */
    @Test
    fun shareAsImageIsOfferedOutsidePrivateTabsOnly() {
        var private by mutableStateOf(false)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme {
                    val shown = TestTabs.one.copy(isPrivate = private)
                    BrowserWindow(tab, TestTabs.ui(listOf(shown), shown), TestProfiles.ui())
                }
            }
        }
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-share-image").performScrollTo().assertIsEnabled().assertTextEquals("Share as image")
        Espresso.pressBack()
        private = true
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-save-pdf").performScrollTo()
        compose.onNodeWithTag("menu-share-image").assertDoesNotExist()
    }

    /** The shortcut's name starts as the page's title, and the person may change it before Android is asked. */
    @Test
    fun addToHomeScreenAsksForTheNameFirst() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-add-to-home").performScrollTo().performClick()
        compose.onNodeWithTag("name-field").assertTextContains("words")
        assertEquals(emptyList<String>(), shortcutNames)
        compose.onNodeWithTag("name-field").performTextReplacement("x".repeat(80))
        compose.onNodeWithTag("confirm-name").performClick()
        // As long as a web app's name at most, so a launcher label is never cut from a page's long title alone.
        assertEquals(listOf("x".repeat(64)), shortcutNames)
        compose.onNodeWithTag("name-dialog").assertDoesNotExist()
    }

    @Test
    fun saveAsPdfIsInThePageMenuBesidePrint() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-print").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("menu-save-pdf").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, pdfs)
    }

    @Test
    fun thePageSettingsChangeTextSizeDarkPagesAndPullToRefresh() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
        // Text follows Android's font size until the person turns that off and picks a size.
        assertFalse(exists("setting-text-size"))
        compose.onNodeWithTag("setting-text-follows-device").performScrollTo().performClick()
        assertEquals(false, settings.textFollowsDevice)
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

    /** Spreads two fingers apart across the middle of the page, as a person zooms in. */
    private fun pinchOut() {
        compose.waitForIdle()
        val view = compose.runOnUiThread { SessionViews.viewOf(tab.session)!! }
        val x = view.width / 2f
        val y = view.height / 2f
        val down = android.os.SystemClock.uptimeMillis()
        val properties = Array(2) { id -> android.view.MotionEvent.PointerProperties().also { it.id = id; it.toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, spread: Float, pointers: Int = 2) = compose.runOnUiThread {
            val coords = Array(pointers) { i -> android.view.MotionEvent.PointerCoords().also { it.x = x + (if (i == 0) -spread else spread); it.y = y; it.pressure = 1f; it.size = 1f } }
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, pointers, properties, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, 40f, pointers = 1)
        send(android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), 40f)
        for (step in 1..20) {
            send(android.view.MotionEvent.ACTION_MOVE, 40f + step * 15)
            Thread.sleep(16)
        }
        send(android.view.MotionEvent.ACTION_POINTER_UP or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), 340f)
        send(android.view.MotionEvent.ACTION_UP, 340f, pointers = 1)
    }

    @Test
    fun pinchZoomWorksOnAPageThatAsksToStopIt() {
        val pages = TestServer(
            mapOf("/fixed" to "<meta name=viewport content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'><title>fixed</title><p style='font-size:40px'>A page that asks not to be zoomed.</p>"),
        ).also { server = it }
        show(PHONE_PORTRAIT)
        loadPage(pages.url("/fixed"), "fixed")
        // The page knows its own zoom: the visual viewport's scale grows as it is zoomed in.
        val zoomed = (1..5).any {
            pinchOut()
            Thread.sleep(500)
            (TestPages.runInPage(tab, "window.visualViewport.scale")?.toFloatOrNull() ?: 1f) > 1.2f
        }
        assertTrue("the page didn't zoom", zoomed)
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
