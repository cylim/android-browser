package app.jrny.browser.media

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import app.jrny.browser.R

/**
 * Keeps the app running while a page's media is active, so its sound goes on with the screen
 * off or another app in front (SPEC, "Media playback"). It shows [MediaPlayback]'s notification,
 * and ends when the page's media does.
 */
class MediaPlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android ends the app if a service started this way doesn't show its notification, so
        // it shows one even when the media ended a moment ago, and then ends.
        val shown = MediaPlayback.notification(this)
        startForeground(MediaPlayback.NOTIFICATION_ID, shown ?: Notification.Builder(this, MediaPlayback.CHANNEL).setSmallIcon(R.drawable.ic_notification).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (shown == null) end() else running = this
        return START_NOT_STICKY
    }

    /** Shows what plays now. */
    internal fun show() {
        val shown = MediaPlayback.notification(this) ?: return end()
        getSystemService(NotificationManager::class.java).notify(MediaPlayback.NOTIFICATION_ID, shown)
    }

    /** The media ended: the notification goes, and the app may stop. */
    internal fun end() {
        running = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    internal companion object {
        /** The service while it shows the notification, or null. */
        var running: MediaPlaybackService? = null
            private set
    }
}
