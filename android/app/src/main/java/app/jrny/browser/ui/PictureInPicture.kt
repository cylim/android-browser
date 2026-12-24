package app.jrny.browser.ui

import android.app.PictureInPictureParams
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import app.jrny.browser.tab.Tab

/**
 * While [tab]'s fullscreen video plays, leaving the app shrinks the window to a floating one that
 * shows the video, shaped like it ([size], its width and height, when known). Android floats it
 * by itself on a swipe home; Home and Recents, which only hint that the person leaves, float it
 * here. Closing the floating window pauses the video (SPEC, "Fullscreen video"). True while the
 * window floats.
 */
@Composable
fun floatsWhilePlaying(tab: Tab, size: Pair<Int, Int>?): Boolean {
    val activity = LocalActivity.current as? ComponentActivity ?: return false
    var floating by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    val playing = tab.media?.playing == true
    val params = remember(playing, size) {
        val (width, height) = size ?: (16 to 9)
        // Android takes shapes from 1:2.39 to 2.39:1.
        val ratio = Rational(width, height).coerceIn(Rational(100, 239), Rational(239, 100))
        PictureInPictureParams.Builder().setAutoEnterEnabled(playing).setAspectRatio(ratio).setSeamlessResizeEnabled(true).build()
    }
    val current by rememberUpdatedState(params)
    // PictureInPictureParams.isAutoEnterEnabled reads it back only on Android 13 and later.
    val enters by rememberUpdatedState(playing)
    DisposableEffect(activity, tab) {
        val changed = Consumer<PictureInPictureModeChangedInfo> { info ->
            floating = info.isInPictureInPictureMode
            // Closed rather than opened again: the window is stopped.
            if (!info.isInPictureInPictureMode && !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) tab.media?.controls?.pause()
        }
        val leaving = Runnable {
            if (enters) runCatching { activity.enterPictureInPictureMode(current) }
        }
        activity.addOnPictureInPictureModeChangedListener(changed)
        activity.addOnUserLeaveHintListener(leaving)
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(changed)
            activity.removeOnUserLeaveHintListener(leaving)
            float(activity, PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
        }
    }
    LaunchedEffect(activity, params) { float(activity, params) }
    return floating
}

/** Only a window that may float takes these: not one in a test, or on a device without picture-in-picture. */
private fun float(activity: ComponentActivity, params: PictureInPictureParams) {
    try {
        activity.setPictureInPictureParams(params)
    } catch (_: IllegalStateException) {
    } catch (_: UnsupportedOperationException) {
    }
}
