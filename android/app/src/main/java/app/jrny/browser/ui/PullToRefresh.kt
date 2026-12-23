package app.jrny.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.PanZoomController.InputResultDetail

/**
 * A page's view that hears from the engine what the page did with each touch: whether a script
 * of the page took it, as a map or a chat does, and whether the part of the page under the
 * finger can still scroll up (SPEC, "Pull to refresh").
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class PageGeckoView(context: Context) : GeckoView(context) {
    /** True from a touch reaching the pull-to-refresh layout until it reaches this view. */
    private var touchComing = false

    /** What the engine said about the touch that started the gesture, or null until it has. */
    private var started: InputResultDetail? = null

    /** The engine's answer still to come about the touch that started the latest gesture. */
    private var latest: GeckoResult<InputResultDetail>? = null

    /** A touch starts: until the engine has said what the page does with it, nothing pulls. */
    fun touchStarts() {
        touchComing = true
        started = null
    }

    /**
     * Each touch goes to the engine once, as GeckoView's own handling sends it, and the one that
     * starts a gesture also asks what the page did with it. The answer comes a moment later.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN || session == null) return super.onTouchEvent(event)
        touchComing = false
        started = null
        val asked = onTouchEventForDetailResult(event)
        latest = asked
        // A late answer about an earlier gesture doesn't count for this one.
        asked.accept { if (latest === asked) started = it }
        return true
    }

    /**
     * True when pulling down can only mean reloading: neither the page's scripts nor a part of it
     * that scrolls by itself takes the touch, and the page can't scroll up. While the touch is
     * still on its way to this view it is true, so the layout notes where the pull starts; once
     * the touch is here, it is false until the engine has answered.
     */
    fun mayPull(): Boolean {
        if (touchComing) return true
        val detail = started ?: return false
        val byBrowser = detail.handledResult() == PanZoomController.INPUT_RESULT_HANDLED ||
            detail.handledResult() == PanZoomController.INPUT_RESULT_UNHANDLED
        val canScrollUp = detail.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP != 0
        val pullsDown = detail.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0
        return byBrowser && !canScrollUp && pullsDown
    }
}

/** Pull to refresh around a [PageGeckoView], which decides whether a pull may start. */
@SuppressLint("ViewConstructor")
internal class PullToRefreshLayout(context: Context, val page: PageGeckoView) : SwipeRefreshLayout(context) {
    init {
        addView(page, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setOnChildScrollUpCallback { _, _ -> !page.mayPull() }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        // Seen here before the page's view gets it.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) page.touchStarts()
        return super.onInterceptTouchEvent(event)
    }
}
