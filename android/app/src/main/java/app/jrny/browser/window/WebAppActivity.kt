package app.jrny.browser.window

import android.app.ActivityManager
import android.os.Build
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.jrny.browser.JrnyApplication
import app.jrny.browser.R
import app.jrny.browser.address.TrackingParameters
import app.jrny.browser.profile.Profile
import app.jrny.browser.shortcut.HomeShortcuts
import app.jrny.browser.ui.SystemBarsFollowTheme
import kotlinx.coroutines.flow.first
import org.mozilla.geckoview.GeckoSessionSettings

/**
 * A web app: a site's own window, in its own task, opened from its Home Screen Shortcut (SPEC,
 * "Web apps"). It opens in the shortcut's Profile, as the person installed it, and shows its pages
 * with only the app's name and a menu in the app's color. A page outside its scope shows its
 * address and connection mark, with a way back to the app. An app that asks for the whole screen
 * gets it, and the window turns as its manifest asks. The intent carries only the shortcut's
 * random id; the address and the Profile stay in the app.
 */
class WebAppActivity : PageWindowActivity() {
    private var app: WebApp? = null

    override val displayMode: Int
        get() = if (app?.fullscreen == true) GeckoSessionSettings.DISPLAY_MODE_FULLSCREEN else GeckoSessionSettings.DISPLAY_MODE_STANDALONE

    override suspend fun choose(): Pair<Profile, String>? {
        if (intent?.action != HomeShortcuts.ACTION_OPEN) return null
        val id = intent.getStringExtra(HomeShortcuts.EXTRA_ID) ?: return null
        val repositories = (application as JrnyApplication).repositories
        val shortcut = repositories.shortcuts.find(id)
        val profile = shortcut?.let { found -> repositories.profiles.profiles.first().firstOrNull { it.id == found.profileId } }
        val app = shortcut?.webApp
        if (app == null || profile == null) {
            Toast.makeText(this, R.string.shortcut_profile_deleted, Toast.LENGTH_LONG).show()
            return null
        }
        this.app = app
        // Recents names the app, in its color.
        setTaskDescription(
            if (Build.VERSION.SDK_INT >= 33) {
                ActivityManager.TaskDescription.Builder().setLabel(app.name).apply { app.themeColor?.let(::setPrimaryColor) }.build()
            } else {
                // 0 leaves Android's own color.
                @Suppress("DEPRECATION") ActivityManager.TaskDescription(app.name, app.themeColor ?: 0)
            },
        )
        app.backgroundColor?.let { window.decorView.setBackgroundColor(it) }
        app.orientation?.let { requestedOrientation = it.requested }
        return profile to TrackingParameters.strip(shortcut.url)
    }

    @Composable
    override fun Bar(window: PageWindowState) {
        val app = app ?: return
        val color = app.themeColor
        SystemBarsFollowTheme(dark = if (color != null) ToolbarColors.contentOn(color) == ToolbarColors.WHITE else MaterialTheme.colorScheme.surface.luminance() < 0.5f)
        val url = window.tab.url
        // Before its first page has an address, the window is the app's.
        val own = url == null || app.inScope(url)
        // A fullscreen app hides Android's bars, which a swipe from the edge shows for a while,
        // and on its own pages Okapi's bar too. A page outside its scope still shows its site.
        if (app.fullscreen) {
            DisposableEffect(Unit) {
                val bars = WindowCompat.getInsetsController(this@WebAppActivity.window, this@WebAppActivity.window.decorView)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                bars.hide(WindowInsetsCompat.Type.systemBars())
                onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
            }
            if (own) return
        }
        WindowBar(
            window,
            color = color,
            showTitle = false,
            // Back to the app: a window its page opened closes, else the app's start opens.
            onClose = { if (window.tabs.size > 1) window.closeWindow(window.tab) else window.tab.load(app.start) },
            appName = if (own) app.name else null,
            closesForOkapi = false,
        )
    }
}
