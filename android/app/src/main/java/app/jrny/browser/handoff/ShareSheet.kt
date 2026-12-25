package app.jrny.browser.handoff

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Android's share sheet for [send], without Okapi itself. Shared to Okapi, a page would come back
 * as an Incoming Link: out of a Private Tab, or into the Profile a Site Rule names.
 */
fun shareSheet(context: Context, send: Intent): Intent {
    val own = context.packageManager.queryIntentActivities(send, 0)
        .map { it.activityInfo }
        .filter { it.packageName == context.packageName }
        .map { ComponentName(it.packageName, it.name) }
    return Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, own.toTypedArray())
}
