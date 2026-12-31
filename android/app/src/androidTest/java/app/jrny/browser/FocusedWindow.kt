package app.jrny.browser

import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso

/**
 * Back and the keyboard, for the window on top. Espresso picks a window once, by which one has the
 * focus, and then waits ten seconds for that one. A dialog or menu that just opened or closed can
 * show before Android moves the focus, on a slow device by half a second, and Espresso then waits
 * for the window behind it until it fails. So these wait for the window on top to have the focus.
 */
fun pressBack() {
    awaitFocusOnTop()
    Espresso.pressBack()
}

/** Closes the keyboard of the window on top, if it is open. See [pressBack]. */
fun closeKeyboard() {
    awaitFocusOnTop()
    Espresso.closeSoftKeyboard()
}

/**
 * Taps [tag], a button that takes no tap for a moment after its question shows (SPEC, "Page
 * dialogs"). That moment starts once the window has the focus, so this waits for the focus; the
 * tap then waits for Compose, which is busy until the moment is over.
 */
fun ComposeTestRule.tapArmed(tag: String) {
    awaitFocusOnTop()
    waitForIdle()
    onNodeWithTag(tag).performClick()
}

/** Waits until the last window opened that can take the focus has it. After [FOCUS_MS], Espresso's own wait and error follow. */
private fun awaitFocusOnTop() {
    val until = System.currentTimeMillis() + FOCUS_MS
    while (System.currentTimeMillis() < until) {
        if (TestPages.onMain { WindowInspector.getGlobalWindowViews().lastOrNull(::takesFocus)?.hasWindowFocus() != false }) return
        Thread.sleep(20)
    }
}

private fun takesFocus(window: View): Boolean {
    val flags = (window.layoutParams as? WindowManager.LayoutParams)?.flags ?: return false
    return window.isShown && flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
}

private const val FOCUS_MS = 5_000L
