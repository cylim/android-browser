package app.jrny.browser

import android.app.Instrumentation
import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A page's own Share button, in the real app (SPEC, "Page dialogs"): Android's share sheet gets what the page shares. */
@RunWith(AndroidJUnit4::class)
class PageShareTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The share sheet the app opened, caught so it never opens over the test. */
    @Volatile
    private var shared: Intent? = null

    private val shareSheet = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.action != Intent.ACTION_CHOOSER) return null
            shared = intent
            return Instrumentation.ActivityResult(0, null)
        }
    }

    @Before
    fun catchShareSheet() = instrumentation.addMonitor(shareSheet)

    @After
    fun stopCatching() = instrumentation.removeMonitor(shareSheet)

    private fun shownTab(): Tab {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        compose.waitUntil(10_000) { browser!!.active.value != null }
        val saved = browser!!.active.value!!.selected
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser!!.tabFor(saved) }
        return tab!!
    }

    /** "Copy link to highlight" makes a link that the engine scrolls to its text (SPEC, "Share, Copy link and Print"). */
    @Test
    fun aLinkToHighlightScrollsToItsText() = TestServer(
        mapOf("/long" to "<title>long</title><div style='height:4000px'>top</div><p>The okapi, a giraffe-like animal, lives in the forest.</p><div style='height:4000px'></div>"),
    ).use { server ->
        val tab = shownTab()
        compose.runOnUiThread { tab.load(server.url("/long")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "long" }
        assertEquals("0", TestPages.runInPage(tab, "Math.round(window.scrollY)"))
        val link = app.jrny.browser.ui.TextFragment.link(server.url("/long"), "The okapi, a giraffe-like animal,")!!
        compose.runOnUiThread { tab.load(link) }
        compose.waitUntil(15_000) {
            (TestPages.runInPage(tab, "Math.round(window.scrollY)")?.toIntOrNull() ?: 0) > 3000
        }
    }

    /** "Share as image" hands the whole page, not only the screen, to the share sheet, and refuses a page too large for memory. */
    @Test
    fun shareAsImageHandsTheWholePageAndRefusesOneTooLarge() = TestServer(
        mapOf(
                        // One and a half screens, which fits the limit on a phone and on a tablet alike.
            "/tall" to "<title>tall</title><meta name=viewport content='width=device-width'><style>body{margin:0}</style><div style='height:150vh;background:#08f'>top</div>",
            "/huge" to "<title>huge</title><meta name=viewport content='width=device-width'><div style='height:200000px'>top</div>",
        ),
    ).use { server ->
        val tab = shownTab()
        compose.runOnUiThread { tab.load(server.url("/tall")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "tall" }
        compose.waitForIdle()
        // The window's own context, as the page menu passes: the share sheet starts from an Activity.
        val context = compose.activity
        val screen = compose.activity.window.decorView.height
        var failure: app.jrny.browser.ui.PageImage.Failure? = null
        var done = false
        compose.runOnUiThread { kotlinx.coroutines.MainScope().launch { failure = app.jrny.browser.ui.PageImage.share(context, tab); done = true } }
        compose.waitUntil(30_000) { done }
        assertEquals(null, failure)
        compose.waitUntil(10_000) { shared != null }
        @Suppress("DEPRECATION")
        val send = shared!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("image/png", send.type)
        @Suppress("DEPRECATION")
        val stream = send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)!!
        // The sheet shows the image before it goes: it reads it from the sheet's own ClipData.
        assertEquals(stream, shared!!.clipData?.getItemAt(0)?.uri)
        val image = context.contentResolver.openInputStream(stream)!!.use(android.graphics.BitmapFactory::decodeStream)
        assertTrue("${image.width}x${image.height} is no taller than the screen's $screen", image.height > screen)

        compose.runOnUiThread { tab.load(server.url("/huge")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "huge" }
        done = false
        compose.runOnUiThread { kotlinx.coroutines.MainScope().launch { failure = app.jrny.browser.ui.PageImage.share(context, tab); done = true } }
        compose.waitUntil(30_000) { done }
        assertEquals(app.jrny.browser.ui.PageImage.Failure.TooLarge, failure)
    }

    @Test
    fun aPagesShareButtonHandsWhatItSharesToTheShareSheet() {
        TestServer(
            mapOf(
                "/page" to "<title>article</title><button style='position:fixed;inset:0;width:100%;height:100%' " +
                    "onclick=\"navigator.share({title:'An article',text:'Read this',url:'https://example.com/a'})\">share</button>",
            ),
            // Only a secure page may share, and 127.0.0.1 counts as one.
            loopback = true,
        ).use { server ->
            val tab = shownTab()
            compose.runOnUiThread { tab.load(server.url("/page")) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "article" }
            // A page that has only just loaded may not take touches yet: a person would tap again.
            repeat(5) {
                if (shared == null) {
                    compose.waitForIdle()
                    TestPages.tapPage(tab)
                    runCatching { compose.waitUntil(3_000) { shared != null } }
                }
            }
            compose.waitUntil(10_000) { shared != null }
            val chooser = shared!!
            @Suppress("DEPRECATION")
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("Read this https://example.com/a", send.getStringExtra(Intent.EXTRA_TEXT))
            assertEquals("An article", send.getStringExtra(Intent.EXTRA_TITLE))
        }
    }
}
