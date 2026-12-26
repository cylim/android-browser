package app.jrny.browser.ui

import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.address.WebAddress
import app.jrny.browser.hasEditableText
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The address field shows a web page's site, with its owner never cut, and the whole address once tapped. */
@RunWith(AndroidJUnit4::class)
class AddressSiteUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun newTab() = compose.runOnUiThread {
        tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-address-site")))
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    /**
     * The text is cut to fit its one line. Android 12 draws the start ellipsis ("….com.") but
     * doesn't report it to the layout, so there a text wider than its box counts.
     */
    private fun TextLayoutResult.isCutOnOneLine(): Boolean = lineCount == 1 &&
        (isLineEllipsized(0) || Build.VERSION.SDK_INT < 33 && multiParagraph.intrinsics.maxIntrinsicWidth > size.width)

    /**
     * A page that comes into the empty Tab while its field waits for an address, as when a link
     * starts Okapi, ends the empty edit: the field shows the page's site, not "Search or address".
     */
    @Test
    fun aPageThatComesIntoTheEmptyTabShowsItsSiteInTheField() {
        newTab()
        TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    JrnyTheme {
                        val saved = app.jrny.browser.tab.SavedTab(app.jrny.browser.tab.TabId(1), TestProfiles.personal.id, null, "", 0, selected = true)
                        BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                    }
                }
            }
            val field = compose.onNodeWithTag("address")
            compose.waitUntil(5_000) { runCatching { field.assertIsFocused() }.isSuccess }
            compose.runOnUiThread { tab.load(server.url("/page")) }
            compose.waitUntil(15_000) { tab.title == "linked" && !tab.isLoading }
            compose.waitForIdle()
            field.assertIsNotFocused()
            field.assert(hasEditableText(server.url("/page")))
        }
    }

    /**
     * A Tab opened at a link is no empty Tab, even before its page starts (it can wait for the
     * extensions of its Profile): its field doesn't take the focus, so no keyboard comes up over
     * the page.
     */
    @Test
    fun aTabOpenedAtALinkDoesNotFocusItsFieldBeforeThePageStarts() {
        newTab()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    val saved = app.jrny.browser.tab.SavedTab(app.jrny.browser.tab.TabId(1), TestProfiles.personal.id, "https://example.com/", "", 0, selected = true)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                }
            }
        }
        compose.waitForIdle()
        SystemClock.sleep(500)
        compose.waitForIdle()
        assertEquals(null, compose.runOnUiThread { tab.url })
        compose.onNodeWithTag("address").assertIsNotFocused()
    }

    @Test
    fun aLongSpoofingHostKeepsItsOwnerWholeAndCutsOnlyThePartBefore() {
        compose.setContent {
            JrnyTheme { Box(Modifier.width(160.dp)) { SiteName("accounts.google.com.signin-verify.com") } }
        }
        val owner = compose.onNodeWithTag("address-site-owner", useUnmergedTree = true)
        owner.assertIsDisplayed()
        owner.assert(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(AnnotatedString("signin-verify.com"))))
        // All of it, on one line at this width.
        owner.textLayout().run {
            assertEquals(1, lineCount)
            assertEquals("signin-verify.com".length, getLineEnd(0))
            assertFalse(isLineEllipsized(0))
        }
        // What comes before is cut, from its start.
        assertTrue(compose.onNodeWithTag("address-site-prefix", useUnmergedTree = true).textLayout().isCutOnOneLine())
    }

    /**
     * At 200% font scale in a phone's field, the site stays on one line: the part before the
     * owner goes first, then the owner's text gets smaller, down to 12dp whatever the font scale.
     */
    @Test
    fun atDoubleTextTheSiteStaysOnOneLineWithItsOwnerWhole() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                JrnyTheme { Box(Modifier.width(96.dp)) { SiteName("fr.wikipedia.org") } }
            }
        }
        compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).textLayout().run {
            assertEquals(1, lineCount)
            assertEquals("wikipedia.org".length, getLineEnd(0))
            assertFalse(isLineEllipsized(0))
        }
    }

    /** An owner too long for the field even at its smallest stays on one line, cut from its start, so its end shows. */
    @Test
    fun anOwnerTooLongForTheFieldIsCutFromItsStartOnOneLine() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                JrnyTheme { Box(Modifier.width(96.dp)) { SiteName("a-very-long-registrable-name-for-a-shop.example") } }
            }
        }
        compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).textLayout().run {
            assertEquals(1, lineCount)
            assertTrue(isCutOnOneLine())
        }
    }

    /**
     * A certificate let through says "Not secure" before the site only while the whole host fits
     * beside it. On a phone's Bottom Bar it doesn't, and the host stays whole rather than "….1".
     */
    @Test
    fun notSecureGivesWayToTheWholeHost() {
        var width by mutableStateOf(110.dp)
        compose.setContent { JrnyTheme { Box(Modifier.width(width)) { SiteWithWarning("127.0.0.1", notSecure = true) } } }
        compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).textLayout().run {
            assertEquals(1, lineCount)
            assertEquals("127.0.0.1".length, getLineEnd(0))
            assertFalse(isCutOnOneLine())
        }
        width = 320.dp
        compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertIsDisplayed()
        assertFalse(compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).textLayout().isCutOnOneLine())
    }

    @Test
    fun theFieldShowsTheSiteAndTheWholeAddressOnceTapped() {
        TestServer(mapOf("/a/long/path?q=1" to "<title>page</title>")).use { server ->
            val address = server.url("/a/long/path?q=1")
            newTab()
            compose.runOnUiThread { tab.load(address) }
            compose.waitUntil(15_000) { !tab.isLoading && tab.title == "page" }
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 800.dp))) {
                    JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(TestTabs.tab(1, "page", address, selected = true))), TestProfiles.ui()) }
                }
            }
            val host = WebAddress.hostOf(address)
            compose.onNodeWithTag("address-site-owner", useUnmergedTree = true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(AnnotatedString(host))))
            // A screen reader still gets the whole address.
            compose.onNodeWithTag("address").assert(hasEditableText(address))

            compose.onNodeWithTag("address").performClick()
            compose.onNodeWithTag("address-site", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("address").assert(hasEditableText(address))
        }
    }

    /**
     * On a phone, an article's Reader view button takes reload's place in the field, so the site
     * keeps its room and stays on one line (SPEC, "Reader view"). Reload stays in the page menu.
     */
    @Test
    fun onAPhoneReaderViewTakesReloadsPlaceAndTheSiteStaysOnOneLine() {
        val words = "The okapi lives in the rainforest of the Congo and eats leaves, fruit and fungi. ".repeat(12)
        val article = "<title>Okapis</title><article><h1>Okapis</h1>" + "<p>$words</p>".repeat(6) + "</article>"
        val reload = InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.reload)
        TestServer(mapOf("/okapis" to article)).use { server ->
            newTab()
            compose.runOnUiThread { tab.load(server.url("/okapis")) }
            compose.waitUntil(20_000) { tab.readerable }
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(TestTabs.tab(1, "Okapis", server.url("/okapis"), selected = true))), TestProfiles.ui()) }
                }
            }
            compose.onNodeWithTag("reader-view").assertIsDisplayed()
            compose.onAllNodesWithContentDescription(reload).assertCountEquals(0)
            assertEquals(1, compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).textLayout().lineCount)
        }
    }

    /**
     * The address the Tab ends up showing for [address], which never loads: .invalid never
     * resolves. The Tab shows what was typed at once, and the engine reports the host in punycode
     * while the load fails; only its last report, once the error page shows, is the address as it
     * is shown. So this waits until the reports have stopped.
     */
    private fun engineAddressFor(address: String): String? {
        var reports = 0
        var lastReport = 0L
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-address-site")), onPageChanged = {
                reports++
                lastReport = SystemClock.uptimeMillis()
            })
            tab.load(address)
        }
        compose.waitUntil(20_000) { reports >= 2 && !tab.isLoading && SystemClock.uptimeMillis() - lastReport > 2_000 }
        return tab.url
    }

    @Test
    fun aMixedScriptHostShowsInPunycode() {
        // Cyrillic "а" among Latin letters: a look-alike of "apple".
        assertEquals("xn--pple-43d.jrny-test.invalid", WebAddress.hostOf(engineAddressFor("https://\u0430pple.jrny-test.invalid/")))
    }

    @Test
    fun aWholeScriptCyrillicLookalikeShowsInPunycode() {
        // Every letter Cyrillic, yet it reads "apple": the engine's guard against such labels
        // (network.idn.punycode_cyrillic_confusables) keeps it in punycode.
        val url = engineAddressFor("https://\u0430\u0440\u0440\u04CF\u0435.jrny-test.invalid/")
        assertTrue(url, WebAddress.hostOf(url).startsWith("xn--"))
    }
}
