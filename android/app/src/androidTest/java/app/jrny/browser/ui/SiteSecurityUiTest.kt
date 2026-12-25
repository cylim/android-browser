package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertContentDescriptionEquals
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
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.PageSecurity.Connection
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The page's connection at the start of the address field, and the sheet it opens (SPEC, "Connection security"). */
@RunWith(AndroidJUnit4::class)
class SiteSecurityUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val server = TestServer(mapOf("/form" to "<title>form</title><input type=password>"))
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
