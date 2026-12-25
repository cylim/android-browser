package app.jrny.browser.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.jrny.browser.MainActivity
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import app.jrny.browser.R
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import java.util.UUID

/** A device a page records with (SPEC, "Camera and microphone"). */
enum class RecordingDevice { Camera, Microphone }

/**
 * The notification for each Tab whose page uses the camera or the microphone (SPEC, "Camera and
 * microphone"). It says which device, and names the site and the Profile, except for a Private
 * Tab's or a locked Profile's page, through [MediaPlayback.named] as the media notification does.
 * A tap shows the Tab, and "Stop" ends the recording ([Tab.stopRecording]).
 *
 * Each notification carries a random key that only this process knows, so another app can't show
 * or stop a Tab. Use it on the main thread.
 */
object Recording {
    /** The Profile with this id, as the app knows it now. The app sets it. */
    var profileOf: (ProfileId) -> Profile? = { null }

    /** The key of each recording Tab's notification. */
    private val keys = mutableMapOf<Tab, String>()

    /** What each recording Tab records with, for the Tab list. */
    val active: SnapshotStateMap<Tab, Set<RecordingDevice>> = mutableStateMapOf()

    /** The recording Tab with [key], or null for a key this process didn't make or a Tab that stopped. */
    fun tabFor(key: String): Tab? = keys.entries.firstOrNull { it.value == key }?.key

    /** [tab]'s page started or stopped using a device, or the Tab closed. */
    fun changed(context: Context, tab: Tab) {
        val app = context.applicationContext
        val manager = manager(app)
        if (tab.recording.isEmpty()) {
            active -= tab
            keys.remove(tab)?.let { manager.cancel(it, ID) }
            return
        }
        active[tab] = tab.recording
        val key = keys.getOrPut(tab) { UUID.randomUUID().toString() }
        manager.notify(key, ID, notification(app, tab, key))
    }

    /** What may be named has changed, as a lock was turned on or off or a Profile renamed: every notification says it again. */
    fun relabel(context: Context) = keys.keys.toList().forEach { changed(context, it) }

    /**
     * Takes back the notifications a process before this one left, as it ended without closing
     * its Tabs: no page records any more, and they could still name a site and a Profile that has
     * a lock since.
     */
    fun cancelLeftOver(context: Context) {
        val manager = manager(context.applicationContext)
        manager.activeNotifications.filter { it.id == ID && it.tag !in keys.values }.forEach { manager.cancel(it.tag, ID) }
    }

    /** "Stop" on [key]'s notification. */
    fun stop(key: String) = tabFor(key)?.stopRecording()

    internal fun notification(context: Context, tab: Tab, key: String): Notification {
        val what = context.getString(
            when {
                tab.recording.size > 1 -> R.string.recording_both
                RecordingDevice.Camera in tab.recording -> R.string.recording_camera
                else -> R.string.recording_microphone
            },
        )
        val profile = WebProfile.idOf(tab.profile)?.let(profileOf)
        val where = when {
            tab.profile.isPrivate -> context.getString(R.string.recording_private)
            // Behind a lock, or a Profile it can't name: no site, page or Profile.
            profile == null || profile.locked || tab in MediaPlayback.hidden -> context.getString(R.string.recording_locked)
            else -> context.getString(R.string.web_notification_from, tab.displayHost, profile.name)
        }
        // The lock screen says only which device is on.
        val public = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(what).build()
        val code = key.hashCode()
        val open = PendingIntent.getActivity(
            context,
            code,
            Intent(context, MainActivity::class.java).setAction(ACTION_SHOW).putExtra(EXTRA_KEY, key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getBroadcast(
            context,
            code,
            Intent(context, RecordingStop::class.java).putExtra(EXTRA_KEY, key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(what)
            .setContentText(where)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.recording_stop), stop).build())
            .build()
    }

    private fun manager(context: Context): NotificationManager = context.getSystemService(NotificationManager::class.java).apply {
        createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW))
    }

    const val ACTION_SHOW = "app.jrny.browser.action.SHOW_RECORDING"
    const val EXTRA_KEY = "key"
    internal const val ID = 3
    internal const val CHANNEL = "recording"
}

/** "Stop" on a recording notification. Not exported; only the notification's own intent reaches it. */
class RecordingStop : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(Recording.EXTRA_KEY)?.let(Recording::stop)
    }
}
