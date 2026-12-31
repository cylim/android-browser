package app.jrny.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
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

    override fun setSession(session: GeckoSession) {
        PageSelection.attach(context, session)
        super.setSession(session)
    }

    override fun releaseSession(): GeckoSession? {
        session?.let(PageSelection::detach)
        releaseFillOnly(this)
        return super.releaseSession()
    }

    /** True while [handOver] gives up the session. */
    private var handingOver = false

    /**
     * Gives up the session for another view to show, without telling the engine that the page
     * lost the focus: the view that takes the session takes the focus too ([SessionViews.show]).
     * GeckoView tells the session only when it is focused as it lets go.
     */
    fun handOver() {
        handingOver = true
        try {
            releaseSession()
        } finally {
            handingOver = false
        }
    }

    override fun isFocused(): Boolean = !handingOver && super.isFocused()

    /** The Bottom Bar that slides as the person scrolls this page, or null where none does. */
    var bar: DynamicBar? = null
        set(value) {
            field = value
            applyBar()
        }

    /** The bar's height and offset as the engine last heard them. */
    private var toldHeight = -1
    private var toldOffset = -1

    /** Tells the engine how tall the bar is and how far it has slid, so the page's fixed footers ride above it. */
    fun applyBar() {
        val bar = bar
        // Only while the page lies under the bar: otherwise the page ends above it.
        val height = if (bar != null && bar.overlaid) bar.heightPx else 0
        val offset = if (height > 0) bar!!.drawnPx.toInt().coerceIn(0, height) else 0
        if (height != toldHeight) {
            // It sets the clipping to 0 too.
            setDynamicToolbarMaxHeight(height)
            toldHeight = height
            toldOffset = 0
        }
        if (offset != toldOffset) {
            // Negative: the page's fixed footers move down with the bar, to the screen's edge. At
            // the top the view moves down by what shows of the bar, so they stay on the screen.
            setVerticalClipping(-offset)
            toldOffset = offset
        }
    }

    /**
     * Under a bar at the top: its layout starts under the status bar. While the bar shows whole,
     * the layout's padding keeps the view below it, so the page ends at the screen's end. While
     * the bar slides, the view fills the layout and moves down to where the bar ends. The layout
     * itself never moves, so the touch it follows for pull to refresh doesn't jump. Called as
     * Compose reads the bar, so the view moves in the same frame as the bar, and the page doesn't
     * jump either.
     */
    fun moveWithBar() {
        val bar = bar
        val top = bar != null && bar.atTop
        val overlaid = top && bar!!.overlaid
        (parent as? PullToRefreshLayout)?.keepBelow(if (top && !overlaid) bar!!.heightPx else 0)
        translationY = if (overlaid) bar!!.shownPx else 0f
    }

    /** Where the finger was at the last move, and whether it has gone past the touch slop. */
    private var lastY = 0f
    private var downY = 0f
    private var moved = false
    private var pinching = false

    /**
     * Slides the bar with the finger while the engine scrolls the page itself (SPEC, "Bottom
     * Bar"). A touch the page's script takes, one that scrolls a part of the page, or one on a
     * page with nothing to scroll brings the bar back, and so does a tap where the bar belongs,
     * along the bottom edge.
     */
    private fun slideBar(event: MotionEvent) {
        val bar = bar ?: return
        when (event.actionMasked) {
            // On the screen, not in the view, which moves with a bar at the top.
            MotionEvent.ACTION_DOWN -> {
                lastY = event.rawY
                downY = event.rawY
                moved = false
                pinching = false
                bar.dragging = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> pinching = true
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - lastY
                lastY = event.rawY
                if (kotlin.math.abs(event.rawY - downY) > android.view.ViewConfiguration.get(context).scaledTouchSlop) moved = true
                if (pinching || !moved) return
                val detail = started ?: return
                // The engine scrolls the page itself, not a script of the page nor a part of it.
                if (detail.handledResult() == PanZoomController.INPUT_RESULT_HANDLED) bar.scrolled(dy) else bar.show()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val edge = if (bar.atTop) event.y <= bar.heightPx else event.y >= height - bar.heightPx
                val alongTheEdge = !moved && event.actionMasked == MotionEvent.ACTION_UP && edge
                if (alongTheEdge) bar.show()
                bar.settle()
            }
        }
        applyBar()
    }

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
        slideBar(event)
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

    /** Lays the page out [px] below the layout's top, and its spinner comes that much further down. */
    fun keepBelow(px: Int) {
        if (paddingTop == px) return
        setPadding(0, px, 0, 0)
        setProgressViewEndTarget(false, (SPINNER_END_DP * resources.displayMetrics.density).toInt() + px)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        // Seen here before the page's view gets it.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) page.touchStarts()
        return super.onInterceptTouchEvent(event)
    }
}

/** Where SwipeRefreshLayout's spinner stops by default, below the layout's top. */
private const val SPINNER_END_DP = 64
