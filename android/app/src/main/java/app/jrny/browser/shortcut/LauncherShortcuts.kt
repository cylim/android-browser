package app.jrny.browser.shortcut

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import app.jrny.browser.MainActivity
import app.jrny.browser.R

/**
 * The launcher's ways into a new Tab (SPEC, "Launcher shortcuts and search widget"): the
 * shortcuts that holding Okapi's icon offers (res/xml/shortcuts.xml) and the search widget. Each
 * names only what to open, never an address or a Profile.
 */
object LauncherShortcuts {
    /** An empty Tab in the Active Profile, with the address field focused. */
    const val ACTION_NEW_TAB = "app.jrny.browser.action.NEW_TAB"

    /** An empty Private Tab in the Active Profile, with the address field focused. */
    const val ACTION_NEW_PRIVATE_TAB = "app.jrny.browser.action.NEW_PRIVATE_TAB"

    fun newTab(context: Context): Intent =
        Intent(context, NewTabActivity::class.java).setAction(ACTION_NEW_TAB).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/**
 * Where the launcher's shortcuts and the search widget land. A launcher starts a shortcut with
 * FLAG_ACTIVITY_CLEAR_TASK, which would end the browser window, and its Private Tabs with it. This
 * activity has a task of its own for that flag to clear, shows nothing, and hands the action on
 * to the browser window, which takes it as a new intent.
 */
class NewTabActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent?.action?.takeIf { it == LauncherShortcuts.ACTION_NEW_TAB || it == LauncherShortcuts.ACTION_NEW_PRIVATE_TAB }
        if (action != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            startActivity(Intent(this, MainActivity.windowClass(this)).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}

/** The search widget: a pill on the Home screen that opens a new Tab, ready to type in. */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val open = PendingIntent.getActivity(context, 0, LauncherShortcuts.newTab(context), PendingIntent.FLAG_IMMUTABLE)
        val views = RemoteViews(context.packageName, R.layout.search_widget).apply {
            setOnClickPendingIntent(android.R.id.background, open)
        }
        manager.updateAppWidget(ids, views)
    }
}
