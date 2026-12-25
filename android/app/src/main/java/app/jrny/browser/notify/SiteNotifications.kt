package app.jrny.browser.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.jrny.browser.MainActivity
import app.jrny.browser.R
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.site.SiteOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.mozilla.geckoview.WebNotification
import org.mozilla.geckoview.WebNotificationDelegate
import java.util.UUID

/**
 * Which Profile's page sent a notification, and from which site. The engine gives only the page's
 * origin, with its session context in it (`^geckoViewUserContextId=gvctx` and the context's id in
 * hex), and a Profile's context is `jrny-profile-<id>` (ADR 0004). Anything else, a Private Tab's
 * context or private browsing among them, names no Profile.
 */
data class NotificationSource(val profile: ProfileId, val site: SiteOrigin) {
    companion object {
        private val PROFILE_CONTEXT = Regex("jrny-profile-([0-9]{1,18})")

        fun of(origin: String?): NotificationSource? {
            if (origin == null) return null
            val site = SiteOrigin.of(origin.substringBefore('^')) ?: return null
            val attributes = origin.substringAfter('^', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            if (attributes["privateBrowsingId"].let { it != null && it != "0" }) return null
            val hex = attributes["geckoViewUserContextId"]?.removePrefix("gvctx")?.takeIf { it.length != attributes["geckoViewUserContextId"]?.length } ?: return null
            if (hex.isEmpty() || hex.length % 2 != 0 || hex.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
            val context = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray().toString(Charsets.UTF_8)
            val id = PROFILE_CONTEXT.matchEntire(context)?.groupValues?.get(1) ?: return null
            return NotificationSource(ProfileId(id), site)
        }
    }
}

/**
 * Shows sites' notifications as Android's (SPEC, "Web notifications"), from a page or from a
 * service worker woken by a push. Each says which Profile's site sent it, with the site's icon
 * and up to two of its buttons. A locked Profile's says only that a site has one, and none comes
 * from a Private Tab. On the lock screen each reads only "A site sent a notification". A tap, on
 * it or a button, opens the site's Tab in its Profile, or a new one at the page that sent it, and
 * tells the page it was clicked; swiping it away tells the page it was closed.
 *
 * The engine shows a site's notification only while the Profile allows the site; [allowed] checks
 * the Profile's Site settings again, so a notification from a site Okapi doesn't know as allowed
 * is dropped. What a notification points to stays in memory, under a random key its tap carries,
 * so another app can't make a tap of its own.
 */
class SiteNotifications(
    private val context: Context,
    private val scope: CoroutineScope,
    /** The live Profile with this id, or null when there is none. */
    private val profileOf: suspend (ProfileId) -> Profile?,
    /** Whether the Profile's Site settings allow the site's notifications. */
    private val allowed: suspend (ProfileId, SiteOrigin) -> Boolean,
) : WebNotificationDelegate {

    /** A notification on screen: the engine's, where it came from, and the page that sent it. */
    class Shown internal constructor(internal val notification: WebNotification, val source: NotificationSource, val page: String?) {
        /** The site's icon as it showed, kept for when its Profile's lock is turned off. */
        internal var icon: android.graphics.Bitmap? = null
    }

    /** Notifications on screen by the key their tap carries. */
    private val shown = mutableMapOf<String, Shown>()

    /** Where each notification came from, as it shows: a push waits for its own (SPEC, "Push"). */
    val posted = kotlinx.coroutines.flow.MutableSharedFlow<NotificationSource>(extraBufferCapacity = 16)

    override fun onShowNotification(notification: WebNotification) {
        if (notification.privateBrowsing) return
        val source = NotificationSource.of(notification.origin) ?: return
        scope.launch {
            val profile = profileOf(source.profile)
            if (profile == null || !allowed(source.profile, source.site)) return@launch notification.dismiss()
            // The same tag replaces the site's notification before it, as on the web.
            val key = shown.entries.firstOrNull { it.value.notification.tag == notification.tag && it.value.source == source }?.key
                ?: UUID.randomUUID().toString()
            shown[key] = Shown(notification, source, pageOf(notification.source, source.site))
            // No icon for a locked Profile's: it would say which site.
            val icon = if (profile.locked) null else SiteNotificationIcon.load(context, notification.imageUrl, source.site)
            val entry = shown[key]?.takeIf { it.notification === notification } ?: return@launch
            entry.icon = icon
            manager().notify(key, ID, build(key, notification, source, profile, icon))
            posted.tryEmit(source)
        }
    }

    override fun onCloseNotification(notification: WebNotification) {
        val key = shown.entries.firstOrNull { it.value.notification.tag == notification.tag }?.key ?: return
        shown.remove(key)
        manager().cancel(key, ID)
    }

    /**
     * The person tapped the notification [key], or its button [action]: it goes, the page hears
     * of it, and its Tab is to be shown. An action the notification doesn't have counts as a tap.
     */
    fun tap(key: String, action: String? = null): Shown? {
        val tapped = shown.remove(key) ?: return null
        manager().cancel(key, ID)
        // Before the page hears it: its worker may open a window while it handles the click.
        taps.removeAll { it.at < android.os.SystemClock.elapsedRealtime() - TAP_OPENS_MS }
        taps += Tap(tapped.source, android.os.SystemClock.elapsedRealtime())
        val button = action?.takeIf { name -> tapped.notification.actions.orEmpty().take(MAX_ACTIONS).any { it.name == name } }
        if (button != null) tapped.notification.click(button) else tapped.notification.click()
        return tapped
    }

    /** A tap on a notification, and when it came, for [windowFor]. */
    private class Tap(val source: NotificationSource, val at: Long)

    /** The taps of the last [TAP_OPENS_MS], oldest first. Main thread only. */
    private val taps = ArrayDeque<Tap>()

    /**
     * The Profile whose service worker asks for a window at [url] (`clients.openWindow()`), or
     * null to open none. The engine names only the address, not the worker or its Profile, and
     * lets a worker open one only while it handles a click on its notification. So the window is
     * the tapped notification's: one tapped in the last [TAP_OPENS_MS], of the address's own
     * site. If notifications of that site in two Profiles were tapped then, which one asks can't
     * be told, so none opens. Each tap opens one window at most.
     */
    fun windowFor(url: String): NotificationSource? {
        val site = SiteOrigin.of(url) ?: return null
        val now = android.os.SystemClock.elapsedRealtime()
        taps.removeAll { it.at < now - TAP_OPENS_MS }
        val ofSite = taps.filter { it.source.site == site }
        if (ofSite.isEmpty() || ofSite.map { it.source.profile }.distinct().size > 1) return null
        taps.remove(ofSite.last())
        return ofSite.last().source
    }

    /** The person swiped the notification [key] away: the page hears it was closed. */
    fun swiped(key: String) {
        shown.remove(key)?.notification?.dismiss()
    }

    /** Takes back [profile]'s notifications, or those of its [site] alone: the Profile is gone, or the site may no longer show them. */
    fun cancel(profile: ProfileId, site: SiteOrigin? = null) {
        shown.entries.filter { it.value.source.profile == profile && (site == null || it.value.source.site == site) }.forEach { (key, gone) ->
            shown.remove(key)
            manager().cancel(key, ID)
            gone.notification.dismiss()
        }
    }

    /**
     * [profile]'s lock was just turned on or off: its notifications on screen change quietly to
     * what its new ones show, only that a site has one while the lock is on.
     */
    fun relabel(profile: Profile) {
        // Only those still on screen: one the person cleared stays gone.
        val onScreen = manager().activeNotifications.filter { it.id == ID }.mapTo(mutableSetOf()) { it.tag }
        shown.filter { (key, it) -> it.source.profile == profile.id && key in onScreen }.forEach { (key, it) ->
            manager().notify(key, ID, build(key, it.notification, it.source, profile, it.icon.takeUnless { profile.locked }, quiet = true))
        }
    }

    /**
     * Takes back the notifications a process before this one left: their pages are gone, and a
     * tap would have nothing to open.
     */
    fun cancelLeftOver() {
        val manager = manager()
        manager.activeNotifications.filter { it.id == ID && it.tag !in shown }.forEach { manager.cancel(it.tag, ID) }
    }

    private fun build(key: String, notification: WebNotification, source: NotificationSource, profile: Profile, icon: android.graphics.Bitmap?, quiet: Boolean = false): android.app.Notification {
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.web_notification_public))
            .build()
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
            .setContentIntent(tapIntent(key, null))
            .setDeleteIntent(swipeIntent(key))
            .setSilent(quiet || notification.silent)
        if (profile.locked) {
            // Neither the site, nor what it says, nor whose it is.
            builder.setContentTitle(context.getString(R.string.web_notification_locked))
        } else {
            builder.setContentTitle(notification.title.orEmpty().take(MAX_TITLE).ifBlank { source.site.host })
                .setContentText(notification.text.orEmpty().take(MAX_TEXT))
                .setStyle(NotificationCompat.BigTextStyle().bigText(notification.text.orEmpty().take(MAX_TEXT)))
                .setSubText(context.getString(R.string.web_notification_from, source.site.host, profile.name))
                .setLargeIcon(icon)
            notification.actions.orEmpty().take(MAX_ACTIONS).forEachIndexed { index, action ->
                val title = action.title.orEmpty().take(MAX_ACTION_TITLE).ifBlank { return@forEachIndexed }
                builder.addAction(0, title, tapIntent(key, action.name, index + 1))
            }
        }
        return builder.build()
    }

