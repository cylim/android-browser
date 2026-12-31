package app.jrny.browser.media

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.MediaSession

/**
 * What a Tab's page plays, while the engine's media session for it is active (SPEC, "Media
 * playback"), or what Listen reads (SPEC, "Listen"): its play state, what the page says it plays,
 * and where it is. [controls] plays, pauses and seeks it. Use it on the main thread.
 */
class PageMedia(val controls: MediaControls) {
    /** True while the page plays; false once it pauses or stops. */
    var playing by mutableStateOf(false)
        internal set

    /** What the page names its media: title, artist and album (the Media Session API), or null. */
    var metadata: MediaSession.Metadata? = null
        internal set

    /** What [controls] can do, as [MediaSession.Feature] flags, or none before the engine says. */
    var features: Long = MediaSession.Feature.NONE
        internal set

    /** Where the media is and how long it lasts, in seconds, as the engine last said, or null. */
    var position: MediaSession.PositionState? = null
        internal set(value) {
            field = value
            positionAt = SystemClock.elapsedRealtime()
        }

    /** When [position] arrived, on the clock of [SystemClock.elapsedRealtime]. */
    var positionAt: Long = 0
        private set
}
