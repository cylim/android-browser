package app.jrny.browser.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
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

/** Voice search hands what the device's recognizer heard to the address field (SPEC, "Browsing features"). */
@RunWith(AndroidJUnit4::class)
class VoiceSearchUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tab: Tab
    private val asked = mutableListOf<String?>()

    /** Stands in for the recognizer: each ask is answered at once with [heard]. */
    private fun recognizer(heard: String) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += (input as Intent).action
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(heard)))
            }
        }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(private: Boolean) {
        compose.runOnUiThread {
            val id = ProfileId("test-voice-search")
            tab = Tab(context, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id))
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides recognizer("okapi browser")) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                    JrnyTheme {
                        val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, null, "", 0, selected = true, isPrivate = private)
                        BrowserWindow(tab, TestTabs.ui(listOf(saved)), TestProfiles.ui())
                    }
                }
            }
        }
    }

    @Test
    fun whatTheRecognizerHeardIsSearchedFor() {
        assumeTrue("this device has no speech recognizer", VoiceSearch.available(context))
        show(private = false)
        compose.onNodeWithTag("address").performClick()
        compose.onNodeWithTag("voice-search").performClick()
        assertEquals(listOf(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), asked)
        compose.waitUntil(15_000) { tab.url == "https://www.google.com/search?q=okapi+browser" }
    }

    @Test
    fun aPrivateTabOffersNoVoiceSearch() {
        assumeTrue("this device has no speech recognizer", VoiceSearch.available(context))
        show(private = true)
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("voice-search").assertDoesNotExist()
    }
}
