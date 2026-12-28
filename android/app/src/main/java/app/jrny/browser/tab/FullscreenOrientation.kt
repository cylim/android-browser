package app.jrny.browser.tab

import android.content.pm.ActivityInfo
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.OrientationController

/** What a page shows fullscreen, as its built-in extension sees it (`page.js`, measureVideo). */
sealed interface FullscreenContent {
    /** A video, with its width and height once it knows them. */
    data class Video(val size: Pair<Int, Int>?) : FullscreenContent

    /** A frame that fills the fullscreen element, whose video can't be seen from the page when it comes from another site. */
    data object Frame : FullscreenContent

    /** Anything else, as a game, a picture or the whole page. */
    data object Other : FullscreenContent

    /**
     * The orientation the screen turns to (SPEC, "Fullscreen video"): a wide video shows in
     * landscape and a tall one in portrait. A video whose size isn't known, and a frame, which
     * most often plays a video from another site, show in landscape. Anything else keeps the
     * orientation it has: null.
     */
    val orientation: Int?
        get() = when (this) {
            is Video -> if (size != null && size.second > size.first) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Frame -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Other -> null
        }

    companion object {
        /** Reads the extension's answer: [width, height], "video", "frame" or "other". Null for anything else. */
        fun parse(value: String?): FullscreenContent? {
            val text = value?.trim() ?: return null
            if (text.startsWith("[")) {
                val numbers = text.removePrefix("[").removeSuffix("]").split(",").map { it.trim().toIntOrNull() }
                val (width, height) = numbers.takeIf { it.size == 2 } ?: return null
                return if (width != null && height != null && width > 0 && height > 0) Video(width to height) else null
            }
            return when (text) {
                "video" -> Video(null)
                "frame" -> Frame
                "other" -> Other
                else -> null
            }
        }
    }
}

/**
 * A page's `screen.orientation.lock()` (SPEC, "Fullscreen video"). The engine allows a lock only
 * in fullscreen, and hands it here with the orientation in Android's terms. It goes to the
 * fullscreen window shown last, which holds it until fullscreen ends; with no fullscreen window
 * shown, the lock is refused. The engine says no Tab, so the lock can't reach any other window.
 */
object FullscreenOrientation : OrientationController.OrientationDelegate {
    /** The fullscreen windows shown, the last one on top. Each takes a lock, or null for none. */
    private val windows = mutableListOf<(Int?) -> Unit>()

    /** Registers a shown fullscreen window's handler, until [leave]. */
    fun enter(lock: (Int?) -> Unit) {
        windows += lock
    }

    /** Takes back [lock] when its fullscreen window goes, with whatever it held. */
    fun leave(lock: (Int?) -> Unit) {
        windows.remove(lock)
    }

    override fun onOrientationLock(aOrientation: Int): GeckoResult<AllowOrDeny> {
        val window = windows.lastOrNull() ?: return GeckoResult.deny()
        window(aOrientation)
        return GeckoResult.allow()
    }

    override fun onOrientationUnlock() {
        windows.lastOrNull()?.invoke(null)
    }
}
