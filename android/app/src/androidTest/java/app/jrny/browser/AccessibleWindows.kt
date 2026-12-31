package app.jrny.browser

import android.view.inspector.WindowInspector
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator

/**
 * Google's Accessibility Test Framework on every window the app shows now, menus and sheets too,
 * for windows outside the browser's own, which `AccessibilityChecksTest` walks. It takes a
 * screen's nodes as Android 14 and later give them.
 */
object AccessibleWindows {
    /** Fails with [screen]'s name and the views that break a check. */
    fun check(screen: String) = TestPages.onMain {
        val views = WindowInspector.getGlobalWindowViews().filter { it.isShown }
        check(views.isNotEmpty()) { "no window on $screen" }
        views.forEach { view ->
            try {
                AccessibilityValidator().setRunChecksFromRootView(true).check(view)
            } catch (e: RuntimeException) {
                throw AssertionError("On $screen: ${e.message}", e)
            }
        }
    }
}
