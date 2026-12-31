package app.jrny.browser.media

import android.media.AudioManager
import org.mozilla.geckoview.MediaSession

/**
 * What the media notification's, the lock screen's and a headset's buttons reach (SPEC, "Media
 * playback"): a page's own media in the engine, or Listen reading an article aloud (SPEC, "Listen").
 * Use it on the main thread.
 */
interface MediaControls {
    fun play()

    fun pause()

    fun stop()

    fun seekTo(seconds: Double) {}

    fun nextTrack() {}

    fun previousTrack() {}

    fun seekForward() {}

    fun seekBackward() {}

    /** Android's audio focus changed: [AudioManager.AUDIOFOCUS_GAIN], a loss for good, or a loss for a while. */
    fun focusChanged(change: Int)
}

/** A page's media session in the engine. Two are equal for the same session, so a Tab knows its own. */
data class EngineMedia(val session: MediaSession) : MediaControls {
    override fun play() = session.play()

    override fun pause() = session.pause()

    override fun stop() = session.stop()

    override fun seekTo(seconds: Double) = session.seekTo(seconds, false)

    override fun nextTrack() = session.nextTrack()

    override fun previousTrack() = session.previousTrack()

    override fun seekForward() = session.seekForward()

    override fun seekBackward() = session.seekBackward()

    override fun focusChanged(change: Int) = session.notifySystemAudioFocusChange(
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> MediaSession.SYSTEM_AUDIO_FOCUS_GAIN
            AudioManager.AUDIOFOCUS_LOSS -> MediaSession.SYSTEM_AUDIO_FOCUS_PERMANENT_LOSS
            else -> MediaSession.SYSTEM_AUDIO_FOCUS_TRANSIENT_LOSS
        },
    )
}
