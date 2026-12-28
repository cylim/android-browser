package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.engine.UpdateNotice
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import app.jrny.browser.update.UpdateState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The bar at start that offers a version ready to install (SPEC, "About"; ADR 0020). */
@RunWith(AndroidJUnit4::class)
class UpdateBarUiTest {
    @get:Rule
    val compose = createComposeRule()

    private var tab: Tab? = null

    @After
    fun tearDown() {
        tab?.let { compose.runOnUiThread { it.destroy() } }
    }

    @Test
    fun theBarsInstallSaysWhatAndroidAsksAfterTheBarGoes() {
        val page = compose.runOnUiThread { Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-update-bar"))).also { tab = it } }
        val did = mutableListOf<String>()
        var notice: UpdateNotice by mutableStateOf(UpdateNotice.Ready("0.2.0"))
        val selfUpdate = SelfUpdateUi(state = UpdateState.Ready("0.2.0"), canDownload = true, install = { did += "install" }, mayInstallApps = { false })
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    BrowserWindow(page, TestTabs.ui(), TestProfiles.ui(), links = LinksUi(update = notice, dismissUpdate = { notice = UpdateNotice.None }, selfUpdate = selfUpdate))
                }
            }
        }
        compose.onNodeWithTag("update-ready-action").performClick()
        // The bar is gone, and Android doesn't let Okapi install apps yet: Okapi says what comes next.
        compose.onNodeWithTag("update-ready-prompt").assertDoesNotExist()
        compose.onNodeWithTag("update-permission-dialog").assertIsDisplayed()
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithTag("update-permission-continue").performClick()
        assertEquals(listOf("install"), did)
    }
}
