package app.jrny.browser

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick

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

/**
 * After [stopClockUntilShown]: lets [tag]'s wait pass and taps it, until [answered]. The wait starts
 * only once the question's window has the focus, which Android gives it in its own time.
 */
fun ComposeTestRule.tapOnceArmed(tag: String, answered: () -> Boolean) {
    val deadline = System.currentTimeMillis() + 15_000
    while (!answered()) {
        check(System.currentTimeMillis() < deadline) { "$tag never took a tap" }
        mainClock.advanceTimeBy(600)
        if (onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) onAllNodesWithTag(tag).onFirst().performClick()
        mainClock.advanceTimeByFrame()
        Thread.sleep(50)
    }
}
