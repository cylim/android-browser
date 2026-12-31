package app.jrny.browser.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import app.jrny.browser.tab.Tab

/**
 * The Bottom Bar sliding out of the way while the person scrolls a page down, and back as they
 * scroll up (SPEC, "Bottom Bar"), through the engine's dynamic toolbar. A bar at the top ([atTop])
 * slides up instead, as Firefox's does: the page view moves up with it, and the engine keeps the
 * page's fixed footers at the view's visible end ([PageGeckoView.applyBar]).
 * It never slides under the status bar, which stays in the Profile's tint. While the bar is out or on
 * its way ([overlaid]), the page lies under it, the engine knows the bar's [heightPx], and the
 * page's fixed footers ride above the bar as it slides. Once the bar is back all the way, the page
 * ends above it again, as Chrome's does, so the end of a page, even one that can't scroll, never
 * stays under it. The page keeps its layout either way: the engine lays it out for the height
 * above the bar.
 *
 * Only the person's own finger moves it, and only while the engine itself scrolls the page
 * under it ([PageGeckoView]). A page's script can scroll, but that doesn't hide the bar. Any
 * touch the page takes for itself, a drag the page can't follow, a tap along the bottom edge
 * where the bar belongs and every new page or address bring it back. So a page can't keep the
 * site's name hidden, or show its own copy of the bar in its place, once the person touches it.
 */
@Stable
class DynamicBar {
    /** How far the bar slides away, in pixels: at the bottom down to the screen's edge, at the top up to the status bar. */
    var heightPx by mutableIntStateOf(0)
        internal set

    /** True for a bar along the top, which slides up and takes the page view with it. */
    var atTop by mutableStateOf(false)
        internal set

    /** How far the bar has slid down: 0 is shown, [heightPx] is hidden. */
    var offsetPx by mutableFloatStateOf(0f)
        private set

    /** True while the finger that moves the bar is down, so it follows without easing. */
    var dragging by mutableStateOf(false)
        internal set

    /** False while something keeps the bar shown: a question, Find in page, typing, TalkBack or the Start Page. */
    var enabled by mutableStateOf(true)
        internal set

    /**
     * Where the bar is drawn, and where the engine keeps the page's fixed footers: [offsetPx] as
     * the finger moves it, easing there once the finger is lifted.
     */
    var drawnPx by mutableFloatStateOf(0f)
        internal set

    /** True while the page lies under the bar: it is out, or on its way. */
    val overlaid: Boolean get() = enabled && (offsetPx > 0f || drawnPx > 0f)

    /** How much of the bar shows, in pixels. */
    val shownPx: Float get() = (heightPx - drawnPx).coerceAtLeast(0f)

    fun show() {
        offsetPx = 0f
    }

    /** The finger moved [dy] pixels, up when negative, while the engine scrolls the page under it. */
    fun scrolled(dy: Float) {
        offsetPx = if (enabled) (offsetPx - dy).coerceIn(0f, heightPx.toFloat()) else 0f
    }

    /** The finger is lifted: the bar goes the rest of the way it was going. */
    fun settle() {
        dragging = false
        offsetPx = if (enabled && offsetPx > heightPx / 2f) heightPx.toFloat() else 0f
    }
}

/** The Bottom Bar's [DynamicBar], for the page under it; null in the Sidebar's layouts, where nothing slides. */
val LocalDynamicBar = staticCompositionLocalOf<DynamicBar?> { null }

/** True while [tab]'s page asks the person something: a page dialog, a site's ask, a sign-in, a file field, a download, a link's menu. */
internal val Tab.asks: Boolean
    get() = prompt != null || permissionAsk != null || fileChooser != null || storageAccess != null ||
        httpAuth != null || download != null || handoff != null || pressed != null

/** Whether TalkBack, or another screen reader that explores by touch, is on now. */
@Composable
internal fun rememberTalkBack(): Boolean {
    val accessibility = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    var on by remember { mutableStateOf(accessibility?.isTouchExplorationEnabled == true) }
    DisposableEffect(accessibility) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        accessibility?.addTouchExplorationStateChangeListener(listener)
        onDispose { accessibility?.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}
