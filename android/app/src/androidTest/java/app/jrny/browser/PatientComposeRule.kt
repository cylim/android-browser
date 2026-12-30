package app.jrny.browser

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule

/**
 * Compose's test rule, with a moment for a node to show. Compose waits until it is idle before it
 * looks for a node, but a window that just opened counts as idle before Android has laid it out,
 * and its lists have no rows until then. On GitHub's slow machines a test could look in between.
 * So `onNode` waits up to [SHOWS_MS] for its node. It doesn't while a test stops the clock.
 *
 * [rule] is Compose's own, for what takes no other, as its accessibility checks do.
 */
open class PatientComposeRule<R : ComposeContentTestRule>(val rule: R) : ComposeContentTestRule by rule {
    override fun onNode(matcher: SemanticsMatcher, useUnmergedTree: Boolean): SemanticsNodeInteraction = rule.onNodeOnceShown(matcher, useUnmergedTree)
}

private class PatientEmptyRule(private val rule: ComposeTestRule) : ComposeTestRule by rule {
    override fun onNode(matcher: SemanticsMatcher, useUnmergedTree: Boolean): SemanticsNodeInteraction = rule.onNodeOnceShown(matcher, useUnmergedTree)
}

private fun ComposeTestRule.onNodeOnceShown(matcher: SemanticsMatcher, useUnmergedTree: Boolean): SemanticsNodeInteraction {
    val until = System.currentTimeMillis() + SHOWS_MS
    while (mainClock.autoAdvance && Looper.myLooper() != Looper.getMainLooper() && System.currentTimeMillis() < until) {
        if (onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()) break
        Thread.sleep(20)
    }
    return onNode(matcher, useUnmergedTree)
}

/** How long a node may take to show. */
private const val SHOWS_MS = 1_000L

/** A [PatientComposeRule] that starts the activity [A]. */
class PatientActivityRule<A : ComponentActivity>(rule: AndroidComposeTestRule<ActivityScenarioRule<A>, A>) :
    PatientComposeRule<AndroidComposeTestRule<ActivityScenarioRule<A>, A>>(rule) {
    val activityRule: ActivityScenarioRule<A> get() = rule.activityRule
    val activity: A get() = rule.activity
}

/** [createComposeRule], [PatientComposeRule]'s way. */
fun patientComposeRule(): PatientComposeRule<ComposeContentTestRule> = PatientComposeRule(createComposeRule())

/** [createEmptyComposeRule], [PatientComposeRule]'s way. */
fun patientEmptyComposeRule(): ComposeTestRule = PatientEmptyRule(createEmptyComposeRule())

/** [createAndroidComposeRule], [PatientComposeRule]'s way. */
inline fun <reified A : ComponentActivity> patientActivityRule(): PatientActivityRule<A> = PatientActivityRule(createAndroidComposeRule<A>())
