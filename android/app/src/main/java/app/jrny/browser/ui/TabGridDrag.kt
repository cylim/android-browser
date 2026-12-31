package app.jrny.browser.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * A card of the Tab Overview's grid being held and dragged (SPEC, "Bottom Bar"). The card follows
 * the finger across the grid, and the grid tells from [center] which card it is over. Positions
 * are those of the grid's own layout, in pixels.
 */
@Stable
class GridDragState(private val grid: LazyGridState) {

    /** The key of the card being held, or null. */
    var key: String? by mutableStateOf(null)
        private set

    /** True once the held card has left its place: from then on letting go drops it, not opens its menu. */
    var moved: Boolean by mutableStateOf(false)
        private set

    /** Where the held card's top left corner was when it was picked up, and how far the finger has gone since. */
    private var start by mutableStateOf(Offset.Zero)
    private var dragged by mutableStateOf(Offset.Zero)

    /** Where the card [key] is laid out now. Null while it is scrolled out of view. */
    fun bounds(key: String): Rect? =
        grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let { Rect(it.offset.toOffset(), it.size.toSize()) }

    /** The middle of the held card, where the finger has taken it. */
    fun center(): Offset? = key?.let(::bounds)?.let { start + dragged + Offset(it.width / 2, it.height / 2) }

    /** The key of the card laid out under [point], if any. */
    fun keyAt(point: Offset): String? =
        grid.layoutInfo.visibleItemsInfo.firstOrNull { Rect(it.offset.toOffset(), it.size.toSize()).contains(point) }?.key as? String

    /** How far to draw the card [key] from where the grid has laid it out: for the held card, as far as the finger has taken it. */
    fun translationOf(key: String): Offset = if (key != this.key) Offset.Zero else bounds(key)?.let { start + dragged - it.topLeft } ?: Offset.Zero

    fun begin(key: String) {
        this.key = key
        start = bounds(key)?.topLeft ?: Offset.Zero
        dragged = Offset.Zero
        moved = false
    }

    /** The finger moved [by]. Returns whether the card has left its place, [slop] being what a still finger wanders. */
    fun drag(by: Offset, slop: Float): Boolean {
        dragged += by
        if (dragged.getDistance() > slop) moved = true
        return moved
    }

    /** Scrolls the grid one frame's step while the held card is within [zone] of its top or bottom edge. Returns whether it moved. */
    suspend fun scrollNearEdge(zone: Float): Boolean {
        val center = center()?.takeIf { moved } ?: return false
        val layout = grid.layoutInfo
        val depth = when {
            center.y < layout.viewportStartOffset + zone -> center.y - (layout.viewportStartOffset + zone)
            center.y > layout.viewportEndOffset - zone -> center.y - (layout.viewportEndOffset - zone)
            else -> return false
        }
        return grid.scrollBy((depth / zone).coerceIn(-1f, 1f) * zone / 4) != 0f
    }

    fun end() {
        key = null
        moved = false
        dragged = Offset.Zero
    }
}

/**
 * Makes the card [key] one that can be held and dragged with [state], as [pinnedDrag] does for a
 * row of the list: held and let go without moving, it calls [onHeld], which opens its menu;
 * dragged, it follows the finger above the other cards, [onDrag] runs for every move, and [onDrop]
 * when it is let go. Near the grid's top or bottom edge the grid scrolls under it.
 */
fun Modifier.gridDrag(state: GridDragState, key: String, slop: Float, onHeld: () -> Unit, onDrag: () -> Unit, onDrop: () -> Unit): Modifier = composed {
    val held by rememberUpdatedState(onHeld)
    val dragged by rememberUpdatedState(onDrag)
    val dropped by rememberUpdatedState(onDrop)
    this
        .zIndex(if (state.key == key) 1f else 0f)
        .graphicsLayer {
            val by = state.translationOf(key)
            translationX = by.x
            translationY = by.y
        }
        .pointerInput(key) {
            val zone = GRID_AUTOSCROLL_ZONE.toPx()
            coroutineScope {
                awaitEachGesture {
                    // Left alone until the card has been held long enough: a tap stays a tap, and a swipe scrolls or closes.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var wandered = Offset.Zero
                    val letGoOrMoved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                            if (!change.pressed) return@withTimeoutOrNull true
                            wandered += change.positionChange()
                            if (wandered.getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
                        }
                        @Suppress("UNREACHABLE_CODE")
                        true
                    }
                    if (letGoOrMoved != null) return@awaitEachGesture

                    // Held. From here on the gesture is the drag's alone.
                    state.begin(key)
                    var scroller: Job? = null
                    var holding = true
                    while (holding) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            change?.consume()
                            holding = false
                        } else {
                            val by = change.positionChange()
                            change.consume()
                            if (state.drag(by, slop)) dragged()
                            if (scroller?.isActive != true) {
                                scroller = launch {
                                    while (state.scrollNearEdge(zone)) {
                                        dragged()
                                        withFrameNanos {}
                                    }
                                }
                            }
                        }
                    }
                    scroller?.cancel()
                    val wasDropped = state.moved
                    if (wasDropped) dropped()
                    state.end()
                    if (!wasDropped) held()
                }
            }
        }
}

/** How near the grid's edge a held card must come for the grid to scroll under it. */
private val GRID_AUTOSCROLL_ZONE = 48.dp
