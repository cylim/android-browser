package app.jrny.browser.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

/**
 * Back for something that covers the page, such as a panel or the Tab Overview, with Android's
 * predictive back (SPEC, "Layout"): while the person swipes, the returned progress goes from 0
 * to 1, and [backPreview] shrinks the view by it. Let go, [onBack] runs; given up, the view
 * grows back.
 */
@Composable
fun rememberPredictiveBack(enabled: Boolean, onBack: () -> Unit): FloatState {
    val progress = remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect { progress.floatValue = it.progress }
            progress.floatValue = 0f
            onBack()
        } catch (cancelled: CancellationException) {
            progress.floatValue = 0f
            throw cancelled
        }
    }
    return progress
}

/** Shrinks to 90% and rounds the corners as [progress] goes to 1, as Android's own views do. */
fun Modifier.backPreview(progress: FloatState): Modifier = graphicsLayer {
    val p = progress.floatValue
    val scale = 1f - BACK_SHRINK * p
    scaleX = scale
    scaleY = scale
    shape = RoundedCornerShape(BACK_CORNER * p)
    clip = p > 0f
}

private const val BACK_SHRINK = 0.1f
private val BACK_CORNER = 32.dp
