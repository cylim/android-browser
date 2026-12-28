package app.jrny.browser

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertSame
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.tab.ErrorPages
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * A page's new windows (SPEC, "New windows"), in the real app: a `target=_blank` link or
 * `window.open` opens a Tab of the same Profile right after its opener, and `window.close()` or
 * Back shows the opener again.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class NewWindowTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val servers = mutableListOf<TestServer>()

    @After
    fun closeServers() = servers.forEach(TestServer::close)

    private fun serve(pages: Map<String, String>, loopback: Boolean = false) = TestServer(pages, loopback).also { servers += it }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    /** The Active Profile, once the database has given it: a test may start before. */
    private fun activeProfile(): app.jrny.browser.profile.Profile {
        compose.waitUntil(10_000) { browser().active.value != null }
        return browser().active.value!!.profile
    }

    private fun tabs(): List<SavedTab> {
        compose.waitUntil(10_000) { browser().active.value != null }
        return browser().active.value!!.tabs
    }

    private fun selected(): SavedTab = tabs().single { it.selected }

    /** The selected Tab, live. */
    private fun shownTab(): Tab {
        val saved = selected()
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    private fun load(url: String, title: String): Tab {
        val tab = shownTab()
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == title }
        return tab
    }

    /** Taps [opener]'s page until another Tab is selected, its window, and returns that one. */
    private fun openWindowFrom(opener: Tab, openerId: SavedTab): SavedTab {
        // A page that has only just loaded may not take touches yet: a person would tap again.
        repeat(5) {
            if (selected().id == openerId.id) {
                compose.waitForIdle()
                TestPages.tapPage(opener)
                runCatching { compose.waitUntil(3_000) { selected().id != openerId.id } }
            }
        }
        compose.waitUntil(10_000) { selected().id != openerId.id }
        return selected()
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** A page titled [title] whose whole body is [element], a link or a button to tap. */
    private fun fullPage(title: String, element: String) =
        "<title>$title</title><body style='margin:0'>$element</body>"

    @Test
    fun aLinkToANewWindowOpensATabRightAfterItsOpenerWithHistoryAndBackReturns() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a target=_blank href='/child' style='position:fixed;inset:0'>open</a>"),
                "/child" to "<title>child</title>",
            ),
        )
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val before = tabs().size
        val child = openWindowFrom(opener, openerTab)

        assertEquals(before + 1, tabs().size)
        assertEquals(tabs().indexOfFirst { it.id == openerTab.id } + 1, tabs().indexOfFirst { it.id == child.id })
        assertEquals(openerTab.profileId, child.profileId)
        assertFalse(child.isPrivate)
        val window = shownTab()
        compose.waitUntil(15_000) { !window.isLoading && window.title == "child" && window.url == server.url("/child") }
        // It is a Tab like any other: the page goes into the history, and the Tab is saved.
        compose.waitUntil(10_000) { browser().visits.value.any { it.url == server.url("/child") } }
        compose.waitUntil(10_000) { selected().url == server.url("/child") }
        assertTrue(browser().isLive(openerTab.id))

        // Back past its first page closes it, shows the opener again, and leaves no closed Tab to reopen.
        back()
        compose.waitUntil(10_000) { tabs().none { it.id == child.id } && selected().id == openerTab.id }
        assertTrue(browser().recentlyClosed.value?.second.orEmpty().none { it.url == server.url("/child") })
    }

    @Test
    fun aSignInWindowReachesItsOpenerAndClosingItselfShowsTheOpenerAgain() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<button style='position:fixed;inset:0;width:100%;height:100%' onclick=\"window.open('/signin')\">sign in</button>"),
                "/signin" to "<title>sign in</title><script>setTimeout(function(){window.opener.document.title='signed in';window.close()},1000)</script>",
            ),
        )
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val child = openWindowFrom(opener, openerTab)
        compose.waitUntil(15_000) { tabs().none { it.id == child.id } }
        compose.waitUntil(10_000) { selected().id == openerTab.id }
        compose.waitUntil(10_000) { opener.title == "signed in" }
    }

    @Test
    fun aWindowFromAPrivateTabIsAPrivateTab() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a target=_blank href='/child' style='position:fixed;inset:0'>open</a>"),
                "/child" to "<title>child</title>",
            ),
        )
        val profile = activeProfile()
        compose.runOnUiThread { browser().openPrivateTab(profile) }
        compose.waitUntil(10_000) { selected().isPrivate }
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val child = openWindowFrom(opener, openerTab)
        assertTrue(child.isPrivate)
        assertEquals(tabs().indexOfFirst { it.id == openerTab.id } + 1, tabs().indexOfFirst { it.id == child.id })
        val window = shownTab()
        compose.waitUntil(15_000) { window.title == "child" }
        assertTrue(window.profile.isPrivate)
        compose.runOnUiThread {
            browser().closeTab(child.id)
            browser().closeTab(openerTab.id)
        }
    }

    @Test
    fun aPopupWithoutATapStaysBlocked() {
        val server = serve(
            mapOf("/opener" to "<title>loading</title><script>onload=function(){document.title=window.open('/child')?'opened':'blocked'}</script>"),
        )
        val before = tabs().size
        load(server.url("/opener"), "blocked")
        Thread.sleep(1_000)
        assertEquals(before, tabs().size)
    }

    /** A page that tries a pop-up at once and then 5 more times, 200 ms apart, as a page that spams them does. */
    private val popupPage =
        "<title>loading</title><script>onload=function(){document.title=window.open('/child')?'opened':'blocked';" +
            "var n=0,t=setInterval(function(){window.open('/child');if(++n>=5)clearInterval(t)},200)}</script>"

    @Test
    fun aBlockedPopupGetsOneNoticeWhoseShowWaitsAMomentAndOpensItOnce() {
        val server = serve(mapOf("/opener" to popupPage, "/child" to "<title>child</title>"))
        val before = tabs().size
        val openerTab = selected()
        val opener = shownTab()
        // The test's clock stands still, so the notice's first moments can be seen frame by frame.
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { opener.load(server.url("/opener")) }
        compose.stopClockUntilShown("popup-show")
        val notice = opener.blockedPopup!!
        val site = app.jrny.browser.site.SiteOrigin.of(server.url("/"))!!
        assertEquals(site, notice.site)
        compose.onNodeWithText("Blocked a pop-up from ${site.host}").assertExists()
        // "Show" takes no tap for a moment after it shows.
        compose.onNodeWithTag("popup-show").performClick()
        compose.mainClock.advanceTimeByFrame()
        // The page's next pop-ups keep the same notice: nothing new shows, or waits again, under a finger.
        Thread.sleep(1_500)
        assertSame(notice, opener.blockedPopup)
        assertEquals(before, tabs().size)

        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("popup-show").performClick()
        compose.mainClock.autoAdvance = true
        compose.waitUntil(10_000) { tabs().size == before + 1 }
        val child = selected()
        assertEquals(tabs().indexOfFirst { it.id == openerTab.id } + 1, tabs().indexOfFirst { it.id == child.id })
        compose.waitUntil(15_000) { shownTab().title == "child" }
        // Answered: the page's pop-ups stay blocked, without a notice, until its next page.
        assertEquals(null, opener.blockedPopup)
        assertEquals(before + 1, tabs().size)
        compose.runOnUiThread { browser().closeTab(child.id) }
    }

    @Test
    fun alwaysAllowLetsTheSiteOpenPopupsInTheProfile() {
        val server = serve(mapOf("/opener" to popupPage, "/child" to "<title>child</title>"))
        val profile = activeProfile()
        val site = app.jrny.browser.site.SiteOrigin.of(server.url("/"))!!
        val siteSettings = (compose.activity.application as JrnyApplication).repositories.siteSettings
        try {
            val opener = load(server.url("/opener"), "blocked")
            val openerTab = selected()
            compose.waitUntil(10_000) { opener.blockedPopup != null }
            // The page's other tries are over.
            Thread.sleep(1_500)
            val before = tabs().size
            compose.onNodeWithTag("popup-always").performClick()
            compose.waitUntil(10_000) { runBlocking { siteSettings.get(profile.id, site, app.jrny.browser.site.SiteSetting.Popups) } == true }
            // The blocked pop-up opens.
            compose.waitUntil(10_000) { tabs().size == before + 1 }
            compose.runOnUiThread { browser().closeTab(selected().id) }
            compose.waitUntil(10_000) { selected().id == openerTab.id }
            // The site's next pop-ups open by themselves, without a notice.
            compose.runOnUiThread { opener.reload() }
            compose.waitUntil(15_000) { tabs().size > before }
            assertEquals(null, opener.blockedPopup)
        } finally {
            runBlocking { siteSettings.reset(profile.id, site, app.jrny.browser.site.SiteSetting.Popups) }
            compose.runOnUiThread { tabs().filter { it.id != selected().id && it.url?.startsWith(server.url("/")) == true }.forEach { browser().closeTab(it.id) } }
        }
    }

    @Test
    fun anOpenerStaysLiveWhileItsWindowIs() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a target=_blank href='/child' style='position:fixed;inset:0'>open</a>"),
                "/child" to "<title>child</title>",
            ),
        )
        val profile = activeProfile()
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        val child = openWindowFrom(opener, openerTab)
        // Each Tab goes live and counts as shown only once the screen shows it: a Tab selected
        // and left before the next frame does neither, and the limit would unload another.
        fun openOther(): app.jrny.browser.tab.TabId {
            val last = selected().id
            compose.runOnUiThread { browser().openTab(profile) }
            compose.waitUntil(10_000) { selected().id != last }
            compose.waitForIdle()
            return selected().id
        }
        // Other Tabs up to the device's limit, then the window again: the opener is the least
        // recently shown. With a limit of 2 the window itself would have to go.
        val limit = browser().liveTabLimit
        assumeTrue("needs room for the opener, its window and another Tab", limit >= 3)
        val others = List(limit - 2) { openOther() }
        compose.runOnUiThread { browser().selectTab(profile, child.id) }
        compose.waitUntil(10_000) { selected().id == child.id }
        compose.waitForIdle()
        // One live Tab past the limit: the oldest that isn't an opener unloads instead.
        val sixth = openOther()
        compose.waitUntil(10_000) { browser().isLive(sixth) && browser().liveTabCount <= limit }
        assertTrue(browser().isLive(openerTab.id))
        assertTrue(browser().isLive(child.id))
        assertFalse(browser().isLive(others.first()))
        // The Tabs this test opened close again.
        (others + sixth + child.id).forEach { id -> compose.runOnUiThread { browser().closeTab(id) } }
    }

    /**
     * A window its opener writes into before the address it asked for brings a page, here never,
     * as that address answers 204: the window shows `about:blank`, never the address it asked
     * for, and its dialogs name no site. (`document.write` would give it its opener's address.)
     */
    @Test
    fun aWindowItsOpenerWritesIntoDoesntShowTheAddressItAskedFor() = openerWritesIntoWindow(delayMs = 0)

    /** The same when the opener writes once that address has answered. */
    @Test
    fun aWindowItsOpenerWritesIntoLaterDoesntShowTheAddressItAskedFor() = openerWritesIntoWindow(delayMs = 1_000)

    private fun openerWritesIntoWindow(delayMs: Int) {
        // Another host than the opener's: 127.0.0.1.
        val bank = serve(mapOf("/nocontent" to "no-content"), loopback = true)
        val script = "var w=window.open('${bank.url("/nocontent")}');" +
            "setTimeout(function(){w.document.title='spoof';w.document.body.innerHTML='sign in'},$delayMs);" +
            "setTimeout(function(){w.alert('x')},${delayMs + 1_000})"
        val server = serve(
            mapOf("/opener" to fullPage("opener", "<button style='position:fixed;inset:0;width:100%;height:100%' onclick=\"$script\">go</button>")),
        )
        val opener = load(server.url("/opener"), "opener")
        val openerTab = selected()
        openWindowFrom(opener, openerTab)
        val window = shownTab()
        try {
            compose.waitUntil(15_000) { window.title == "spoof" && !window.isLoading && bank.requests.isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("window title=${window.title} loading=${window.isLoading} url=${window.url} asked=${bank.requests}", e)
        }
        assertEquals("about:blank", window.url)
        compose.onNodeWithTag("address").assert(
            hasEditableText("about:blank"),
        )
        compose.waitUntil(10_000) { window.prompt != null }
        // The dialog names the opener, whose script wrote the window and called it, never the
        // address the window asked for.
        assertEquals(android.net.Uri.parse(server.url("/opener")).host, window.prompt!!.site)
        assertNotEquals(android.net.Uri.parse(bank.url("/")).host, window.prompt!!.site)
        compose.runOnUiThread {
            window.prompt!!.dismiss()
            window.closePrompt()
            browser().closeTab(selected().id)
        }
    }

    @Test
    fun aWindowCantTakeItsOpenerPastOnlySecureConnections() {
        // The opener's site has no https: under "Only secure connections" it shows the error page,
        // whose "Continue over http" only the person may tap, not a window the opener opened.
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<button style='position:fixed;inset:0;width:100%;height:100%' onclick=\"window.open('/child')\">open</button>"),
                "/child" to "<title>child</title><script>function go(u){opener.location=u}</script>",
                "/page" to "<title>plain http</title>",
            ),
            loopback = true,
        )
        val insecure = server.url("/page").replace("127.0.0.1", INSECURE_HOST)
        compose.runOnUiThread {
            GeckoPreferenceController.setGeckoPref("network.dns.localDomains", INSECURE_HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        }
        try {
            val opener = load(server.url("/opener"), "opener")
            val child = openWindowFrom(opener, selected())
            val window = shownTab()
            compose.waitUntil(15_000) { window.title == "child" }
            compose.runOnUiThread { browser().updateSettings { it.copy(httpsOnly = true) } }
            Thread.sleep(500)
            TestPages.runInPage(window, "window.wrappedJSObject.go('$insecure'); true")
            compose.waitUntil(30_000) { opener.loadError != null && !opener.isLoading }
            TestPages.runInPage(window, "window.wrappedJSObject.go('${ErrorPages.OPEN_INSECURE}'); true")
            Thread.sleep(3_000)
            assertTrue(opener.loadError != null)
            assertTrue(server.requests.none { it.first == "/page" })
            compose.runOnUiThread { browser().closeTab(child.id) }
        } finally {
            compose.runOnUiThread {
                browser().updateSettings { it.copy(httpsOnly = false) }
                GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains")
            }
        }
    }

    /**
     * A new window's first address goes through the same checks as any load: a site the Profile
     * reached over https before isn't opened over http by the fallback, and a click id goes
     * before the site hears it.
     */
    @Test
    fun aWindowsFirstAddressIsUpgradedAndLosesItsTrackingParameters() {
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<a id=go target=_blank href='/child?id=7&fbclid=IwAR0' style='position:fixed;inset:0'>open</a>"),
                "/child?id=7" to "<title>child</title>",
                "/page" to "<title>plain http</title>",
            ),
            loopback = true,
        )
        val insecure = server.url("/page").replace("127.0.0.1", INSECURE_HOST)
        val origin = "https://" + insecure.removePrefix("http://").substringBefore('/')
        val before = app.jrny.browser.tab.SecureBefore.inHistory
        app.jrny.browser.tab.SecureBefore.inHistory = { _, asked -> asked == origin }
        compose.runOnUiThread {
            GeckoPreferenceController.setGeckoPref("network.dns.localDomains", INSECURE_HOST, GeckoPreferenceController.PREF_BRANCH_USER)
        }
        try {
            val opener = load(server.url("/opener"), "opener")
            val openerTab = selected()
            val child = openWindowFrom(opener, openerTab)
            val window = shownTab()
            runCatching { compose.waitUntil(15_000) { !window.isLoading && window.title == "child" } }
                .onFailure { throw AssertionError("the window has url=${window.url} title=${window.title} loading=${window.isLoading} error=${window.loadError} requests=${server.requests}") }
            assertEquals(server.url("/child?id=7"), window.url)
            assertTrue(server.requests.toString(), server.requests.none { "fbclid" in it.first })
            compose.runOnUiThread { browser().closeTab(child.id) }
            compose.waitUntil(10_000) { selected().id == openerTab.id }

            // The link now goes to the site that was reached securely before, whose https isn't there.
            TestPages.runInPage(opener, "document.getElementById('go').href='$insecure'; true")
            val second = openWindowFrom(opener, openerTab)
            val refused = shownTab()
            compose.waitUntil(30_000) { refused.loadError != null && !refused.isLoading }
            assertEquals(app.jrny.browser.tab.ErrorPages.Kind.HttpOnly, refused.loadError)
            assertTrue(server.requests.toString(), server.requests.none { it.first.startsWith("/page") })
            compose.runOnUiThread { browser().closeTab(second.id) }
        } finally {
            app.jrny.browser.tab.SecureBefore.inHistory = before
            compose.runOnUiThread { GeckoPreferenceController.clearGeckoUserPref("network.dns.localDomains") }
        }
    }

    @Test
    fun aWindowCantOpenItsOpenersCertificateDetails() {
        // The opener goes to a device whose certificate Okapi refuses, and its error page has
        // "Details". The window it opened then sends it to the address of that link.
        val device = TestServer(mapOf("/" to "<title>router</title>"), loopback = true, tls = true).also { servers += it }
        val server = serve(
            mapOf(
                "/opener" to fullPage("opener", "<button style='position:fixed;inset:0;width:100%;height:100%' onclick=\"window.open('/child')\">open</button>"),
                "/child" to "<title>child</title><script>function go(u){opener.location=u}</script>",
            ),
            loopback = true,
        )
        val opener = load(server.url("/opener"), "opener")
        val child = openWindowFrom(opener, selected())
        val window = shownTab()
        compose.waitUntil(15_000) { window.title == "child" }
        TestPages.runInPage(window, "window.wrappedJSObject.go('${device.url("/")}'); true")
        compose.waitUntil(30_000) { opener.loadError != null && !opener.isLoading }
        TestPages.runInPage(window, "window.wrappedJSObject.go('${ErrorPages.CERTIFICATE_DETAILS}'); true")
        Thread.sleep(3_000)
        assertNull(opener.certificateAsk)
        // The person's own "Details", from the keyboard on the error page, still opens them.
        compose.runOnUiThread { browser().closeTab(child.id) }
        compose.waitUntil(10_000) { shownTab() === opener && app.jrny.browser.ui.SessionViews.viewOf(opener.session) != null }
        // "Try again", then "Details". Keys that reach the page before its view has the focus
        // are lost, so they go again until the details open.
        repeat(3) {
            if (opener.certificateAsk == null) {
                compose.waitForIdle()
                Thread.sleep(1_000)
                TestPages.pressKeys(opener, android.view.KeyEvent.KEYCODE_TAB, android.view.KeyEvent.KEYCODE_TAB, android.view.KeyEvent.KEYCODE_ENTER)
                runCatching { compose.waitUntil(5_000) { opener.certificateAsk != null } }
            }
        }
        assertNotNull("the person's own Details didn't open", opener.certificateAsk)
        compose.runOnUiThread { opener.closeCertificateAsk() }
    }

    @Test
    fun aPageCantOpenTheCertificateDetailsOfAWindowItOpened() {
        // The page opens a device whose certificate Okapi refuses in a window, then sends the
        // window to the address of "Details" while its error page shows: by itself, and on the
        // person's next tap on the page, with the address a page can know.
        val device = TestServer(mapOf("/" to "<title>router</title>"), loopback = true, tls = true).also { servers += it }
        val server = serve(
            mapOf(
                "/opener" to fullPage(
                    "opener",
                    "<button style='position:fixed;inset:0;width:100%;height:100%' " +
                        "onclick=\"if (window.w) { go('okapi-error:certificate-details'); document.title = 'guessed' } else w = window.open('${device.url("/")}')\">open</button>" +
                        "<script>function go(u){w.location=u}</script>",
                ),
            ),
            loopback = true,
        )
        val opener = load(server.url("/opener"), "opener")
        val openerId = selected()
        openWindowFrom(opener, openerId)
        val windowId = selected()
        val window = shownTab()
        compose.waitUntil(30_000) { window.loadError != null && !window.isLoading }
        TestPages.runInPage(opener, "window.wrappedJSObject.go('${ErrorPages.CERTIFICATE_DETAILS}'); true")
        Thread.sleep(3_000)
        assertNull(window.certificateAsk)

        compose.runOnUiThread { browser().selectTab(activeProfile(), openerId.id) }
        compose.waitUntil(10_000) { shownTab() === opener }
        compose.waitForIdle()
        TestPages.tapPage(opener)
        compose.waitUntil(10_000) { opener.title == "guessed" }
        Thread.sleep(3_000)
        assertNull(window.certificateAsk)
        compose.runOnUiThread { browser().closeTab(windowId.id) }
    }

    private companion object {
        /** A name for the loopback server, which "Only secure connections" treats as a site on the web. */
        const val INSECURE_HOST = "okapi-http.test"
    }
}
