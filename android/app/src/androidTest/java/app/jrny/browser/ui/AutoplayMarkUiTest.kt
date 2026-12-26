package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.media.tonePage
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The address field's mark for a page whose sound Autoplay blocked, and where it leads (SPEC, "Site permissions and Site settings"). */
@RunWith(AndroidJUnit4::class)
class AutoplayMarkUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val server = TestServer(mapOf("/page" to tonePage("<audio id=a loop autoplay></audio>", onTap = "a.play()")))
    private lateinit var tab: Tab

    @After
    fun tearDown() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    @Test
    fun aPageWhoseSoundWasBlockedIsMarkedAndTheMarkLeadsToTheSitesSettings() {
        compose.runOnUiThread {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            // Settings → Autoplay as it comes: sound waits for a tap.
            tab = Tab(context, WebProfile.of(ProfileId("test-autoplay-mark")))
            tab.load(server.url("/page"))
        }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    val saved = SavedTab(TabId(1), TestProfiles.personal.id, tab.url, "song page", 0, selected = true)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                }
            }
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.autoplayBlocked }
        compose.onNodeWithTag("autoplay-blocked").assertContentDescriptionEquals("Autoplay blocked on this page").performClick()
        compose.onNodeWithTag("panel-SiteSettings").assertExists()
    }
}
