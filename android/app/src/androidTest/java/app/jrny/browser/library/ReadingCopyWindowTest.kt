package app.jrny.browser.library

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The reading list's kept copy in the real window (SPEC, "Reading list"): a page on the list
 * that can't load shows its copy in a normal Tab, and never in a Private Tab of the same Profile.
 */
@RunWith(AndroidJUnit4::class)
class ReadingCopyWindowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private lateinit var browser: BrowserState

    @Before
    fun setUp() {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
    }

    /** The live Tab on screen once it is at [url], private or not as [private] says. */
    private fun shown(url: String, private: Boolean): Tab {
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread {
                tab = browser.active.value?.selected?.takeIf { it.url == url && it.isPrivate == private }?.let(browser::tabFor)
            }
            tab != null
        }
        Espresso.closeSoftKeyboard()
        return tab!!
    }

    @Test
    fun aPrivateTabOfflineNeverShowsTheKeptCopy() {
        val words = "Okapis live in the rainforest of the Congo, and they eat leaves, fruit and fungi. ".repeat(12)
        val server = TestServer(mapOf("/story" to "<title>Okapis</title><article><h1>Okapis</h1><p>$words</p><p>$words</p></article>"))
        val url = server.url("/story")
        val profile = browser.activeProfile.value!!
        try {
            compose.runOnUiThread { browser.openIncomingLink(url) }
            val tab = shown(url, private = false)
            await("an article", 20_000) { tab.readerable }
            compose.runOnUiThread { browser.toggleReading(browser.active.value!!.selected!!, url, "Okapis") }
            await("kept with its copy") { runBlocking { browser.readingCopy(profile.id, url) } != null }

            // The site is gone now, as for a device that is offline. A normal Tab shows the copy.
            server.close()
            onMain { tab.reload() }
            // The window shows the copy: the Compose clock runs while the test waits on it.
            compose.waitUntil(20_000) { tab.reader != null }
            assertEquals(url, tab.reader!!.address)

            // A Private Tab of the same Profile shows the error page, never the copy.
            compose.runOnUiThread { browser.openInPrivateTab(profile, url) }
            val private = shown(url, private = true)
            compose.waitUntil(20_000) { private.loadError != null }
            // Time for the window to look for a copy, as it did for the normal Tab.
            repeat(6) {
                Thread.sleep(500)
                compose.waitForIdle()
            }
            assertNull("a Private Tab showed the kept copy", onMain { private.reader })
        } finally {
            server.close()
            onMain { browser.readingList.value.firstOrNull { it.url == url } }?.let { item ->
                compose.runOnUiThread { browser.toggleReading(browser.active.value!!.tabs.first { !it.isPrivate }, item.url, item.title) }
            }
        }
    }
}
