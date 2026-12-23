package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.then
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.ThemeChoice
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Throwaway: screenshots for review. Not committed. */
class ZzShots {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(800)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun run(name: String, size: DpSize, private: Boolean, dark: Boolean, scale: Float = 1f, sheet: Boolean = false) {
        val server = TestServer(mapOf("/form" to "<title>Sign in</title><h1>Sign in</h1><input type=password>"))
        lateinit var tab: Tab
        compose.runOnUiThread {
            val id = ProfileId("shots")
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, if (private) WebProfile.privateOf(id, 1) else WebProfile.of(id))
            tab.load(server.url("/form"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.security != null }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size) then DeviceConfigurationOverride.FontScale(scale)) {
                JrnyTheme(if (dark) ThemeChoice.Dark else ThemeChoice.Light) {
                    val saved = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, tab.url, "Sign in", 0, selected = true, isPrivate = private)
                    BrowserWindow(tab, TestTabs.ui(listOf(saved, TestTabs.tab(2, "News of the day", "https://news.example.com/"))), TestProfiles.ui())
                }
            }
        }
        if (sheet) compose.onNodeWithTag("site-security").performClick()
        shot(name)
        compose.runOnUiThread { tab.destroy() }
        server.close()
    }

    @Test fun phone() = run("phone", DpSize(411.dp, 891.dp), private = false, dark = false)
    @Test fun phonePrivateDark() = run("phone-private-dark", DpSize(411.dp, 891.dp), private = true, dark = true)
    @Test fun phoneSheet() = run("phone-sheet", DpSize(411.dp, 891.dp), private = false, dark = false, sheet = true)
    @Test fun phoneBig() = run("phone-200", DpSize(411.dp, 891.dp), private = false, dark = false, scale = 2f)
    @Test fun tablet() = run("tablet", DpSize(1280.dp, 800.dp), private = true, dark = false)
}
