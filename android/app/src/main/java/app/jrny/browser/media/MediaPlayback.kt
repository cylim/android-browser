package app.jrny.browser.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import app.jrny.browser.R
import app.jrny.browser.tab.Tab
import org.mozilla.geckoview.MediaSession.Feature

/**
 * The media notification and the lock screen's controls, for the Tab whose page last started
 * playing (SPEC, "Media playback"). Android's own media session carries what plays and its
 * controls, which reach the page through the engine's [PageMedia.controls]. While the page plays,
 * [MediaPlaybackService] keeps the app running in the background, so the sound goes on.
 *
 * A Private Tab's page is never named: its notification says only that a Private Tab plays. A
 * locked Profile's page isn't either, as the lock screen shows the controls (SPEC, "Locks").
 *
 * Use it on the main thread.
 */
object MediaPlayback {
    /** The Tab the controls belong to, or null when no page plays. */
    var tab: Tab? = null
        private set

    /** Android's media session for [tab], which the lock screen and other apps read. */
    internal var session: MediaSession? = null
        private set

    private var focus: AudioFocusRequest? = null

    /** [tab]'s media changed: it started, played, paused, said what it plays, or ended. */
    fun changed(context: Context, tab: Tab) {
        val media = tab.media
        when {
            // A page that starts playing takes the controls.
            media?.playing == true -> this.tab = tab
            this.tab !== tab -> return
            media == null -> this.tab = null
        }
        publish(context.applicationContext)
    }

