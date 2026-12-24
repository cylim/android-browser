package app.jrny.browser.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.jrny.browser.JrnyApplication

/**
 * A site's notification was swiped away (SPEC, "Web notifications"): its page or service worker
 * hears it was closed. Not exported; only the notification's own delete intent reaches it, with
 * the random key that only this process knows.
 */
class SiteNotificationSwiped : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(SiteNotifications.EXTRA_KEY) ?: return
        (context.applicationContext as? JrnyApplication)?.services?.siteNotifications?.swiped(key)
    }
}
