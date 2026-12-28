package app.jrny.browser.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * A row of the Pinned section being held and dragged (SPEC, "Pinned Tabs"). The row follows the
 * finger over the list, and the list tells from [center] what it is over. Positions are those of
 * the list's own layout, top to bottom, in pixels.
 */
@Stable
class PinnedDragState(private val list: LazyListState) {

    /** The key of the row being held, or null. */
    var key: String? by mutableStateOf(null)
        private set

    /** True once the held row has left its place: from then on letting go drops it, not opens its menu. */
    var moved: Boolean by mutableStateOf(false)
        private set

    /** Where the held row's top was when it was picked up, and how far the finger has gone since. */
    private var start by mutableFloatStateOf(0f)
    private var dragged by mutableFloatStateOf(0f)

    /** Where the row [key] is laid out now: its top and bottom. Null while it is scrolled out of view. */
    fun bounds(key: String): ClosedFloatingPointRange<Float>? =
        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let { it.offset.toFloat()..(it.offset + it.size).toFloat() }

    /** The middle of the held row, where the finger has taken it. */
    fun center(): Float? = key?.let(::bounds)?.let { start + dragged + (it.endInclusive - it.start) / 2 }

    /**
     * How far to draw the row [key] from where the list has laid it out: for the held row, as far
     * as the finger has taken it. The list moves the row's place while it is dragged, so this is
     * taken from the place it has now.
     */
    fun translationOf(key: String): Float = if (key != this.key) 0f else bounds(key)?.let { start + dragged - it.start } ?: 0f

    fun begin(key: String) {
        this.key = key
        start = bounds(key)?.start ?: 0f
        dragged = 0f
        moved = false
    }

    /** The finger moved [by]. Returns whether the row has left its place, [slop] being what a still finger wanders. */
    fun drag(by: Float, slop: Float): Boolean {
        dragged += by
        if (abs(dragged) > slop) moved = true
        return moved
    }

    /**
     * Scrolls the list one frame's step while the held row, moved from its place, is within
     * [zone] of the list's top or bottom edge or past it: the closer to the edge, the faster, up
     * to a quarter of [zone] a frame. Returns whether the list moved, so the rows it brought under
     * the held one can change places with it.
     */
    suspend fun scrollNearEdge(zone: Float): Boolean {
        val center = center()?.takeIf { moved } ?: return false
        val layout = list.layoutInfo
        val depth = when {
            center < layout.viewportStartOffset + zone -> center - (layout.viewportStartOffset + zone)
            center > layout.viewportEndOffset - zone -> center - (layout.viewportEndOffset - zone)
            else -> return false
        }
        return list.scrollBy((depth / zone).coerceIn(-1f, 1f) * zone / 4) != 0f
    }

    fun end() {
        key = null
        moved = false
        dragged = 0f
    }
}

/**
 * Makes the row [key] one that can be held and dragged with [state]. Held and let go without
 * moving, it calls [onHeld], which opens its menu. Dragged, it follows the finger above the other
 * rows, [onDrag] runs for every move, and [onDrop] when it is let go. Held near the list's top
 * or bottom edge, the list scrolls under it, and [onDrag] runs for every step, so a row can be
 * taken past what is in view in one gesture. A row drawn [with] other keys moves along with any
 * of them: a Folder's rows with their Folder and with each Folder that one is in.
 *
 * The gesture outlives the composition it started in, so it calls the handlers of the latest one:
 * a drop judges where the row lands by the list as it is now, not as it was at the first touch.
 */
fun Modifier.pinnedDrag(
    state: PinnedDragState,
    key: String,
    slop: Float,
    onHeld: () -> Unit,
    onDrag: () -> Unit,
    onDrop: () -> Unit,
    with: List<String> = emptyList(),
): Modifier = composed {
    val held by rememberUpdatedState(onHeld)
    val dragged by rememberUpdatedState(onDrag)
    val dropped by rememberUpdatedState(onDrop)
    dragGesture(state, key, slop, { held() }, { dragged() }, { dropped() }, with)
}

private fun Modifier.dragGesture(
    state: PinnedDragState,
    key: String,
    slop: Float,
    onHeld: () -> Unit,
    onDrag: () -> Unit,
    onDrop: () -> Unit,
    with: List<String>,
): Modifier = this
    .zIndex(if (state.key == key || state.key in with) 1f else 0f)
    .graphicsLayer { translationY = state.translationOf(key) + with.sumOf { state.translationOf(it).toDouble() }.toFloat() }
    .pointerInput(key) {
        val zone = AUTOSCROLL_ZONE.toPx()
        coroutineScope {
            awaitEachGesture {
                // Watched before the row's own click handling sees anything, and left alone until the
                // row has been held long enough: a tap stays a tap, and a swipe scrolls the list.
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

                // Held. From here on the gesture is the drag's alone: the row's click handling and
                // the list's scrolling see nothing more of it.
                state.begin(key)
                // Scrolls while the held row stays at an edge, and stops at the list's end.
                var scroller: Job? = null
                var lifted = true
                while (lifted) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed) {
                        change?.consume()
                        lifted = false
                    } else {
                        val by = change.positionChange().y
                        change.consume()
                        if (state.drag(by, slop)) onDrag()
                        if (scroller?.isActive != true) {
                            scroller = launch {
                                while (state.scrollNearEdge(zone)) {
                                    onDrag()
                                    withFrameNanos {}
                                }
                            }
                        }
                    }
                }
                scroller?.cancel()
                val dropped = state.moved
                if (dropped) onDrop()
                state.end()
                if (!dropped) onHeld()
            }
        }
    }

/** How near the list's edge a held row must come for the list to scroll under it. */
private val AUTOSCROLL_ZONE = 48.dp
