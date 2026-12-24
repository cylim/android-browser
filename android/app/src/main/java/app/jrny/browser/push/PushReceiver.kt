package app.jrny.browser.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.jrny.browser.BrowserServices
import app.jrny.browser.JrnyApplication
import app.jrny.browser.engine.Engine
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * Takes what the UnifiedPush distributor sends (SPEC, "Push"): endpoints, failed and ended
 * registrations, and messages. It is exported, so any app can send it anything; [WebPush] checks
 * each. A message keeps the process awake only until the site's notification shows, or for 8
 * seconds at most ([BrowserServices.receivePush]), and Android lets the process go after that.
 */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? JrnyApplication ?: return
        if (!Engine.isMainProcess(app)) return
        // A hostile sender's extras can fail to unparcel.
        val token = runCatching { intent.getStringExtra(UnifiedPush.EXTRA_TOKEN) }.getOrNull() ?: return
        // Android names the sender from Android 14 on, when it chose to share its identity.
        val sender = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null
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
                        app.services.receivePush(token, message, id, sender)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
