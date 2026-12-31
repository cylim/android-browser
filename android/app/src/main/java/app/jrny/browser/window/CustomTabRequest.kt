package app.jrny.browser.window

import android.app.PendingIntent
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import androidx.core.os.BundleCompat
import app.jrny.browser.address.WebAddress

/**
 * What another app asks of a Custom Tab (SPEC, "Custom Tabs"), read from its intent. The intent
 * comes from another app, so nothing in it is trusted: each extra is read with its type, a broken
 * one is left out, and what is shown of it is kept small.
 *
 * The extras are the Custom Tabs protocol's, which androidx.browser writes. Okapi reads them
 * without that library.
 */
class CustomTabRequest(
    /** The page to open: only a web address. */
    val url: String,
    /** The caller's toolbar color, opaque, or null for the app's own. */
    val toolbarColor: Int?,
    /** Whether the bar shows the page's title above its site. */
    val showTitle: Boolean,
    /** The caller's own menu items, at most [MAX_MENU_ITEMS]. */
    val menuItems: List<CallerAction>,
    /** The caller's one button on the bar, only with an icon small enough for it. */
    val actionButton: CallerAction?,
    /** The session the caller named, to check whose its actions are ([CustomTabSessions]). */
    val session: android.os.IBinder?,
    /** The caller asks for an ephemeral Custom Tab: a private store of its own, gone when it closes. */
    val ephemeral: Boolean = false,
    /** The height the caller asked the window to open at, in pixels, or null for full height ([PartialCustomTabActivity]). */
    val initialHeightPx: Int? = null,
) {
    /** A caller's menu item or button: what it shows, and its intent to send back on a tap. */
    class CallerAction(val label: String, val icon: Bitmap?, val intent: PendingIntent)

    companion object {
        const val EXTRA_SESSION = "android.support.customtabs.extra.SESSION"
        private const val EXTRA_TOOLBAR_COLOR = "android.support.customtabs.extra.TOOLBAR_COLOR"
        private const val EXTRA_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
        private const val EXTRA_MENU_ITEMS = "android.support.customtabs.extra.MENU_ITEMS"
        private const val EXTRA_ACTION_BUTTON = "android.support.customtabs.extra.ACTION_BUTTON_BUNDLE"
        private const val EXTRA_COLOR_SCHEME_PARAMS = "androidx.browser.customtabs.extra.COLOR_SCHEME_PARAMS"
        const val EXTRA_ENABLE_EPHEMERAL_BROWSING = "androidx.browser.customtabs.extra.ENABLE_EPHEMERAL_BROWSING"
        const val EXTRA_INITIAL_ACTIVITY_HEIGHT_PX = "androidx.browser.customtabs.extra.INITIAL_ACTIVITY_HEIGHT_PX"
        private const val KEY_MENU_ITEM_TITLE = "android.support.customtabs.customaction.MENU_ITEM_TITLE"
        private const val KEY_PENDING_INTENT = "android.support.customtabs.customaction.PENDING_INTENT"
        private const val KEY_ICON = "android.support.customtabs.customaction.ICON"
        private const val KEY_DESCRIPTION = "android.support.customtabs.customaction.DESCRIPTION"
        private const val COLOR_SCHEME_DARK = 2
        private const val SHOW_PAGE_TITLE = 1

        const val MAX_MENU_ITEMS = 5
        const val MAX_LABEL = 64

        /** The largest action button icon taken, in pixels a side; a bigger one has no button. */
        const val MAX_ICON_PX = 256

        /**
         * Whether [intent] asks for a Custom Tab: it carries the session extra, even an empty
         * one, as every Custom Tabs intent does. A broken extra means a plain link.
         */
        fun isCustomTab(intent: Intent): Boolean = try {
            intent.hasExtra(EXTRA_SESSION)
        } catch (_: RuntimeException) {
            false
        }

        /** The request in [intent], or null when it names no web address. [dark] picks the caller's dark colors. */
        fun of(intent: Intent, dark: Boolean): CustomTabRequest? {
            val url = intent.data?.toString()?.takeIf(WebAddress::isWebAddress) ?: return null
            val extras = try {
                intent.extras?.also { it.size() }
            } catch (_: RuntimeException) {
                null
            } ?: return CustomTabRequest(url, null, false, emptyList(), null, null)
            fun <T> read(get: () -> T): T? = try {
                get()
            } catch (_: RuntimeException) {
                null
            }
            val darkParams = if (dark) read { BundleCompat.getSparseParcelableArray(extras, EXTRA_COLOR_SCHEME_PARAMS, Bundle::class.java)?.get(COLOR_SCHEME_DARK) } else null
            val color = read { darkParams?.takeIf { it.containsKey(EXTRA_TOOLBAR_COLOR) }?.getInt(EXTRA_TOOLBAR_COLOR) }
                ?: read { extras.takeIf { it.containsKey(EXTRA_TOOLBAR_COLOR) }?.getInt(EXTRA_TOOLBAR_COLOR) }
            val items = read { BundleCompat.getParcelableArrayList(extras, EXTRA_MENU_ITEMS, Bundle::class.java) }.orEmpty()
                .asSequence()
                .mapNotNull { item -> read { action(item.getString(KEY_MENU_ITEM_TITLE), null, item) } }
                .take(MAX_MENU_ITEMS)
                .toList()
            val button = read { extras.getBundle(EXTRA_ACTION_BUTTON) }?.let { bundle ->
                read { BundleCompat.getParcelable(bundle, KEY_ICON, Bitmap::class.java) }
                    ?.takeIf(::fitsTheBar)
                    ?.let { icon -> read { action(bundle.getString(KEY_DESCRIPTION), icon, bundle) } }
            }
            return CustomTabRequest(
                url,
                toolbarColor = color?.let(ToolbarColors::opaque),
                showTitle = read { extras.getInt(EXTRA_TITLE_VISIBILITY) } == SHOW_PAGE_TITLE,
                menuItems = items,
                actionButton = button,
                session = read { extras.getBinder(EXTRA_SESSION) },
                ephemeral = read { extras.getBoolean(EXTRA_ENABLE_EPHEMERAL_BROWSING, false) } == true,
                initialHeightPx = read { extras.getInt(EXTRA_INITIAL_ACTIVITY_HEIGHT_PX, 0) }?.takeIf { it > 0 },
            )
        }

        private fun action(label: String?, icon: Bitmap?, bundle: Bundle): CallerAction? {
            val text = label?.trim()?.take(MAX_LABEL)?.takeIf { it.isNotEmpty() } ?: return null
            val intent = BundleCompat.getParcelable(bundle, KEY_PENDING_INTENT, PendingIntent::class.java) ?: return null
            return CallerAction(text, icon, intent)
        }

        /** A small icon, no more than twice as wide as tall, as Chrome takes. */
        private fun fitsTheBar(icon: Bitmap): Boolean =
            icon.width in 1..MAX_ICON_PX && icon.height in 1..MAX_ICON_PX && icon.width <= icon.height * 2

        /** Whether [configuration] is in dark mode. */
        fun isDark(configuration: Configuration): Boolean =
            configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
}
