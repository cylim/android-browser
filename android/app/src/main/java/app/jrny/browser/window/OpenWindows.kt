package app.jrny.browser.window

import android.app.Activity

/**
 * The Custom Tab and web app windows open now, oldest first. Each keeps live pages, so at most
 * [MAX] are open: a new one closes the oldest. Use it on the main thread.
 */
object OpenWindows {
    const val MAX = 3

    private val open = mutableListOf<Activity>()

    fun opened(window: Activity) {
        open += window
        while (open.size > MAX) open.removeAt(0).finish()
    }

    fun closed(window: Activity) {
        open -= window
    }

    /** How many are open, for tests. */
    val count: Int get() = open.size
}
