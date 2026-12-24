package app.jrny.browser.push

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.Base64

/** A UnifiedPush distributor app on the device: its package and the name it shows. */
data class Distributor(val packageName: String, val label: String)

/**
 * Okapi's side of UnifiedPush for Android, version AND_3 (https://unifiedpush.org/developers/spec/android/):
 * the broadcasts it sends a distributor app, and the names of those it takes. Okapi needs no
 * library or key for it (ADR 0013). Each broadcast goes to the chosen distributor's package
 * only, with Okapi's identity shared, so the distributor knows which app registers.
 */
object UnifiedPush {
    const val REGISTER = "org.unifiedpush.android.distributor.REGISTER"
    const val UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
    const val MESSAGE_ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK"

    const val NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
    const val REGISTRATION_FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
    const val UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
    const val MESSAGE = "org.unifiedpush.android.connector.MESSAGE"

    const val EXTRA_TOKEN = "token"
    const val EXTRA_ENDPOINT = "endpoint"
    const val EXTRA_MESSAGE = "bytesMessage"
    const val EXTRA_ID = "id"
    private const val EXTRA_VAPID = "vapid"
    private const val EXTRA_DESCRIPTION = "message"

    /** The longest token, message id and endpoint the protocol allows. */
    const val MAX_TOKEN = 100
    const val MAX_ID = 100
    const val MAX_ENDPOINT = 1_000

    /** The distributor apps installed, by name: those that take a registration. */
    fun distributors(context: Context): List<Distributor> {
        val packages = context.packageManager
        return packages.queryBroadcastReceivers(Intent(REGISTER), PackageManager.ResolveInfoFlags.of(0))
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .map { Distributor(it.packageName, packages.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
    }

    /** Whether [packageName] is an installed distributor. */
    fun isInstalled(context: Context, packageName: String): Boolean = distributors(context).any { it.packageName == packageName }

    /**
     * Asks [distributor] for an endpoint for [token]. The site's [appServerKey] goes with it, as
     * the protocol's VAPID key, so the push server takes messages only from the site.
     */
    fun register(context: Context, distributor: String, token: String, appServerKey: ByteArray?) {
        send(
            context,
            distributor,
            Intent(REGISTER).putExtra(EXTRA_TOKEN, token).putExtra(EXTRA_DESCRIPTION, "Okapi").apply {
                if (appServerKey != null) putExtra(EXTRA_VAPID, Base64.getUrlEncoder().withoutPadding().encodeToString(appServerKey))
            },
        )
    }

    fun unregister(context: Context, distributor: String, token: String) = send(context, distributor, Intent(UNREGISTER).putExtra(EXTRA_TOKEN, token))

    /** Tells [distributor] that the message [id] arrived. */
    fun ack(context: Context, distributor: String, token: String, id: String) =
        send(context, distributor, Intent(MESSAGE_ACK).putExtra(EXTRA_TOKEN, token).putExtra(EXTRA_ID, id))

    private fun send(context: Context, distributor: String, intent: Intent) {
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        // The person chose the distributor, so it gets the broadcast even if it was stopped.
        context.sendBroadcast(intent.setPackage(distributor).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES), null, options)
    }
}
