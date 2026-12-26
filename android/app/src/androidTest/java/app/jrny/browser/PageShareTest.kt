package app.jrny.browser

import android.app.Instrumentation
import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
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

    @Test
    fun aPagesShareButtonHandsWhatItSharesToTheShareSheet() {
        instrumentation.addMonitor(shareSheet)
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
