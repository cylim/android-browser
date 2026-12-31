package app.jrny.browser.window

import android.content.Context
import android.content.Intent
import app.jrny.browser.MainActivity
import app.jrny.browser.profile.ProfileId
import java.util.UUID

/**
 * "Open in Okapi" from a Custom Tab or a web app (SPEC, "Custom Tabs", "Web apps"): the page
 * opens as a full Tab of the same Profile in the browser window. The intent carries only a random
 * key made in this process; the Profile and the address stay here, so another app can't send an
 * intent that opens a page in a Profile it chose.
 */
object OpenInOkapi {
    const val ACTION = "app.jrny.browser.action.OPEN_WINDOW_PAGE"
    const val EXTRA_KEY = "key"

    /** A page waiting for the browser window to open it. */
    data class Page(val profile: ProfileId, val url: String, val private: Boolean = false)

    private val waiting = mutableMapOf<String, Page>()

    /** Opens the browser window at [url] in [profile], in a Private Tab when [private]. */
    fun open(context: Context, profile: ProfileId, url: String, private: Boolean = false) {
        val key = UUID.randomUUID().toString()
        synchronized(waiting) { waiting[key] = Page(profile, url, private) }
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .setAction(ACTION)
                .putExtra(EXTRA_KEY, key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** The page [key] names, once; null for a key this process didn't make or already took. */
    fun take(key: String): Page? = synchronized(waiting) { waiting.remove(key) }
}
