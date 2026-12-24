package app.jrny.browser.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.jrny.browser.JrnyApplication
import app.jrny.browser.engine.Engine
import app.jrny.browser.notify.NotificationSource
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Takes what the UnifiedPush distributor sends (SPEC, "Push"): endpoints, failed and ended
 * registrations, and messages. It is exported, so any app can send it anything; [WebPush] checks
 * each. A message keeps the process awake only until the site's notification shows, or for
 * [WAKE_MS] at most, and Android lets the process go after that as before.
 */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? JrnyApplication ?: return
        if (!Engine.isMainProcess(app)) return
        // A hostile sender's extras can fail to unparcel.
        val token = runCatching { intent.getStringExtra(UnifiedPush.EXTRA_TOKEN) }.getOrNull() ?: return
        val sender = sentFromPackage
        val push = app.services.webPush
        when (intent.action) {
            UnifiedPush.NEW_ENDPOINT -> runCatching { intent.getStringExtra(UnifiedPush.EXTRA_ENDPOINT) }.getOrNull()?.let { push.newEndpoint(token, it, sender) }
            UnifiedPush.REGISTRATION_FAILED -> push.registrationFailed(token, sender)
            UnifiedPush.UNREGISTERED -> push.unregistered(token, sender)
            UnifiedPush.MESSAGE -> {
                val message = runCatching { intent.getByteArrayExtra(UnifiedPush.EXTRA_MESSAGE) }.getOrNull() ?: return
                val id = runCatching { intent.getStringExtra(UnifiedPush.EXTRA_ID) }.getOrNull()
                val pending = goAsync()
                MainScope().launch {
                    try {
                        val notifications = app.services.siteNotifications
                        val shown = MutableStateFlow(emptySet<NotificationSource>())
                        val watch = launch(start = CoroutineStart.UNDISPATCHED) { notifications.posted.collect { from -> shown.update { it + from } } }
                        val source = push.message(token, message, id, sender)
                        if (source != null) withTimeoutOrNull(WAKE_MS) { shown.first { source in it } }
                        watch.cancel()
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private companion object {
        /** Within Android's 10 seconds for a receiver. */
        const val WAKE_MS = 8_000L
    }
}