    /**
     * The page that sent a notification, from the engine's [sent], or null for none: one of
     * another site, or a service worker's script, which the engine names in the page's place. A
     * tap on a service worker's notification shows the site's Tab, or its first page.
     */
    private fun pageOf(sent: String?, site: SiteOrigin): String? {
        if (sent == null || SiteOrigin.of(sent) != site) return null
        val path = runCatching { java.net.URI(sent).path.orEmpty() }.getOrDefault("")
        return sent.takeUnless { path.endsWith(".js", ignoreCase = true) || path.endsWith(".mjs", ignoreCase = true) }
    }

    /** Opens the app with [key], which only this process knows, and the button [action] tapped, if any. */
    private fun tapIntent(key: String, action: String?, button: Int = 0): PendingIntent = PendingIntent.getActivity(
        context,
        key.hashCode() * 4 + button,
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_TAP)
            .putExtra(EXTRA_KEY, key)
            .putExtra(EXTRA_ACTION, action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Tells [SiteNotificationSwiped], which no other app can reach, that [key] was swiped away. */
    private fun swipeIntent(key: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        key.hashCode(),
        Intent(context, SiteNotificationSwiped::class.java).putExtra(EXTRA_KEY, key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun manager(): NotificationManager = context.getSystemService(NotificationManager::class.java).apply {
        createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.web_notification_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    companion object {
        const val ACTION_TAP = "app.jrny.browser.action.WEB_NOTIFICATION"
        const val EXTRA_KEY = "key"
        const val EXTRA_ACTION = "action"
        private const val CHANNEL = "sites"

        /** Every site's notification has this id, and its own key as its tag. */
        private const val ID = 7
        private const val MAX_TITLE = 200
        private const val MAX_TEXT = 1_000

        /** The engine gives a page at most two buttons, as Firefox does. */
        private const val MAX_ACTIONS = 2
        private const val MAX_ACTION_TITLE = 40

        /** How long after a tap its service worker may open a window. The engine itself allows it only while the worker handles the click. */
        private const val TAP_OPENS_MS = 10_000L
    }
}

/**
 * The engine's own answer to a site's notifications, which a page reads without asking
 * (`Notification.permission`). Okapi's Site settings decide; this keeps the engine's store of
 * each Profile in step with them (SPEC, "Web notifications").
 */
object NotificationPermissions {
    private const val TYPE = org.mozilla.geckoview.GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION

    /**
     * Sets [site]'s answer in [profile]'s store: allowed, blocked, or null to ask again. Only an
     * answer the engine keeps changes: a site it has none for asks, and Site settings answer.
     */
    fun set(context: Context, profile: ProfileId, site: SiteOrigin, allowed: Boolean?) {
        val storage = app.jrny.browser.engine.Engine.runtime(context).storageController
        val contextId = app.jrny.browser.profile.WebProfile.of(profile).name
        storage.getPermissions("${site.text}/", contextId, false).accept({ kept ->
            kept.orEmpty().filter { it.permission == TYPE && SiteOrigin.of(it.uri) == site }.forEach { storage.setPermission(it, value(allowed)) }
        }, {})
    }

    /** Every site of [profile] asks again, as after "Reset all" or Clear browsing data. */
    fun resetAll(context: Context, profile: ProfileId) {
        val storage = app.jrny.browser.engine.Engine.runtime(context).storageController
        val contextId = app.jrny.browser.profile.WebProfile.of(profile).name
        storage.allPermissions.accept({ kept ->
            kept.orEmpty().filter { it.permission == TYPE && it.contextId == contextId }.forEach { storage.setPermission(it, value(null)) }
        }, {})
    }

    private fun value(allowed: Boolean?): Int = when (allowed) {
        true -> org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
        false -> org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
        null -> org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT
    }
}
