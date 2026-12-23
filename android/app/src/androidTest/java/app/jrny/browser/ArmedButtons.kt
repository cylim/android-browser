package app.jrny.browser

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag

/**
 * For tests of a question a page raises, whose yes waits a moment before it takes a tap (SPEC,
 * "Page dialogs"). Stops [compose]'s clock and runs it one frame at a time until [tag] shows, so
 * the test can tap it at once, in the frame it appeared.
 */
fun ComposeTestRule.stopClockUntilShown(tag: String) {
    mainClock.autoAdvance = false
    val deadline = System.currentTimeMillis() + 15_000
    while (onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
        check(System.currentTimeMillis() < deadline) { "$tag never showed" }
        mainClock.advanceTimeByFrame()
        Thread.sleep(16)
    }
}
