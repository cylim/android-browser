package app.jrny.browser.tab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.ui.SessionHost
import app.jrny.browser.ui.SessionViews
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A screen reader asks a page view for its page's nodes on the main thread, and GeckoView 162
 * answers with a native call that waits for the engine. Asked about a page whose session has
 * closed, that call can wait for good, which froze the app once a TalkBack tap closed a page. So
 * a closing Tab takes its page out of the screen reader's reach first, while the view that showed
 * it is still on screen.
 */
@RunWith(AndroidJUnit4::class)
class ClosedPageAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown by mutableStateOf<Tab?>(null)

    @Test
    fun aClosedPageGivesTheScreenReaderNoNodes() {
        // The test's own accessibility client, as TalkBack would be, so the page offers its nodes.
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent { shown?.let { key(it) { SessionHost(it.session) } } }
        TestServer(mapOf("/p" to "<title>p</title><button>Subscribe</button>")).use { server ->
            val tab = onMain { Tab(context, WebProfile.of(ProfileId("test-closed-page-a11y"))).also { shown = it } }
            onMain { tab.load(server.url("/p")) }
            await("loaded") { tab.title == "p" && !tab.isLoading }
            compose.waitUntil(10_000) { onMain { SessionViews.viewOf(tab.session) != null } }
            automation.rootInActiveWindow
            val view = onMain { SessionViews.viewOf(tab.session)!! }
            assertNotNull(onMain { view.accessibilityNodeProvider })
            // Closed while its view still shows it, before the layout lets the view go.
            val provider = onMain {
                tab.destroy()
                view.accessibilityNodeProvider
            }
            onMain { shown = null }
            assertNull("the closed page's nodes are out of reach", provider)
        }
    }
}
