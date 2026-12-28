package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.PageSecurity.Connection
import app.jrny.browser.tab.PasswordField
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The page's connection at the start of the address field, and the sheet it opens (SPEC, "Connection security"). */
@RunWith(AndroidJUnit4::class)
class SiteSecurityUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val server = TestServer(mapOf("/form" to "<title>form</title><input type=password>", "/plain" to "<title>plain</title>"))
    private lateinit var tab: Tab
    private val opened = mutableListOf<Unit>()

    @After
    fun tearDown() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    private fun loadHttpPage(private: Boolean) {
        compose.runOnUiThread {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val id = ProfileId("test-site-security")
            tab = Tab(context, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id))
            tab.load(server.url("/form"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "form" && tab.security != null }
    }

    private fun fitsTheScreen(size: DpSize): Boolean {
        val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        return size.width.value <= metrics.widthPixels / metrics.density && size.height.value <= metrics.heightPixels / metrics.density
    }

    private fun show(size: DpSize, private: Boolean) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme {
                val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, tab.url, "form", 0, selected = true, isPrivate = private)
                BrowserWindow(tab, TestTabs.ui(listOf(saved), opened = opened), TestProfiles.ui())
            }
        }
    }

    @Test
    fun inTheBottomBarAnHttpPageIsMarkedNotSecureAndItsSheetSaysWhy() = httpPageIsMarkedNotSecure(PHONE_PORTRAIT)

    @Test
    fun inTheSidebarAnHttpPageIsMarkedNotSecureAndItsSheetSaysWhy() = httpPageIsMarkedNotSecure(TABLET_LANDSCAPE)

    private fun httpPageIsMarkedNotSecure(size: DpSize) {
        loadHttpPage(private = false)
        assertEquals(Connection.NotSecure, tab.security?.connection)
        show(size, private = false)
        compose.onNodeWithTag("site-security").assertContentDescriptionEquals("Connection is not secure").performClick()
        compose.onNodeWithTag("site-security-sheet").assertIsDisplayed()
        // Tapping the mark doesn't start an edit of the address.
        compose.onNodeWithTag("address").assertIsNotFocused()
        compose.onNodeWithTag("site-security-host").assertExists()
        compose.onNodeWithText("Don't type passwords or card numbers here", substring = true).assertExists()
        // The way to the site's settings.
        compose.onNodeWithTag("site-security-settings").performClick()
        compose.onNodeWithTag("panel-SiteSettings").assertExists()
    }

    /**
     * The sheet lists what the site was allowed or refused in the Profile, and changes it there,
     * as Chrome's page info and Firefox's site sheet do. A permission it has no answer for, and
     * another site's, aren't listed.
     */
    @Test
    fun theSheetListsTheSitesPermissionsAndChangesThem() {
        loadHttpPage(private = false)
        val origin = app.jrny.browser.site.SiteOrigin.of(server.url("/form"))!!
        val other = app.jrny.browser.site.SiteOrigin.of("https://other.example/")!!
        val changed = mutableListOf<Pair<app.jrny.browser.site.SiteSetting, Boolean>>()
        val sites = SiteSettingsUi(
            sites = listOf(
                app.jrny.browser.site.SiteSettingsEntry(origin, mapOf(app.jrny.browser.site.SiteSetting.Camera to true, app.jrny.browser.site.SiteSetting.Location to false, app.jrny.browser.site.SiteSetting.JavaScript to false)),
                app.jrny.browser.site.SiteSettingsEntry(other, mapOf(app.jrny.browser.site.SiteSetting.Microphone to true)),
            ),
            set = { at, setting, allowed -> if (at == origin) changed += setting to allowed },
        )
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalSiteSettings provides sites) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                    JrnyTheme {
                        val saved = SavedTab(TabId(1), TestProfiles.personal.id, tab.url, "form", 0, selected = true)
                        BrowserWindow(tab, TestTabs.ui(listOf(saved), opened = opened), TestProfiles.ui())
                    }
                }
            }
        }
        compose.onNodeWithTag("site-security").performClick()
        val host = origin.host
        compose.onNodeWithTag("site-security-permissions").assertExists()
        compose.onNodeWithTag("site-setting-$host-camera").assertExists()
        compose.onNodeWithTag("site-setting-$host-location").assertExists()
        // Only permissions, and only this site's.
        compose.onNodeWithTag("site-setting-$host-javascript").assertDoesNotExist()
        compose.onNodeWithTag("site-setting-$host-microphone").assertDoesNotExist()
        compose.onNodeWithTag("site-setting-$host-camera").performClick()
        compose.onNodeWithTag("site-setting-block").performClick()
        assertEquals(listOf(app.jrny.browser.site.SiteSetting.Camera to false), changed)
    }

    /** One Back closes the sheet and leaves the page where it was. Both layouts open the same sheet. */
    @Test
    fun oneBackClosesTheSheet() {
        loadHttpPage(private = false)
        show(PHONE_PORTRAIT, private = false)
        compose.onNodeWithTag("site-security").performClick()
        compose.onNodeWithTag("site-security-sheet").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithTag("site-security-sheet").assertDoesNotExist()
        assertEquals(server.url("/form"), tab.url)
    }

    /**
     * While an http page has a password field, the address field warns, and the next page starts
     * without the warning (SPEC, "Connection security"). The Bottom Bar may have no room for the
     * label, so there only the field's state is asserted.
     */
    @Test
    fun inTheBottomBarAPasswordFieldOnAnHttpPageWarnsUntilTheNextPage() = aPasswordFieldWarns(PHONE_PORTRAIT, label = false)

    @Test
    fun inTheSidebarAPasswordFieldOnAnHttpPageWarnsUntilTheNextPage() = aPasswordFieldWarns(TABLET_LANDSCAPE, label = true)

    private fun aPasswordFieldWarns(size: DpSize, label: Boolean) {
        val warning = { compose.onNodeWithTag("not-secure-label", useUnmergedTree = true) }
        loadHttpPage(private = false)
        show(size, private = false)
        compose.runOnUiThread { tab.load(server.url("/plain")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "plain" && tab.passwordField == PasswordField.None }
        compose.waitForIdle()
        warning().assertDoesNotExist()
        compose.onNodeWithTag("site-security").assertContentDescriptionEquals("Connection is not secure")
        compose.runOnUiThread { tab.load(server.url("/form")) }
        compose.waitUntil(15_000) { tab.title == "form" && tab.passwordField == PasswordField.Present }
        if (label) compose.waitUntil(5_000) { runCatching { warning().assertIsDisplayed() }.isSuccess }
        // Another page starts without it.
        compose.runOnUiThread { tab.load(server.url("/plain")) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "plain" && tab.passwordField == PasswordField.None }
        compose.waitForIdle()
        warning().assertDoesNotExist()
    }

    /** The Rail has no address field, so its own mark names the site and warns (SPEC, "Sidebar"). */
    @Test
    fun inTheRailTheMarkNamesTheSite() {
        loadHttpPage(private = false)
        show(TABLET_LANDSCAPE, private = false)
        val host = server.url("/").substringAfter("://").substringBefore(':')
        compose.onNodeWithContentDescription("Hide sidebar").performClick()
        compose.onNodeWithTag("sidebar-rail").assertExists()
        // The site is in sight with nothing typed or tapped: its whole owner domain, after "Not secure".
        compose.onNodeWithTag("rail-site").assertIsDisplayed().assertContentDescriptionEquals("$host, Not secure")
        compose.onNode(hasTestTag("address-site-owner"), useUnmergedTree = true).assertIsDisplayed().assertTextEquals(host)
        compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasTestTag("site-security") and hasAnyAncestor(hasTestTag("sidebar-rail")))
            .assertContentDescriptionEquals("$host, Connection is not secure")
            .performClick()
        compose.onNodeWithTag("site-security-host").assertTextEquals(host)
    }

    /** The line the Rail shows over the page while a field of it has the keyboard: the site, after "Not secure". */
    @Test
    fun theRailsSiteLineNamesTheSiteAfterNotSecure() {
        loadHttpPage(private = false)
        val host = server.url("/").substringAfter("://").substringBefore(':')
        compose.setContent { JrnyTheme { RailSiteLine(tab) } }
        compose.onNodeWithTag("rail-site").assertIsDisplayed().assertContentDescriptionEquals("$host, Not secure")
        compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasTestTag("address-site-owner"), useUnmergedTree = true).assertTextEquals(host)
    }

    /**
     * In the Rail, the site stays across the page's top while a field of the page has the
     * keyboard and after it lets go (SPEC, "Sidebar"). Only where a tablet-sized window is the
     * real size: on a phone the keyboard squeezes a forced tablet-sized window's page to nothing.
     */
    @Test
    fun inTheRailTypingIntoThePageShowsWhoseItIs() {
        assumeTrue(fitsTheScreen(TABLET_LANDSCAPE))
        loadHttpPage(private = false)
        show(TABLET_LANDSCAPE, private = false)
        val host = server.url("/").substringAfter("://").substringBefore(':')
        compose.onNodeWithContentDescription("Hide sidebar").performClick()

        TestPages.runInPage(tab, "document.querySelector('input').focus()")
        compose.waitUntil(10_000) { tab.typing }
        compose.onNodeWithTag("rail-site").assertIsDisplayed().assertContentDescriptionEquals("$host, Not secure")
        compose.onNodeWithTag("not-secure-label", useUnmergedTree = true).assertIsDisplayed()

        TestPages.runInPage(tab, "document.querySelector('input').blur()")
        compose.waitUntil(10_000) { !tab.typing }
        compose.onNodeWithTag("rail-site").assertIsDisplayed()
        // Expanded, the address field names the site, and the line goes.
        compose.onNodeWithContentDescription("Show sidebar").performClick()
        compose.onNodeWithTag("rail-site").assertDoesNotExist()
    }

    /** The sheet shows the certificate's SHA-256 fingerprint and the names it covers, and Copy puts the fingerprint on the clipboard. */
    @Test
    fun theSheetShowsTheCertificatesFingerprintAndCopiesIt() {
        val certificate = app.jrny.browser.TestCertificate.certificate
        val security = app.jrny.browser.tab.PageSecurity("localhost", Connection.Secure, certificate)
        compose.setContent { JrnyTheme { SiteSecurityButton("https://localhost/", security, private = false, onSiteSettings = null) } }
        compose.onNodeWithTag("site-security").performClick()
        val fingerprint = CertificateFacts.sha256(certificate)
        compose.onNodeWithTag("certificate-fingerprint").assertTextEquals(fingerprint)
        compose.onNodeWithTag("certificate-fingerprint-copy").performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clip = compose.runOnUiThread { context.getSystemService(android.content.ClipboardManager::class.java).primaryClip }
        assertEquals(fingerprint, clip?.getItemAt(0)?.text?.toString())
        CertificateFacts.names(certificate).forEach { compose.onNodeWithText(it, substring = true).assertExists() }
    }

    /**
     * A site that an authority installed on the device vouches for says so in the sheet, with the
     * authority's name, as only the device's settings, not a public authority, stand behind it.
     * Needs the test authority of [app.jrny.browser.DeviceAuthority] given and installed, as android/device-authority-test.sh does.
     */
    @Test
    fun theSheetNamesAnAuthorityInstalledOnTheDevice() {
        app.jrny.browser.DeviceAuthority.assumeInstalled()
        val security = app.jrny.browser.tab.PageSecurity("127.0.0.1", Connection.Secure, app.jrny.browser.DeviceAuthority.site)
        compose.setContent { JrnyTheme { SiteSecurityButton("https://127.0.0.1/", security, private = false, onSiteSettings = null) } }
        compose.onNodeWithTag("site-security").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("certificate-device-authority").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("certificate-device-authority")
            .assertTextEquals("Vouched for by a certificate installed on this device, not by a public authority: Okapi Test Authority")
    }

    /**
     * An http page of a site on the web says that Okapi asked for a secure connection first, and
     * one on the person's own network, which the engine doesn't ask, doesn't (SPEC, "Secure connections").
     */
    @Test
    fun theSheetOfASiteOnTheWebSaysItHadNoSecureConnection() {
        val url = androidx.compose.runtime.mutableStateOf("http://news.example/")
        compose.setContent { JrnyTheme { SiteSecurityButton(url.value, null, private = false, onSiteSettings = null) } }
        compose.onNodeWithTag("site-security").performClick()
        compose.onNodeWithTag("site-security-fell-back")
            .assertTextEquals("Okapi asks every site for a secure connection first. news.example had none, so the page opened over http.")
        url.value = "http://192.168.1.1/"
        compose.waitForIdle()
        compose.onNodeWithTag("site-security-fell-back").assertDoesNotExist()
        compose.onNodeWithTag("site-security-connection").assertTextEquals("Connection is not secure")
    }

    /** A certificate the person let through is read out as "Not secure", as the certificate dialog says (SPEC, "Error pages"). */
    @Test
    fun aCertificateLetThroughIsReadOutAsNotSecure() {
        val security = app.jrny.browser.tab.PageSecurity("192.168.1.1", Connection.NotSecure, null, exception = true)
        compose.setContent { JrnyTheme { SiteSecurityButton("https://192.168.1.1/", security, private = false, onSiteSettings = null) } }
        compose.onNodeWithTag("site-security").assertContentDescriptionEquals("Not secure")
    }

    @Test
    fun aPrivateTabsMarkIsNotALockAndItsConnectionShowsBesideIt() {
        loadHttpPage(private = true)
        show(PHONE_PORTRAIT, private = true)
        compose.onNodeWithTag("private-mark", useUnmergedTree = true).assertContentDescriptionEquals("Private Tab")
        compose.onNodeWithTag("site-security").assertContentDescriptionEquals("Connection is not secure").performClick()
        // A Private Tab remembers nothing for its sites, so there is no way to Site settings.
        compose.onNodeWithTag("site-security-sheet").assertIsDisplayed()
        compose.onNodeWithTag("site-security-settings").assertDoesNotExist()
    }

    @Test
    fun theSheetClearsTheSitesDataAfterAskingAndThePageLoadsAgain() {
        loadHttpPage(private = false)
        show(PHONE_PORTRAIT, private = false)
        val host = server.url("/").substringAfter("://").substringBefore(':')
        compose.onNodeWithTag("site-security").performClick()
        compose.onNodeWithTag("site-security-clear").performClick()
        compose.onNodeWithText("Clear cookies and site data for $host?").assertIsDisplayed()
        compose.onNodeWithText("Other Profiles keep theirs", substring = true).assertExists()
        val served = server.requests.size
        compose.onNodeWithTag("site-security-clear-confirm").performClick()
        compose.onNodeWithTag("site-security-sheet").assertDoesNotExist()
        compose.waitUntil(15_000) { server.requests.size > served }
    }

    @Test
    fun aPrivateTabsSheetSaysItClearsOnlyItsPrivateTabs() {
        loadHttpPage(private = true)
        show(PHONE_PORTRAIT, private = true)
        compose.onNodeWithTag("site-security").performClick()
        compose.onNodeWithTag("site-security-clear").performClick()
        compose.onNodeWithText("in your Private Tabs", substring = true).assertIsDisplayed()
    }

    @Test
    fun aNewAddressNeverShowsThePageBeforesConnection() {
        loadHttpPage(private = false)
        compose.runOnUiThread {
            tab.load("https://jrny-test.invalid/")
            // The field shows the new address at once; the old page's mark must not stand beside it.
            assertEquals(null, tab.security)
        }
    }

    @Test
    fun theStartPageHasNoConnectionMark() {
        compose.runOnUiThread { tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-site-security"))) }
        show(PHONE_PORTRAIT, private = false)
        compose.onNodeWithTag("site-security").assertDoesNotExist()
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
