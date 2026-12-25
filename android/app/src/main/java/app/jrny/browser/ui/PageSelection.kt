package app.jrny.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ActionMode
import android.view.Menu
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.GeckoSession

/**
 * The menu of text selected in a page: the engine's own, without Okapi's "Search in Okapi" in a
 * Private Tab. That item hands the text to Okapi as another app would, so it would open as an
 * Incoming Link in a normal Tab, outside the Private Tabs (SPEC, "Private Tabs").
 */
internal class PageSelection(activity: Activity, private val session: GeckoSession) : BasicSelectionActionDelegate(activity) {
    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        val changed = super.onPrepareActionMode(mode, menu)
        if (!session.settings.usePrivateMode) return changed
        return hideOwnItems(menu, mActivity.packageName) || changed
    }

    companion object {
        /** Hides the items of [menu] that hand the text to [ownPackage]. True when it hid any. */
        fun hideOwnItems(menu: Menu, ownPackage: String): Boolean {
            val own = (0 until menu.size()).map(menu::getItem)
                .filter { it.isVisible && it.intent?.component?.packageName == ownPackage }
            // Hidden, not removed: the engine may give several apps' items one id.
            own.forEach { it.isVisible = false }
            return own.isNotEmpty()
        }

        /** Gives [session] this menu while [context]'s view shows it. */
        fun attach(context: Context, session: GeckoSession) {
            val activity = activityOf(context) ?: return
            val current = session.selectionActionDelegate
            if (current is PageSelection && current.mActivity === activity) return
            session.selectionActionDelegate = PageSelection(activity, session)
        }

        /** Takes the menu back from [session] as its view lets it go, so it holds no window. */
        fun detach(session: GeckoSession) {
            if (session.selectionActionDelegate is PageSelection) session.selectionActionDelegate = null
        }

        private tailrec fun activityOf(context: Context): Activity? = when (context) {
            is Activity -> context
            is ContextWrapper -> activityOf(context.baseContext)
            else -> null
        }
    }
}
