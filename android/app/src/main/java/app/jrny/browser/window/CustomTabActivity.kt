package app.jrny.browser.window

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import app.jrny.browser.JrnyApplication
import app.jrny.browser.profile.Profile
import app.jrny.browser.ui.SystemBarsFollowTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * A Custom Tab: a page another app opens over itself, in its own task (SPEC, "Custom Tabs"). It
 * opens in the Profile a Site Rule names for its address, or else the Active Profile, which it
 * doesn't change. The caller's colors and items show, but the caller hears little back: no
 * result, the navigation events Chrome sends without an address ([CustomTabEvents]), and its
 * items get only the page's address, when the person taps one.
 */
open class CustomTabActivity : PageWindowActivity() {
    private var request: CustomTabRequest? = null

    /**
     * Android 13 and later: always, as the window lives in the caller's task, whose card Okapi can't
     * change once the person leaves. A lock or a clear that comes later would leave the page there.
     * Android 10 to 12 could only block screenshots too, so there only a locked Profile's stays out.
     */
    override fun hiddenFromRecents(profile: Profile?) = Build.VERSION.SDK_INT >= 33 || super.hiddenFromRecents(profile)

    override val private: Boolean get() = request?.ephemeral == true

    override suspend fun choose(): Pair<Profile, String>? {
        val request = CustomTabRequest.of(intent, CustomTabRequest.isDark(resources.configuration)) ?: return null
        this.request = request
        val app = application as JrnyApplication
        val repositories = app.repositories
        val wrappers = app.services.linkWrappers.list.value.wrappers
        // Without its tracking parameters, as any link from another app (SPEC, "Tracking parameters").
        val url = wrappers.withoutTracking(request.url)
        val rule = repositories.siteRules.ruleFor(url, wrappers)
        // Else the Active Profile: the Profile of the browser window used last (SPEC, "Two browser windows").
        val shown = rule?.profileId ?: app.services.windows.focusedLast?.profile
        val profile = shown?.let { id -> repositories.profiles.profiles.first().firstOrNull { it.id == id } }
            ?: repositories.profiles.activeProfile.filterNotNull().first()
        return profile to url
    }

    @Composable
    override fun Bar(window: PageWindowState) {
        val request = request ?: return
        // An app that made its session here shows only items it made itself, so it can't pass on
        // another app's. Without a known session Android doesn't say who asked, and the items show
        // as they came; a tap still hands only the page's address to the item's own app.
        val owner = CustomTabSessions.uidOf(request.session)
        val tab = window.tab
        androidx.compose.runtime.LaunchedEffect(tab) {
            var wasLoading = false
            androidx.compose.runtime.snapshotFlow { tab.isLoading to (tab.loadError != null) }.collect { (loading, failed) ->
                CustomTabEvents.of(wasLoading, loading, failed)?.let { CustomTabEvents.send(request.session, it) }
                wasLoading = loading
            }
        }
        androidx.compose.runtime.DisposableEffect(request.session) {
            // Added while started, it hears ON_START at once: the Custom Tab is shown.
            val shown = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_START -> CustomTabEvents.send(request.session, CustomTabEvents.TAB_SHOWN)
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> CustomTabEvents.send(request.session, CustomTabEvents.TAB_HIDDEN)
                    else -> Unit
                }
            }
            lifecycle.addObserver(shown)
            onDispose { lifecycle.removeObserver(shown) }
        }
        fun ours(action: CustomTabRequest.CallerAction) = owner == null || action.intent.creatorUid == owner
        val color = request.toolbarColor
        SystemBarsFollowTheme(dark = if (color != null) ToolbarColors.contentOn(color) == ToolbarColors.WHITE else MaterialTheme.colorScheme.surface.luminance() < 0.5f)
        WindowBar(
            window,
            color = color,
            showTitle = request.showTitle,
            onClose = ::finish,
            items = request.menuItems.filter(::ours).mapIndexed { index, action ->
                WindowMenuItem(action.label, "window-item-$index") { send(window, action) }
            },
            button = request.actionButton?.takeIf(::ours)?.let { action ->
                WindowBarButton(action.icon!!, action.label) { send(window, action) }
            },
        )
    }

    /**
     * Sends the caller's item [action] with the address of the page on screen, which the person
     * chose to hand over by tapping it. Allowed to open the caller's own screens, as the window
     * is on screen.
     */
    private fun send(window: PageWindowState, action: CustomTabRequest.CallerAction) {
        val url = window.tab.url ?: return
        // Before Android 14, a visible app's PendingIntent may open the caller's screens without asking.
        val options = when {
            Build.VERSION.SDK_INT >= 36 -> ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
            Build.VERSION.SDK_INT >= 34 -> @Suppress("DEPRECATION") ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            else -> null
        }
        try {
            action.intent.send(this, 0, Intent().setData(Uri.parse(url)), null, null, null, options?.toBundle())
        } catch (_: PendingIntent.CanceledException) {
        }
    }
}
