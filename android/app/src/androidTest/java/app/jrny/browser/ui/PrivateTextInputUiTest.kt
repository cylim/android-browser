package app.jrny.browser.ui

import android.view.View
import android.view.inspector.WindowInspector
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.page
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** In a Private Tab the keyboard is asked not to learn what is typed in Okapi's own fields (SPEC, "Private Tabs"). */
@RunWith(AndroidJUnit4::class)
class PrivateTextInputUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(private: Boolean) {
        compose.runOnUiThread {
            val id = ProfileId("test-private-input")
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id))
            tab.load(titled("one"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    PrivateTextInput(private) {
                        val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, tab.url, "one", 0, selected = true, isPrivate = private)
                        BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                    }
                }
            }
        }
    }

    /** The imeOptions the focused text field, in any of the app's windows, gives the keyboard. */
    private fun focusedImeOptions(): Int {
        var options = -1
        compose.runOnUiThread {
            val field: View = WindowInspector.getGlobalWindowViews().mapNotNull { it.findFocus() }.first { it.onCheckIsTextEditor() }
            val info = EditorInfo()
            field.onCreateInputConnection(info)
            options = info.imeOptions
        }
        return options
    }

    private fun learns(options: Int) = options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

    @Test
    fun aPrivateTabsAddressFieldFindBarAndPageDialogDontTeachTheKeyboard() {
        show(private = true)
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        assertEquals(false, learns(focusedImeOptions()))

        compose.runOnUiThread { tab.findInPage.open() }
        compose.onNodeWithTag("find-field").performClick()
        compose.waitForIdle()
        assertEquals(false, learns(focusedImeOptions()))
        compose.runOnUiThread { tab.findInPage.close() }

        // The page asks for a line of text: its dialog is a window of its own.
        compose.runOnUiThread { tab.load(page("<title>ask</title><script>onload=function(){setTimeout(function(){prompt('Your name')},0)}</script>")) }
        compose.waitUntil(10_000) { runCatching { compose.onNodeWithTag("page-prompt-field").assertExists() }.isSuccess }
        compose.onNodeWithTag("page-prompt-field").performClick()
        compose.waitForIdle()
        assertEquals(false, learns(focusedImeOptions()))
    }

    @Test
    fun aNormalTabsAddressFieldLetsTheKeyboardLearn() {
        show(private = false)
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        assertEquals(true, learns(focusedImeOptions()))
    }
}
