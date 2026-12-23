package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A mouse on the Tab list: the right button opens a row's menu, the middle one closes its Tab (SPEC, "Mouse"). */
@RunWith(AndroidJUnit4::class)
class MouseUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val selected = mutableListOf<TabId>()
    private val closed = mutableListOf<TabId>()

    @Before
    fun show() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-mouse")))
            tab.load(titled("start"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "start navigate" }
        val tabs = listOf(TestTabs.one, TestTabs.tab(2, "two", "http://example.com/two"))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1280.dp, 800.dp))) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(tabs, selectedIds = selected, closed = closed), TestProfiles.ui()) }
            }
        }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun click(button: MouseButton) = compose.onNodeWithTag("tab-row-2").performMouseInput {
        moveTo(center)
        press(button)
        release(button)
    }

    @Test
    fun theRightButtonOpensTheRowsMenuWithoutChoosingTheTab() {
        click(MouseButton.Secondary)
        compose.onNodeWithTag("tab-pin").assertExists()
        assertEquals(emptyList<TabId>(), selected)
        assertEquals(emptyList<TabId>(), closed)
    }

    @Test
    fun theMiddleButtonClosesTheTab() {
        click(MouseButton.Tertiary)
        compose.waitForIdle()
        assertEquals(listOf(TabId(2)), closed)
        assertEquals(emptyList<TabId>(), selected)
    }

    @Test
    fun theLeftButtonStillChoosesTheTab() {
        click(MouseButton.Primary)
        compose.waitForIdle()
        assertEquals(listOf(TabId(2)), selected)
        compose.onNodeWithTag("tab-pin").assertDoesNotExist()
    }
}
