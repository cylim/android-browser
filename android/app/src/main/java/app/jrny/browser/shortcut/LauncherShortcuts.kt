package app.jrny.browser.shortcut

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.jrny.browser.MainActivity
import app.jrny.browser.R
import app.jrny.browser.ui.VoiceSearch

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

    /** The device's speech recognizer, whose words are searched for in a new Tab of the Active Profile. */
    const val ACTION_VOICE_SEARCH = "app.jrny.browser.action.VOICE_SEARCH"

    private val actions = setOf(ACTION_NEW_TAB, ACTION_NEW_PRIVATE_TAB, ACTION_VOICE_SEARCH)

    /** [action] if it is one of the launcher's, else null. */
    fun of(action: String?): String? = action?.takeIf { it in actions }

    fun newTab(context: Context, action: String = ACTION_NEW_TAB): Intent =
        Intent(context, NewTabActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
        val action = LauncherShortcuts.of(intent?.action)
        if (action != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            startActivity(Intent(this, MainActivity.windowClass(this)).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}

/**
 * The search widget: a pill on the Home screen that opens a new Tab, ready to type in, with a
 * voice search button, shown only where the device has a speech recognizer, and a New Private
 * Tab button.
 */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    companion object {
        /** What the widget shows, with where each part leads. */
        fun views(context: Context): RemoteViews {
            fun open(code: Int, action: String) = PendingIntent.getActivity(context, code, LauncherShortcuts.newTab(context, action), PendingIntent.FLAG_IMMUTABLE)
            return RemoteViews(context.packageName, R.layout.search_widget).apply {
                setOnClickPendingIntent(android.R.id.background, open(0, LauncherShortcuts.ACTION_NEW_TAB))
                setOnClickPendingIntent(R.id.widget_voice, open(1, LauncherShortcuts.ACTION_VOICE_SEARCH))
                setOnClickPendingIntent(R.id.widget_private, open(2, LauncherShortcuts.ACTION_NEW_PRIVATE_TAB))
                setViewVisibility(R.id.widget_voice, if (VoiceSearch.available(context)) View.VISIBLE else View.GONE)
            }
        }
    }
}
