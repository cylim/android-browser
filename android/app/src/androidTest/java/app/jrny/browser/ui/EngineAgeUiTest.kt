package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration

/** What About and the bar at start say about an old engine (SPEC, "About"). */
@RunWith(AndroidJUnit4::class)
class EngineAgeUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private val built = EngineAge.builtAt!!

    private fun showAbout(daysAfterBuild: Long) = compose.setContent {
        JrnyTheme { Column { AboutSection("0.1.0", { opened += it }, now = built + Duration.ofDays(daysAfterBuild)) } }
    }

    @Test
    fun anOldEngineIsToldWithAWayToTheNewestVersion() {
        showAbout(daysAfterBuild = 40)
        compose.onNodeWithTag("about-engine-old").assertIsDisplayed().performClick()
        assertEquals(listOf(EngineAge.LATEST_RELEASE), opened)
    }

    @Test
    fun aRecentEngineIsNotMentioned() {
        showAbout(daysAfterBuild = 1)
        compose.onNodeWithTag("about-engine-old").assertDoesNotExist()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun theBarAtStartOffersTheNewestVersion() {
        compose.setContent { JrnyTheme { EngineOldPrompt(onGet = { opened += EngineAge.LATEST_RELEASE }, onDismiss = {}) } }
        compose.onNodeWithTag("engine-old-prompt").assertIsDisplayed()
        compose.onNodeWithTag("engine-old-action").performClick()
        assertEquals(listOf(EngineAge.LATEST_RELEASE), opened)
    }
}
