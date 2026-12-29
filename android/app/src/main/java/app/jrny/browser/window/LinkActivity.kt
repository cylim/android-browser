package app.jrny.browser.window

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Browser
import app.jrny.browser.MainActivity
import app.jrny.browser.address.WebAddress

/**
 * Where other apps' web links arrive (SPEC, "Incoming Links", "Custom Tabs"). It shows nothing.
 * A link that asks for a Custom Tab opens one over the app it came from, in that app's task; any
 * other link goes on to the browser window as an Incoming Link, with its address and only the
 * app's name for itself and its ask for a new Tab.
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
                // Of the caller's extras only two typed values go on: the name the app gives
                // itself, so that its next link can take the same Tab, and whether it asks for a
                // new Tab (SPEC, "Incoming Links"). A malformed extra reads as none.
                val app = runCatching { link.getStringExtra(Browser.EXTRA_APPLICATION_ID) }.getOrNull()?.takeIf { it.length <= 256 }
                val newTab = runCatching { link.getBooleanExtra(Browser.EXTRA_CREATE_NEW_TAB, false) }.getOrDefault(false)
                startActivity(
                    Intent(Intent.ACTION_VIEW, address).setClass(this, MainActivity.windowClass(this)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .apply {
                            if (app != null) putExtra(Browser.EXTRA_APPLICATION_ID, app)
                            if (newTab) putExtra(Browser.EXTRA_CREATE_NEW_TAB, true)
                        },
                )
            }
        }
        finish()
    }
}
