package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A page that waits for the site's first byte looks busy at once (SPEC, "Browsing features"). */
@RunWith(AndroidJUnit4::class)
class LoadProgressUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun range() = compose.onNodeWithTag("load-progress").assertIsDisplayed().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]

    @Test
    fun theBarRunsAcrossUntilTheSiteAnswersAndThenShowsHowFarThePageIs() {
        var loading by mutableStateOf(true)
        var progress by mutableIntStateOf(0)
        compose.setContent { JrnyTheme { LoadProgress(loading, progress) } }

        // Asked for, and the engine's first 15% while the site says nothing: a bar that runs.
        assertEquals(ProgressBarRangeInfo.Indeterminate, range())
        progress = 15
        compose.waitForIdle()
        assertEquals(ProgressBarRangeInfo.Indeterminate, range())

        // The site answered: how far the page has got.
        progress = 55
        compose.waitForIdle()
        assertEquals(0.55f, range().current, 0.01f)

        loading = false
        compose.waitForIdle()
        compose.onNodeWithTag("load-progress").assertDoesNotExist()
    }
}
