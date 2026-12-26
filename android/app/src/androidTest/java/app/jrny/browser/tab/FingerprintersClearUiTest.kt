package app.jrny.browser.tab

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * Clear browsing data's "Site permissions", checked alone in its dialog, also ends the sites'
 * exceptions to "Block fingerprinters" in that Profile (SPEC, "Fingerprinters and cryptominers"),
 * which the engine keeps apart from Okapi's Site settings. The fingerprinter is set up as in
 * [FingerprintersTest].
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class FingerprintersClearUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val fingerprinter = TestServer(mapOf("/fp.js" to "script:document.title='ran'"), loopback = true)
    private val script = fingerprinter.url("/fp.js").replace("127.0.0.1", HOST)
    private val site = TestServer(
        mapOf(
            "/" to "<title>waiting</title><script src=\"$script\"></script>" +
                "<script>setTimeout(() => { if (document.title == 'waiting') document.title = 'blocked' }, 1500)</script>",
        ),
        loopback = true,
    )
    private lateinit var browser: BrowserState

    @Before
    fun setUp() {
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
        onMain {
            GeckoPreferenceController.setGeckoPref("network.dns.localDomains", HOST, GeckoPreferenceController.PREF_BRANCH_USER)
            GeckoPreferenceController.setGeckoPref(LIST, HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        }
    }

    @After
    fun cleanUp() {
        onMain {
            GeckoPreferenceController.clearGeckoUserPref(LIST)
            GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
        }
        fingerprinter.close()
        site.close()
    }

    /** Loads the site in [tab] from an empty page, and gives the title its page ends with: "blocked" or "ran". */
    private fun loadedAfresh(tab: Tab): String {
        onMain { tab.load("about:blank") }
        await("empty page", timeoutMs = 20_000) { tab.url == "about:blank" && !tab.isLoading && tab.title != "ran" && tab.title != "blocked" }
        onMain { tab.load(site.url("/")) }
        await("page loaded", timeoutMs = 20_000) { tab.title == "blocked" || tab.title == "ran" }
        return onMain { tab.title }
    }

    @Test
    fun clearingSitePermissionsFromItsDialogBlocksFingerprintersAgain() {
        compose.runOnUiThread { browser.openIncomingLink(site.url("/")) }
        var shown: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { shown = browser.active.value?.selected?.takeIf { it.url == site.url("/") }?.let(browser::tabFor) }
            shown != null
        }
        val tab = shown!!
        Espresso.closeSoftKeyboard()
        await("blocked", timeoutMs = 20_000) { tab.title == "blocked" }
        try {
            onMain { tab.blockFingerprinters(false) }
            await("loaded with the site's exception", timeoutMs = 20_000) { tab.title == "ran" }

            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
            compose.onNodeWithTag("setting-clear-data").performScrollTo().performClick()
            // Only "Site permissions": history and cached files are checked at first.
            compose.onNodeWithTag("clear-History").performScrollTo().performClick()
            compose.onNodeWithTag("clear-Cache").performScrollTo().performClick()
            compose.onNodeWithTag("clear-SiteSettings").performScrollTo().performClick()
            compose.onNodeWithTag("confirm-clear-data").performClick()

            val deadline = System.currentTimeMillis() + 20_000
            while (loadedAfresh(tab) != "blocked") assertTrue("The exception outlived the clear", System.currentTimeMillis() < deadline)
            assertTrue(onMain { tab.blocksFingerprinters })
        } finally {
            onMain { tab.blockFingerprinters(true) }
        }
    }

    private companion object {
        const val HOST = "okapi-fingerprinter.test"
        const val LIST = "urlclassifier.features.fingerprinting.blacklistHosts"
    }
}
