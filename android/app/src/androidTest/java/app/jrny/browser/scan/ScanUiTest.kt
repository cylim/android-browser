package app.jrny.browser.scan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.BrowserWindow
import app.jrny.browser.ui.TestProfiles
import app.jrny.browser.ui.TestTabs
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The QR code scanner: it shows what a code says, and opens it only when asked (SPEC, "Scan a QR code"). */
@RunWith(AndroidJUnit4::class)
class ScanUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aCodeIsShownAndOpensOnlyWhenChosen() {
        val chosen = mutableListOf<String>()
        compose.setContent {
            JrnyTheme { ScanScreen(granted = false, refused = false, onAllow = {}, onChosen = { chosen += it }, onClose = {}, initialFound = "https://example.com/menu") }
        }
        compose.onNodeWithTag("scanner-text").assertTextEquals("https://example.com/menu")
        compose.onNodeWithText("The code links to").assertExists()
        assertEquals(emptyList<String>(), chosen)
        compose.onNodeWithTag("scanner-open").assertTextEquals("Open").performClick()
        assertEquals(listOf("https://example.com/menu"), chosen)
    }

    @Test
    fun textThatIsNotALinkOffersASearchAndScanningAgainForgetsIt() {
        compose.setContent {
            JrnyTheme { ScanScreen(granted = false, refused = false, onAllow = {}, onChosen = {}, onClose = {}, initialFound = "table 12") }
        }
        compose.onNodeWithTag("scanner-open").assertTextEquals("Search")
        compose.onNodeWithTag("scanner-again").performClick()
        compose.onNodeWithTag("scanner-text").assertDoesNotExist()
    }

    @Test
    fun withoutTheCameraItSaysWhyAndOffersToAllowIt() {
        val allowed = mutableListOf<Unit>()
        compose.setContent {
            JrnyTheme { ScanScreen(granted = false, refused = true, onAllow = { allowed += Unit }, onChosen = {}, onClose = {}) }
        }
        compose.onNodeWithTag("scanner-allow").performClick()
        assertEquals(1, allowed.size)
    }

    /**
     * Scans from the address field of a Tab, or a Private Tab, with a stand-in for the scanner:
     * the person chose to open a code. Gives the scanner's intent.
     */
    private fun scanFromAddressField(private: Boolean): Intent {
        assumeTrue("this device has no camera", canScan(context))
        lateinit var tab: Tab
        val id = ProfileId("test-scan")
        compose.runOnUiThread { tab = Tab(context, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id)) }
        val asked = mutableListOf<Intent>()
        val scanner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    asked += contract.createIntent(context, input)
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().putExtra(ScanActivity.EXTRA_TEXT, "https://example.com/scanned"))
                }
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides scanner) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    JrnyTheme {
                        val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, null, "", 0, selected = true, isPrivate = private)
                        BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                    }
                }
            }
        }
        try {
            compose.onNodeWithTag("address").performClick()
            compose.onNodeWithTag("scan-qr").performClick()
            compose.waitUntil(15_000) { tab.url == "https://example.com/scanned" }
        } finally {
            compose.runOnUiThread { tab.destroy() }
        }
        return asked.single()
    }

    @Test
    fun theAddressFieldOpensWhatTheScannerHandsBack() {
        assertEquals(false, scanFromAddressField(private = false).getBooleanExtra(ScanActivity.EXTRA_PRIVATE, true))
    }

    @Test
    fun aPrivateTabOpensTheScannerAsPrivate() {
        assertEquals(true, scanFromAddressField(private = true).getBooleanExtra(ScanActivity.EXTRA_PRIVATE, false))
    }

    @Test
    fun overAPrivateTabTheScannerCannotBeCaptured() {
        fun secure(private: Boolean): Boolean {
            val intent = ScanActivity.Contract.createIntent(context, private)
            return ActivityScenario.launch<ScanActivity>(intent).use { scenario ->
                var flags = 0
                scenario.onActivity { flags = it.window.attributes.flags }
                flags and WindowManager.LayoutParams.FLAG_SECURE != 0
            }
        }
        assertEquals(true, secure(private = true))
        assertEquals(false, secure(private = false))
    }

    @Test
    fun theScannerShowsTheCameraOnceAllowed() {
        assumeTrue("this device has no camera", canScan(context))
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        ActivityScenario.launch(ScanActivity::class.java).use { scenario ->
            // The camera opens, and frames are read, for a while without trouble.
            Thread.sleep(3_000)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity -> assertEquals(false, activity.isFinishing) }
        }
    }
}
