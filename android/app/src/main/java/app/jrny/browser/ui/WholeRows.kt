package app.jrny.browser.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout

/**
 * A lazy list held to the most room it may take ends on its last whole row, not on half of the
 * next one: it takes only the height of the rows that fit, from the edge it starts at. The rows
 * beyond still scroll into view. A row taller than the room is shown cut, since nothing else fits.
 */
fun Modifier.endsOnWholeRow(state: LazyListState): Modifier = clipToBounds().layout { measurable, constraints ->
    val list = measurable.measure(constraints)
    // Measuring the list just laid its rows out; reading that isn't a reason to lay out again.
    val info = Snapshot.withoutReadObservation { state.layoutInfo }
    val whole = info.visibleItemsInfo
        .filter { it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }
        .maxOfOrNull { it.offset + it.size + info.beforeContentPadding }
    val height = (whole ?: list.height).coerceIn(constraints.minHeight, list.height)
    layout(list.width, height) {
        // A list that starts at the bottom keeps its bottom edge where it is.
        list.place(0, if (info.reverseLayout) height - list.height else 0)
    }
}
