package app.jrny.browser.ui

import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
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
import androidx.compose.ui.test.assertTextEquals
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
     * A host whose labels are written right to left reads left to right, label by label, in a
     * right-to-left layout too: `דוגמה.co.il` never shows as `co.il.` before its label, and two
     * Hebrew labels in a row keep their order. A label's own letters still run right to left.
     */
    @Test
    fun aRightToLeftHostReadsLeftToRightLabelByLabel() {
        var shown by mutableStateOf("")
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                JrnyTheme { Box(Modifier.width(320.dp)) { SiteName(shown) } }
            }
        }
        for (host in listOf("דוגמה.co.il", "דוגמה.קום", "mail.דוגמה.בדיקה.co.il")) {
            shown = host
            compose.waitForIdle()
            val (before, site) = WebAddress.splitAtRegistrableDomain(host)
            for ((tag, part) in listOf("address-site-prefix" to before, "address-site-owner" to site)) {
                if (part.isEmpty()) continue
                compose.onNodeWithTag(tag, useUnmergedTree = true).textLayout().run {
                    val text = layoutInput.text.text
                    assertEquals("$host: $tag", androidx.compose.ui.text.style.ResolvedTextDirection.Ltr, getParagraphDirection(0))
                    // Where each label lies, its marks left out: each lies right of the one before.
                    var at = 0
                    val spans = text.split('.').map { label ->
                        val range = at until at + label.length
                        at += label.length + 1
                        range.filter { text[it] != '\u200E' }
                    }.filter { it.isNotEmpty() }.map { range -> range.minOf { getBoundingBox(it).left } to range.maxOf { getBoundingBox(it).right } }
                    spans.zipWithNext().forEach { (a, b) -> assertTrue("$host: $tag is out of order: $spans", a.second <= b.first + 0.5f) }
                }
            }
        }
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

    /**
     * At double text the cut part before the owner ends at the owner: no gap after its dot, as
     * "…eb. proofpoint.com" had, where the cut text's spare room fell after it. The gap is measured
     * in the ink, against the same "web." before the same owner when it isn't cut.
     */
    @Test
    fun atDoubleTextTheCutPartEndsWhereTheOwnerStarts() {
        var host by mutableStateOf("web.proofpoint.com")
        var width by mutableStateOf(300.dp)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                JrnyTheme { Box(Modifier.width(width).background(Color.White)) { SiteName(host, prefixColor = Color.Black) } }
            }
        }
        val prefix = compose.onNodeWithTag("address-site-prefix", useUnmergedTree = true)
        fun gap(): Int {
            val row = compose.onNodeWithTag("address-site", useUnmergedTree = true)
            val left = row.fetchSemanticsNode().boundsInRoot.left
            val boundary = (prefix.fetchSemanticsNode().boundsInRoot.right - left).toInt()
            val image = row.captureToImage().toPixelMap()
            fun inked(x: Int) = (0 until image.height).any { y -> image[x, y].luminance() < 0.5f }
            return (boundary until image.width).first(::inked) - (boundary - 1 downTo 0).first(::inked) - 1
        }
        assertFalse(prefix.textLayout().isCutOnOneLine())
        val whole = gap()
        host = "urldefense.us.web.proofpoint.com"
        width = 240.dp
        compose.waitForIdle()
        assertTrue(prefix.textLayout().isCutOnOneLine())
        val cut = gap()
        // Cut, the spare room fell after the dot: 31 px on a Pixel 7, against 12 px whole.
        assertTrue("a gap of $cut px after the cut part, against $whole px when whole", cut <= whole + 3)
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
    /** A sign-in form whose password field takes the middle of the page, where a tap lands. */
    private val signInForm = "<title>sign in</title><input id=name style='width:100%;height:20vh'>" +
        "<input id=secret type=password style='width:100%;height:60vh'>"

    /** Shows the browser window at [size], with [tab] on [server]'s sign-in form, after a page without a password field. */
    private fun showForm(server: TestServer, size: DpSize) {
        newTab()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                JrnyTheme {
                    val saved = app.jrny.browser.tab.SavedTab(app.jrny.browser.tab.TabId(1), TestProfiles.personal.id, null, "", 0, selected = true)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                }
            }
        }
        // A page with no password field: no label.
        compose.runOnUiThread { tab.load(server.url("/plain")) }
        compose.waitUntil(15_000) { tab.title == "plain" && !tab.isLoading }
        compose.waitForIdle()
        notSecureLabel().assertDoesNotExist()
        compose.runOnUiThread { tab.load(server.url("/form")) }
        app.jrny.browser.TestPages.await("the page tells of its password field") { tab.passwordField == app.jrny.browser.tab.PasswordField.Present }
    }

    private fun notSecureLabel() = compose.onNodeWithTag("not-secure-label", useUnmergedTree = true)

    private fun awaitLabel(text: String) {
        runCatching { compose.waitUntil(10_000) { runCatching { notSecureLabel().assertTextEquals(text) }.isSuccess } }
        notSecureLabel().assertTextEquals(text)
    }

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    /**
     * A page over http with a password field says "Not secure" before its site, and more plainly
     * while the person types in that field, which a screen reader hears (SPEC, "Connection
     * security"). Where the window is that wide for real: a forced tablet-sized window loses the
     * page's keyboard on a phone.
     */
    @Test
    fun anHttpPageWithAPasswordFieldSaysSoAndMorePlainlyWhileThePersonTypesThere() {
        val size = DpSize(1280.dp, 800.dp)
        val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        org.junit.Assume.assumeTrue(size.width.value <= metrics.widthPixels / metrics.density && size.height.value <= metrics.heightPixels / metrics.density)
        TestServer(mapOf("/plain" to "<title>plain</title>", "/form" to signInForm)).use { server ->
            showForm(server, size)
            val mark = { compose.onNodeWithTag("site-security") }
            awaitLabel(string(app.jrny.browser.R.string.not_secure))
            compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).assertExists()
            mark().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))

            val plainly = string(app.jrny.browser.R.string.password_not_secure)
            app.jrny.browser.TestPages.tapPage(tab)
            app.jrny.browser.TestPages.await("the person types in the password field") { tab.passwordField == app.jrny.browser.tab.PasswordField.Typing }
            // The plain words where they fit beside the site, else "Not secure".
            compose.waitUntil(10_000) { runCatching { notSecureLabel().fetchSemanticsNode().config[SemanticsProperties.Text].single().text }.getOrNull() in listOf(plainly, string(app.jrny.browser.R.string.not_secure)) }
            // The site stays whole beside the words, which are cut short if they must be
            // (SPEC, "Connection security"): the person sees where the password would go.
            compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).assertExists()
            assertFalse(compose.onNodeWithTag("address-site-owner", useUnmergedTree = true).textLayout().isCutOnOneLine())
            mark().assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(plainly)))
            mark().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))

            // In another field, the page still has the password field.
            app.jrny.browser.TestPages.runInPage(tab, "document.getElementById('name').focus(); true")
            compose.waitUntil(10_000) { tab.passwordField == app.jrny.browser.tab.PasswordField.Present }
            awaitLabel(string(app.jrny.browser.R.string.not_secure))
        }
    }

    /**
     * A phone's field is narrow: while the person types a password the site stays whole, so they
     * see where it would go, the words "Not secure for passwords" show on a line of their own above
     * the field, and the crossed lock says them out loud.
     */
    @Test
    fun onAPhoneTheSiteStaysWholeWhileThePersonTypesAPassword() {
        TestServer(mapOf("/plain" to "<title>plain</title>", "/form" to signInForm)).use { server ->
            showForm(server, DpSize(411.dp, 891.dp))
            val owner = { compose.onNodeWithTag("address-site-owner", useUnmergedTree = true) }
            app.jrny.browser.TestPages.tapPage(tab)
            app.jrny.browser.TestPages.await("the person types in the password field") { tab.passwordField == app.jrny.browser.tab.PasswordField.Typing }
            compose.waitForIdle()
            owner().assertExists()
            assertFalse(owner().textLayout().isCutOnOneLine())
            val plainly = string(app.jrny.browser.R.string.password_not_secure)
            compose.onNodeWithTag("site-security").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(plainly)))
            compose.onNodeWithTag("site-security").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            compose.onNodeWithTag("password-warning-line").assertIsDisplayed().assertTextEquals(plainly)
            // The field keeps the site for itself.
            compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertDoesNotExist()
            // Leaving the field, the line goes; the crossed lock stays.
            app.jrny.browser.TestPages.runInPage(tab, "document.activeElement.blur()")
            app.jrny.browser.TestPages.await("the person left the password field") { tab.passwordField == app.jrny.browser.tab.PasswordField.Present }
            compose.waitForIdle()
            compose.onNodeWithTag("password-warning-line").assertDoesNotExist()
        }
    }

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

    /**
     * A site opened past a Safe Browsing warning says "Dangerous site", cut short in a narrow
     * field rather than swapped for the milder "Not secure" (SPEC, "Safe Browsing").
     */
    @Test
    fun aDangerousSiteIsNeverCalledOnlyNotSecure() {
        val host = "www.itisatrap.org"
        compose.setContent {
            JrnyTheme {
                Box(Modifier.width(230.dp)) {
                    SiteWithWarning(host, notSecure = true, label = app.jrny.browser.R.string.error_dangerous_title, insist = true, orNotSecure = false)
                }
            }
        }
        val label = compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertIsDisplayed()
        val shown = label.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals(string(app.jrny.browser.R.string.error_dangerous_title), shown)
        assertTrue("the words are cut short to fit", label.textLayout().isCutOnOneLine())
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
