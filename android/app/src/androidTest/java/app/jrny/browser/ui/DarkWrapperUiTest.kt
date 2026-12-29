package app.jrny.browser.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Darkness
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.PageSettings
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A shown page is judged dark or light by what it draws at the middle of the view (SPEC, "Dark
 * pages"): a white `<body>` under a full-height dark wrapper, beside other content, stays as it
 * is. TabTest's pages are never drawn; this one is, in the browser window.
 */
@RunWith(AndroidJUnit4::class)
class DarkWrapperUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var tab: Tab? = null

    @After
    fun tearDown() {
        tab?.let { compose.runOnUiThread { it.destroy() } }
        onMain { Engine.applyPageSettings(compose.activity, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
    }

    @Test
    fun aWhiteBodyUnderADarkWrapperIsNotDarkened() {
        val pages = mapOf(
            "/white-body" to "<title>white-body</title><style>body{margin:0;background:#fff}#app{background:#111;color:#eee;min-height:100vh}</style>" +
                "<div id=app><p>text</p></div><p>footer</p>",
            // The same page with a light wrapper is darkened, so the page was looked at.
            "/light" to "<title>light</title><style>body{margin:0;background:#fff}#app{background:#fafafa;min-height:100vh}</style>" +
                "<div id=app><p>text</p></div><p>footer</p>",
        )
        val darkened = "getComputedStyle(document.documentElement).filter.indexOf('invert')>=0"
        TestServer(pages).use { server ->
            onMain { Engine.applyPageSettings(compose.activity, PageSettings(textZoom = 100, safeBrowsing = true, dark = true)) }
            val page = compose.runOnUiThread { Tab(compose.activity, WebProfile.of(ProfileId("test-dark-wrapper-ui"))).also { tab = it } }
            onMain { page.dark = Darkness(theme = true, pages = true) }
            compose.setContent {
                val saved = TestTabs.tab(1, "light", server.url("/light"), selected = true)
                JrnyTheme(app.jrny.browser.settings.ThemeChoice.Dark) { BrowserWindow(page, TabsUi(all = listOf(saved), selected = saved, select = {}, close = {}, open = {}), TestProfiles.ui()) }
            }
            onMain { page.load(server.url("/light")) }
            await("light loaded") { !page.isLoading && page.title == "light" }
            val deadline = System.currentTimeMillis() + 15_000
            while (runInPage(page, darkened) != "true") {
                check(System.currentTimeMillis() < deadline) { "the light page wasn't darkened" }
                Thread.sleep(100)
            }
            onMain { page.load(server.url("/white-body")) }
            await("white-body loaded") { !page.isLoading && page.title == "white-body" }
            // Its last look is 500 ms after load.
            Thread.sleep(1_000)
            assertEquals("a white body under a dark wrapper was darkened", "false", runInPage(page, darkened))
        }
    }
}
