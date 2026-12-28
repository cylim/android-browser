package app.jrny.browser.site

import android.Manifest
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserState
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.settle
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings → Site permissions (SPEC, "Site permissions and Site settings"): a permission blocked
 * there is refused to every site that has no answer of its own, without a prompt, in a Profile
 * and a Private Tab; a site the Profile allowed still gets it.
 */
@RunWith(AndroidJUnit4::class)
class PermissionDefaultsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /**
     * Asks for the location as it loads, then for the camera, one question at a time; its title
     * says how each went. Without a position fix in 3 seconds, the location counts as given.
     */
    private val page = "<title>-</title><script>" +
        "let place = '', camera = ''; const tell = () => { document.title = (place || '?') + (place && camera ? ' ' : '-') + (camera || '?') };" +
        "const film = () => navigator.mediaDevices.getUserMedia({video: true}).then(s => { s.getTracks().forEach(t => t.stop()); camera = 'granted'; tell() }," +
        " e => { camera = e.name == 'NotAllowedError' ? 'denied' : 'granted'; tell() });" +
        "navigator.geolocation.getCurrentPosition(() => { place = 'granted'; tell(); film() }," +
        " e => { place = e.code == 1 ? 'denied' : 'granted'; tell(); film() }, {timeout: 3000});</script>"
    /** Asks for a key system, ClearKey on the emulator, as ProtectedContentTest's page does. */
    private val drm = "<title>-</title><script>navigator.requestMediaKeySystemAccess('org.w3.clearkey', [{initDataTypes: ['keyids'], " +
        "audioCapabilities: [{contentType: 'audio/mp4; codecs=\\\"mp4a.40.2\\\"'}]}]).then(() => document.title = 'granted drm', e => document.title = 'refused ' + e.name)</script>"
    private val server = TestServer(mapOf("/" to page, "/drm" to drm), loopback = true)
    private val site = "defaults${System.nanoTime()}.localhost"
    private val address = server.url("/").replace("127.0.0.1", site)
    private lateinit var browser: BrowserState

    @Before
    fun setUp() {
        // Android's own dialogs are the system's, which a test can't answer: the app has both already.
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        await("the Active Profile") { browser.activeProfile.value != null }
        onMain { browser.updateSettings { it.copy(blockedPermissions = setOf(SiteSetting.Location, SiteSetting.Camera, SiteSetting.ProtectedContent)) } }
    }

    @After
    fun cleanUp() {
        onMain { browser.updateSettings { it.copy(blockedPermissions = emptySet()) } }
        server.close()
    }

    private fun asking() = compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().isNotEmpty()

    private var opened = 0

    /** Opens the page in a new Tab on screen and returns its title once both asks are answered. */
    private fun open(private: Boolean, path: String = "/"): String {
        val address = this.address.removeSuffix("/") + path + "#" + opened++
        compose.runOnUiThread {
            if (private) browser.openInPrivateTab(browser.activeProfile.value!!, address) else browser.openIncomingLink(address)
        }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.takeIf { it.url == address }?.let(browser::tabFor) }
            tab != null
        }
        runCatching { compose.waitUntil(20_000) { asking() || onMain { tab!!.title.contains(' ') } } }
            .onFailure { throw AssertionError("no answer: " + onMain { "${tab!!.title} ${tab!!.url} loading=${tab!!.isLoading} error=${tab!!.loadError}" } + " asking=" + asking(), it) }
        assertTrue("asked", !asking())
        return onMain { tab!!.title }
    }

    @Test
    fun aBlockedPermissionIsRefusedWithoutAskingUnlessTheSiteWasAllowed() {
        assertEquals("denied denied", open(private = false))
        assertEquals("denied denied", open(private = true))

        // The site's own answer comes first.
        val profile = browser.activeProfile.value!!
        val origin = SiteOrigin.of(address)!!
        compose.runOnUiThread {
            browser.setSiteSetting(profile, origin, SiteSetting.Location, true)
            browser.setSiteSetting(profile, origin, SiteSetting.Camera, true)
        }
        settle(compose, 1_000)
        assertEquals("granted granted", open(private = false))
        compose.runOnUiThread {
            browser.setSiteSetting(profile, origin, SiteSetting.Location, false)
            browser.setSiteSetting(profile, origin, SiteSetting.Camera, false)
        }
    }

    /** Protected content (DRM) can be refused to every site too, without asking. */
    @Test
    fun protectedContentBlockedForEverySiteIsRefusedWithoutAsking() {
        assertEquals("refused NotSupportedError", open(private = false, path = "/drm"))
    }
}
