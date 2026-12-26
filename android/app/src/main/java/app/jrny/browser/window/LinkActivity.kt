package app.jrny.browser.window

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.jrny.browser.MainActivity
import app.jrny.browser.address.WebAddress

/**
 * Where other apps' web links arrive (SPEC, "Incoming Links", "Custom Tabs"). It shows nothing.
 * A link that asks for a Custom Tab opens one over the app it came from, in that app's task; any
 * other link goes on to the browser window with its address alone, as an Incoming Link.
 */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val link = intent
        val address = link?.data
        if (link?.action == Intent.ACTION_VIEW && address != null && WebAddress.isWebScheme(address.scheme)) {
            if (CustomTabRequest.isCustomTab(link)) {
                // The extras are the caller's request; Okapi reads them itself, typed. No flag of
                // the caller's passes on access to its files. Only an app with a session of its
                // own gets a window at the height it asks for, as in Chrome.
                val request = CustomTabRequest.of(link, dark = false)
                val sheet = request?.initialHeightPx != null && CustomTabSessions.uidOf(request.session) != null
                startActivity(
                    Intent(link).setComponent(null).setPackage(null).apply { selector = null }
                        .setClass(this, if (sheet) PartialCustomTabActivity::class.java else CustomTabActivity::class.java)
                        .setFlags(0),
                )
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, address).setClass(this, MainActivity.windowClass(this)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        finish()
    }
}
