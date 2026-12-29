package app.jrny.browser.ui

import app.jrny.browser.TestPages.settle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.page
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The page menu's sections, the menu for a link the person holds (SPEC, "Link and image menu"),
 * and the bar that offers a link for another app (SPEC, "Links to other apps").
 */
@RunWith(AndroidJUnit4::class)
class LinksUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var tab: Tab
    private var server: TestServer? = null
    private val openedInNewTab = mutableListOf<String>()
    private val openedPrivate = mutableListOf<String>()

    @Before
    fun createTab() {
        compose.runOnUiThread { tab = Tab(instrumentation.targetContext, WebProfile.of(ProfileId("test-links"))) }
    }

    @After
    fun destroy() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server?.close()
        // What Copy link put there would offer "Paste and go" in the next class's empty Tab,
        // in the place of its bar.
        compose.runOnUiThread { instrumentation.targetContext.getSystemService(android.content.ClipboardManager::class.java).clearPrimaryClip() }
    }

    private fun show(private: Boolean = false) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
            JrnyTheme {
                val shown = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, tab.url, "", 0, selected = true, isPrivate = private)
                BrowserWindow(
                    tab,
                    TestTabs.ui(all = listOf(shown)),
                    TestProfiles.ui(),
                    links = LinksUi(openInNewTab = { openedInNewTab += it }, openInPrivateTab = { openedPrivate += it }),
                )
            }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun loadServed(html: String) {
        val started = TestServer(mapOf("/page" to html))
        server = started
        compose.runOnUiThread { tab.load(started.url("/page")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title.isNotEmpty() }
    }

    /**
     * Holds the middle of the page, as a person would: a touch goes down and stays, and GeckoView
     * sees a long press. The touch goes to the page's view itself, so it lands whatever the test
     * window's size.
     */
    private fun holdPage() {
        compose.waitForIdle()
        var x = 0f
        var y = 0f
        val down = SystemClock.uptimeMillis()
        compose.runOnUiThread {
            val view = SessionViews.viewOf(tab.session)!!
            x = view.width / 2f
            y = view.height / 2f
            val event = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        // Held for longer than a long press takes.
        Thread.sleep(1_200)
        compose.runOnUiThread {
            val view = SessionViews.viewOf(tab.session)!!
            val now = SystemClock.uptimeMillis()
            val up = MotionEvent.obtain(down, now, MotionEvent.ACTION_UP, x, y, 0)
            up.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(up)
            up.recycle()
        }
    }

    /**
     * Holds the page until its link menu shows: a page that has only just loaded may not take
     * touches yet, and a person would hold it again.
     */
    private fun holdForLinkMenu() {
        repeat(4) {
            if (!exists("link-menu")) {
                holdPage()
                runCatching { compose.waitUntil(3_000) { exists("link-menu") } }
            }
        }
        compose.waitUntil(10_000) { exists("link-menu") }
    }

    private val bigLink = "<title>links</title><a id=l href='https://example.com/next' style='display:block;position:fixed;inset:0'>next</a>"

    @Test
    fun thePageMenuHasAnIconRowAndSectionsAndOnlyAWebPageCanBeSharedOrCopied() {
        compose.runOnUiThread { tab.load(page("<title>local</title>")) }
        compose.waitUntil(15_000) { tab.title == "local" }
        show()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithText("Page").assertExists()
        compose.onNodeWithText("Profile").assertExists()
        compose.onNodeWithText("Browser").assertExists()
        compose.onNodeWithTag("menu-reload").assertIsEnabled()
        compose.onNodeWithTag("menu-share").assertIsNotEnabled()
        compose.onNodeWithTag("menu-copy-link").assertIsNotEnabled()
        compose.onNodeWithTag("menu-print").assertIsNotEnabled()
    }

    @Test
    fun copyLinkPutsThePagesAddressOnTheClipboardWithoutItsTrackingParameters() {
        // The page puts the click id in its own address. A load with it would lose it, once uBlock
        // Origin has read its lists, before the page arrived.
        loadServed("<title>copy me</title><script>history.replaceState(null, '', '?fbclid=IwAR0&id=7')</script>")
        compose.waitUntil(15_000) { tab.url?.substringAfter('?') == "fbclid=IwAR0&id=7" }
        show()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-copy-link").performScrollTo().assertIsEnabled().performClick()
        val clip = compose.runOnUiThread {
            instrumentation.targetContext.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        }
        assertEquals(tab.url!!.replace("fbclid=IwAR0&", ""), clip)
    }

    @Test
    fun aTappedLinkToAnotherSiteLosesItsClickIdsButKeepsTheRest() {
        // The target answers only the address without the click id. localhost is another site
        // than 127.0.0.1.
        val target = TestServer(mapOf("/target?id=7&utm_source=mail" to "<title>target</title>"), loopback = true)
        try {
            val link = target.url("/target").replace("127.0.0.1", "localhost") + "?fbclid=IwAR0&id=7&utm_source=mail"
            val started = TestServer(mapOf("/page" to "<title>page</title><a href='$link' style='display:block;height:100vh'>go</a>"), loopback = true)
            server = started
            compose.runOnUiThread { tab.load(started.url("/page")) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "page" }
            show()
            compose.waitForIdle()
            app.jrny.browser.TestPages.tapPage(tab)
            try {
                compose.waitUntil(15_000) { !tab.isLoading && tab.title == "target" }
            } catch (e: Throwable) {
                throw AssertionError("The server got ${target.requests.map { it.first }}", e)
            }
            assertEquals(link.replace("fbclid=IwAR0&", ""), tab.url)
        } finally {
            target.close()
        }
    }

    @Test
    fun holdingALinkOffersItsMenuAndOpenInNewTab() {
        loadServed(bigLink)
        show()
        holdForLinkMenu()
        compose.onNodeWithText("https://example.com/next").assertExists()
        compose.onNodeWithTag("link-private-tab").assertExists()
        compose.onNodeWithTag("link-copy").assertExists()
        compose.onNodeWithTag("link-new-tab").performClick()
        assertEquals(listOf("https://example.com/next"), openedInNewTab)
        compose.onNodeWithTag("link-menu").assertDoesNotExist()
    }

    @Test
    fun inAPrivateTabALinkOpensOnlyInPrivateTabs() {
        loadServed(bigLink)
        show(private = true)
        holdForLinkMenu()
        compose.onNodeWithTag("link-private-tab").assertDoesNotExist()
        compose.onNodeWithTag("link-open-in").assertDoesNotExist()
        compose.onNodeWithTag("link-new-tab").assertExists()
    }

    private fun clip() = compose.runOnUiThread {
        instrumentation.targetContext.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
    }

    @Test
    fun aLinkCanBeDownloadedAndItsTextCopied() {
        loadServed(bigLink)
        show()
        holdForLinkMenu()
        compose.onNodeWithTag("link-download").performScrollTo().performClick()
        compose.onNodeWithTag("link-menu").assertDoesNotExist()
        // It asks first, as a download from the page does.
        compose.waitUntil(5_000) { exists("download-dialog") }
        assertEquals("https://example.com/next", tab.download?.url)
        compose.runOnUiThread { tab.dismissDownload() }
        holdForLinkMenu()
        compose.onNodeWithTag("link-copy-text").performScrollTo().performClick()
        assertEquals("next", clip())
    }

    @Test
    fun aLinkWithoutTextOrAWebAddressOffersNeitherRow() {
        loadServed("<title>links</title><a href='data:text/plain,hi' style='display:block;position:fixed;inset:0'></a>")
        show()
        holdForLinkMenu()
        compose.onNodeWithTag("link-copy").assertExists()
        compose.onNodeWithTag("link-download").assertDoesNotExist()
        compose.onNodeWithTag("link-copy-text").assertDoesNotExist()
    }

    @Test
    fun anEmailOrPhoneLinkCopiesTheAddressOrNumberAlone() {
        val started = TestServer(
            mapOf(
                "/page" to "<title>mail</title><a href='mailto:ada@example.com?subject=Hi' style='display:block;position:fixed;inset:0'>Ada</a>",
                "/phone" to "<title>phone</title><a href='tel:+1-555-0100' style='display:block;position:fixed;inset:0'>Call</a>",
            ),
        )
        server = started
        compose.runOnUiThread { tab.load(started.url("/page")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "mail" }
        show()
        holdForLinkMenu()
        compose.onNodeWithText("Copy email address").performScrollTo().performClick()
        assertEquals("ada@example.com", clip())
        compose.runOnUiThread { tab.load(started.url("/phone")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "phone" }
        holdForLinkMenu()
        compose.onNodeWithText("Copy phone number").performScrollTo().performClick()
        assertEquals("+1-555-0100", clip())
    }

    @Test
    fun aVideoOffersItsOwnMenu() {
        val started = TestServer(mapOf("/page" to "<title>video</title><video src='/clip.webm' style='position:fixed;inset:0;width:100%;height:100%'></video>"))
        server = started
        compose.runOnUiThread { tab.load(started.url("/page")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "video" }
        show()
        holdForLinkMenu()
        val video = started.url("/clip.webm")
        compose.onNodeWithText(video).assertExists()
        compose.onNodeWithText("Save video").assertExists()
        compose.onNodeWithTag("link-copy").assertDoesNotExist()
        compose.onNodeWithTag("media-copy").performScrollTo().performClick()
        assertEquals(video, clip())
        holdForLinkMenu()
        compose.onNodeWithTag("media-new-tab").performScrollTo().performClick()
        assertEquals(listOf(video), openedInNewTab)
        holdForLinkMenu()
        compose.onNodeWithTag("media-save").performScrollTo().performClick()
        compose.waitUntil(5_000) { exists("download-dialog") }
        assertEquals(video, tab.download?.url)
    }

    @Test
    fun anImageThatCantBeFetchedSaysSoOnCopyAndShare() {
        // Android shows a short message outside the app, and tells accessibility services about it.
        val messages = java.util.Collections.synchronizedList(mutableListOf<String>())
        instrumentation.uiAutomation.setOnAccessibilityEventListener { event ->
            if (event.eventType == android.view.accessibility.AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) messages += event.text.joinToString()
        }
        try {
            // A one-pixel image over the whole page. The test's LinksUi fetches no image, as when
            // the image's site refuses it.
            loadServed(
                "<title>image</title><img style='position:fixed;inset:0;width:100%;height:100%' " +
                    "src='data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7'>",
            )
            show()
            val said = instrumentation.targetContext.getString(app.jrny.browser.R.string.image_not_available)
            for (action in listOf("image-copy", "image-share")) {
                messages.clear()
                holdForLinkMenu()
                compose.onNodeWithTag(action).performScrollTo().performClick()
                compose.waitUntil(5_000) { messages.toList().any { said in it } }
            }
        } finally {
            instrumentation.uiAutomation.setOnAccessibilityEventListener(null)
        }
    }

    @Test
    fun holdingTextKeepsTheEnginesOwnHandling() {
        loadServed("<title>text</title><p style='font-size:40px'>Just some words to select on this page</p>")
        show()
        holdPage()
        settle(compose, 500)
        compose.onNodeWithTag("link-menu").assertDoesNotExist()
    }

    @Test
    fun aLinkForAnotherAppIsOfferedUnderThePage() {
        // Loaded before the window shows: an empty Tab puts the focus in the address field, where
        // "Paste and go" for a copied text would take the prompt's place.
        // The test APK's TestLinkApp opens zoommtg: links. A link no app opens says so instead.
        compose.runOnUiThread { tab.load(page("<title>start</title><script>setTimeout(function(){location.href='zoommtg://zoom.us/join?confno=1'},0)</script>")) }
        show()
        compose.waitUntil(15_000) { exists("handoff-prompt") }
        compose.onNodeWithText("This page wants to open Test link app.").assertExists()
        compose.onNodeWithTag("handoff-action").assertExists()
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
    }
}
