package app.jrny.browser.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** How a bar lays out its message: with the action [stacked] under it or beside it, in [style]. */
internal data class PromptFit(val stacked: Boolean, val style: TextStyle)

/**
 * How a bar at most [maxWidth] pixels wide lays out [text] and its [action]. The action goes under
 * the message when, beside the action and the close button, the message would need more than two
 * lines or would have to break inside a word. The message is hyphenated only when a word of it
 * doesn't fit its line even so: the engine would also hyphenate a word that fits whole on the
 * next line. Measured in the bar's own fonts, so it holds in every language and at every text size.
 */
@Composable
internal fun promptFit(text: String, action: String?, maxWidth: Int): PromptFit {
    val measurer = rememberTextMeasurer()
    val message = MaterialTheme.typography.bodyMedium
    val label = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(text, action, maxWidth, message, label, density, direction) {
        with(density) {
            val whole = message.copy(hyphens = Hyphens.None)
            val longestWord = measurer.measure(text, whole, density = density, layoutDirection = direction).multiParagraph.intrinsics.minIntrinsicWidth
            fun fitting(room: Int) = whole.copy(hyphens = if (longestWord > room) Hyphens.Auto else Hyphens.None)
            val stackedRoom = maxWidth - (BAR_PADDING + STACKED_END).roundToPx()
            if (action == null) {
                // A message too long for two lines beside the close button gets the bar's width over it.
                val beside = maxWidth - (BAR_PADDING + CLOSE).roundToPx()
                val lines = measurer.measure(text, fitting(beside), constraints = Constraints(maxWidth = maxOf(beside, 1)), density = density, layoutDirection = direction).lineCount
                return@remember if (lines > 2) PromptFit(stacked = true, fitting(stackedRoom)) else PromptFit(stacked = false, fitting(beside))
            }
            val button = maxOf(
                measurer.measure(action, label, maxLines = 1, density = density, layoutDirection = direction).size.width + BUTTON_PADDING.roundToPx(),
                ButtonDefaults.MinWidth.roundToPx(),
            )
            // A little to spare, for how the row rounds its children's widths.
            val room = maxWidth - (BAR_PADDING + ACTION_GAP + CLOSE + SPARE).roundToPx() - button
            if (room <= 0 || longestWord > room) return@remember PromptFit(stacked = true, fitting(stackedRoom))
            val laid = measurer.measure(text, whole, constraints = Constraints(maxWidth = room), density = density, layoutDirection = direction)
            if (laid.lineCount > 2) PromptFit(stacked = true, fitting(stackedRoom)) else PromptFit(stacked = false, whole)
        }
    }
}

/**
 * The bar's padding at its start and end, the gap before its action, its close button, a text
 * button's own padding, and the stacked message's room left at its end.
 */
private val BAR_PADDING = 16.dp + 4.dp
private val ACTION_GAP = 8.dp
private val CLOSE = 48.dp
private val BUTTON_PADDING = 12.dp + 12.dp
private val STACKED_END = 12.dp
private val SPARE = 4.dp