    private fun publish(app: Context) {
        val tab = tab
        val media = tab?.media
        if (tab == null || media == null) {
            session?.release()
            session = null
            focus?.let { app.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
            focus = null
            MediaPlaybackService.running?.end()
            return
        }
        val shown = session ?: MediaSession(app, "Okapi").also {
            it.setCallback(Controls)
            session = it
        }
        shown.setMetadata(metadata(app, tab, media))
        shown.setPlaybackState(state(media))
        shown.isActive = true
        if (media.playing) holdFocus(app)
        val running = MediaPlaybackService.running
        when {
            running != null -> running.show()
            media.playing -> try {
                // Allowed while the window is on screen, where the person pressed play.
                app.startForegroundService(Intent(app, MediaPlaybackService::class.java))
            } catch (_: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException on Android 12 and later, a subclass.
                // A page that starts playing by itself while the app is in the background gets
                // the lock screen's controls only, until the person opens the app again.
            }
        }
    }

    /** The notification for what plays now, or null when nothing does. */
    internal fun notification(context: Context): Notification? {
        val app = context.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.media_channel), NotificationManager.IMPORTANCE_LOW))
        val tab = tab ?: return null
        val token = session?.sessionToken ?: return null
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
        val title = title(app, tab)
        return Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title.first)
            .setContentText(title.second)
            .setContentIntent(open?.let { PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_IMMUTABLE) })
            .setStyle(Notification.MediaStyle().setMediaSession(token))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(tab.media?.playing == true)
            .build()
    }

    /** Whether [tab] belongs to a Profile with a lock on. The app sets it. */
    var locked: (Tab) -> Boolean = { false }

    /**
     * Whether the notification and the lock screen may name [tab]'s page: not a Private Tab's,
     * nor a locked Profile's. Everything they show about the page goes through here.
     */
    internal fun named(tab: Tab): Boolean = !tab.profile.isPrivate && !locked(tab) && tab !in hidden

    /** Pages outside the browser window whose Profile has its lock on: a Custom Tab's or a web app's (SPEC, "Locks"). */
    val hidden: MutableSet<Tab> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    /** The title and the line under it: what the page names, else its title and site. A page that isn't [named] gets neither. */
    private fun title(context: Context, tab: Tab): Pair<String, String?> {
        if (!named(tab)) return context.getString(if (tab.profile.isPrivate) R.string.media_private_tab else R.string.media_unnamed) to null
        val named = tab.media?.metadata
        val title = named?.title?.takeIf { it.isNotBlank() } ?: tab.pageTitle ?: tab.displayHost
        val artist = named?.artist?.takeIf { it.isNotBlank() } ?: tab.displayHost
        return title to artist
    }

    private fun metadata(context: Context, tab: Tab, media: PageMedia): MediaMetadata {
        val (title, artist) = title(context, tab)
        return MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .apply {
                if (artist != null) putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                if (named(tab)) media.metadata?.album?.takeIf { it.isNotBlank() }?.let { putString(MediaMetadata.METADATA_KEY_ALBUM, it) }
                media.position?.duration?.takeIf { it.isFinite() && it > 0 }?.let { putLong(MediaMetadata.METADATA_KEY_DURATION, (it * 1000).toLong()) }
            }
            .build()
    }

    private fun state(media: PageMedia): PlaybackState {
        // Before the engine says what the page offers, it can play and pause.
        val features = media.features.takeIf { it != Feature.NONE } ?: (Feature.PLAY or Feature.PAUSE)
        var actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP
        if (features and Feature.SEEK_TO != 0L) actions = actions or PlaybackState.ACTION_SEEK_TO
        if (features and Feature.NEXT_TRACK != 0L) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (features and Feature.PREVIOUS_TRACK != 0L) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (features and Feature.SEEK_FORWARD != 0L) actions = actions or PlaybackState.ACTION_FAST_FORWARD
        if (features and Feature.SEEK_BACKWARD != 0L) actions = actions or PlaybackState.ACTION_REWIND
        val position = media.position
        val at = (position?.position ?: 0.0).takeIf { it.isFinite() } ?: 0.0
        val rate = if (media.playing) position?.playbackRate?.toFloat() ?: 1f else 0f
        return PlaybackState.Builder()
            .setActions(actions)
            .setState(if (media.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (at * 1000).toLong(), rate, media.positionAt)
            .build()
    }

    /**
     * Asks Android for the sound, so other apps pause, and passes on when another app takes it:
     * a call pauses the page, which plays on after it.
     */
    private fun holdFocus(app: Context) {
        if (focus != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                val controls = tab?.media?.controls ?: return@setOnAudioFocusChangeListener
                controls.notifySystemAudioFocusChange(
                    when (change) {
                        AudioManager.AUDIOFOCUS_GAIN -> org.mozilla.geckoview.MediaSession.SYSTEM_AUDIO_FOCUS_GAIN
                        AudioManager.AUDIOFOCUS_LOSS -> org.mozilla.geckoview.MediaSession.SYSTEM_AUDIO_FOCUS_PERMANENT_LOSS
                        else -> org.mozilla.geckoview.MediaSession.SYSTEM_AUDIO_FOCUS_TRANSIENT_LOSS
                    },
                )
                // Gone for good: a later play asks again.
                if (change == AudioManager.AUDIOFOCUS_LOSS) focus = null
            }
            .build()
        app.getSystemService(AudioManager::class.java).requestAudioFocus(request)
        focus = request
    }

    /** The notification's, the lock screen's and a headset's buttons, passed to the page. */
    private object Controls : MediaSession.Callback() {
        private val page get() = tab?.media?.controls

        override fun onPlay() {
            page?.play()
        }

        override fun onPause() {
            page?.pause()
        }

        override fun onStop() {
            page?.stop()
        }

        override fun onSeekTo(pos: Long) {
            page?.seekTo(pos / 1000.0, false)
        }

        override fun onSkipToNext() {
            page?.nextTrack()
        }

        override fun onSkipToPrevious() {
            page?.previousTrack()
        }

        override fun onFastForward() {
            page?.seekForward()
        }

        override fun onRewind() {
            page?.seekBackward()
        }
    }

    internal const val CHANNEL = "media"
    internal const val NOTIFICATION_ID = 1
}
