package app.jrny.browser

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.IdlingResource
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.view.children
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Compose's test rule, with a moment for a node to show. Compose waits until it is idle before it
 * looks for a node, but a window that just opened counts as idle before Android has laid it out,
 * and its lists have no rows until then. On GitHub's slow machines a test could look in between.
 * So `onNode` waits up to [SHOWS_MS] for its node. It doesn't while a test stops the clock.
 * Its waits also end when Compose keeps a layout that no frame is coming for ([FrameForAForgottenLayout]).
 *
 * The rules here are Compose's v2 ones. Under the older ones an effect that comes back from
 * `withContext` can go on, and compose, on a background thread, which the app never does.
 *
 * [rule] is Compose's own, for what takes no other, as its accessibility checks do.
 */
open class PatientComposeRule<R : ComposeContentTestRule>(val rule: R) : ComposeContentTestRule by rule {
    init {
        rule.registerIdlingResource(FrameForAForgottenLayout)
    }

    override fun onNode(matcher: SemanticsMatcher, useUnmergedTree: Boolean): SemanticsNodeInteraction = rule.onNodeOnceShown(matcher, useUnmergedTree)
}

private class PatientEmptyRule(private val rule: ComposeTestRule) : ComposeTestRule by rule {
    init {
        rule.registerIdlingResource(FrameForAForgottenLayout)
    }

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

/**
 * Asks for a frame when Compose holds a layout and Android has none coming. As the keyboard goes
 * away, Android lays the whole window out again without a view asking for it. Compose can end that
 * pass with the page's view, already in its right place, marked for one more layout, and it asks
 * for no frame, since a layout was under way. The next frame clears the mark. The app gets one as
 * soon as anything on the screen changes, but a test that waits for Compose to be idle changes
 * nothing, and on Android 10 it waited until it failed.
 *
 * Compose asks each of its idling resources every 20 ms while it is busy, on the main thread.
 */
private object FrameForAForgottenLayout : IdlingResource {
    override val isIdleNow: Boolean
        get() {
            if (Looper.myLooper() == Looper.getMainLooper()) WindowInspector.getGlobalWindowViews().forEach(::drawIfForgotten)
            return true
        }

    private fun drawIfForgotten(view: View) {
        if (view is ViewRootForTest && view.hasPendingMeasureOrLayout && !view.isLayoutRequested) view.invalidate()
        if (view is ViewGroup) view.children.forEach(::drawIfForgotten)
    }
}

/** How long a node may take to show. */
private const val SHOWS_MS = 1_000L

/**
 * A [PatientComposeRule] that starts the activity [A], as on a device last used by touch. A test
 * that presses a key leaves Android in key mode, which outlives its window and its app.
 */
class PatientActivityRule<A : ComponentActivity>(rule: AndroidComposeTestRule<ActivityScenarioRule<A>, A>) :
    PatientComposeRule<AndroidComposeTestRule<ActivityScenarioRule<A>, A>>(rule) {
    override fun apply(base: Statement, description: Description): Statement {
        val test = rule.apply(base, description)
        return object : Statement() {
            override fun evaluate() {
                InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
                test.evaluate()
            }
        }
    }

    val activityRule: ActivityScenarioRule<A> get() = rule.activityRule
    val activity: A get() = rule.activity
}

/** [createComposeRule], [PatientComposeRule]'s way. */
fun patientComposeRule(): PatientComposeRule<ComposeContentTestRule> = PatientComposeRule(createComposeRule())

/** [createEmptyComposeRule], [PatientComposeRule]'s way. */
fun patientEmptyComposeRule(): ComposeTestRule = PatientEmptyRule(createEmptyComposeRule())

/** [createAndroidComposeRule], [PatientComposeRule]'s way. */
inline fun <reified A : ComponentActivity> patientActivityRule(): PatientActivityRule<A> = PatientActivityRule(createAndroidComposeRule<A>())
