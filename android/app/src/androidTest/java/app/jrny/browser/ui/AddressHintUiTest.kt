package app.jrny.browser.ui

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList as ComposeLocales
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.R
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.scan.canScan
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The address field's hint shows whole on a phone, in every language, beside the QR code and voice buttons. */
@RunWith(AndroidJUnit4::class)
class AddressHintUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tab: Tab

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun hintIn(language: String): String {
        val configuration = Configuration(context.resources.configuration).apply { setLocales(LocaleList(Locale.forLanguageTag(language))) }
        return context.createConfigurationContext(configuration).getString(R.string.address_hint)
    }

    @Test
    fun theHintShowsWholeOnAPhoneInEveryLanguage() {
        // The tightest field: a camera and a speech recognizer each put a button in it.
        assumeTrue("this device has no speech recognizer", VoiceSearch.available(context))
        assumeTrue("this device has no camera", canScan(context))
        compose.runOnUiThread { tab = Tab(context, WebProfile.of(ProfileId("test-address-hint"))) }
        var language by mutableStateOf("en")
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp)) then
                    DeviceConfigurationOverride.Locales(ComposeLocales(language)),
            ) {
                JrnyTheme {
                    val saved = SavedTab(TabId(1), TestProfiles.personal.id, null, "", 0, selected = true)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                }
            }
        }
        val cut = mutableListOf<String>()
        for (each in LANGUAGES) {
            compose.runOnIdle { language = each }
            // A new, empty Tab starts with the field being edited, so its hint and both buttons show.
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("voice-search").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("scan-qr").fetchSemanticsNodes().isNotEmpty()
            }
            val hint = hintIn(each)
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(hint, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            val layout = results.single()
            val needs = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            if (layout.lineCount != 1 || layout.isLineEllipsized(0) || needs > layout.size.width) {
                cut += "$each \"$hint\" needs ${needs.toInt()} px, has ${layout.size.width}"
            }
        }
        assertTrue("cut off: $cut", cut.isEmpty())
    }

    private companion object {
        /** Okapi's 18 languages (res/values-*). */
        val LANGUAGES = listOf("en", "ar", "de", "es", "fr", "hi", "id", "it", "ja", "ko", "nl", "pl", "pt-BR", "ru", "tr", "vi", "zh-CN", "zh-TW")
    }
}
