package app.jrny.browser.window

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import app.jrny.browser.JrnyApplication
import app.jrny.browser.R
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.Profile
import app.jrny.browser.ui.HiddenFromRecents
import app.jrny.browser.ui.rememberAuthenticator
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.launch

/**
 * A window with one Profile's pages outside the browser window: a Custom Tab or a web app (SPEC,
 * "Custom Tabs", "Web apps"). It finds its Profile and first address with [choose], then shows
 * [PageWindow] under [Bar].
 *
 * A Profile with its lock on is covered until the person unlocks, and covered again whenever
 * they leave the window; nothing loads before the first unlock, and the window stays out of the
 * recent apps' previews (SPEC, "Locks").
 */
abstract class PageWindowActivity : ComponentActivity() {
    /** The Profile and first address, or null to open nothing. */
    protected abstract suspend fun choose(): Pair<Profile, String>?

    /** How its pages see the window (`display-mode`), or null for a browser's. */
    protected open val displayMode: Int? = null

    @Composable
    protected abstract fun Bar(window: PageWindowState)

    private var profile by mutableStateOf<Profile?>(null)
    private var address: String? = null
    private var unlocked by mutableStateOf(false)

    /** The window's pages, once its Profile is known and open. Visible to tests. */
    internal var pages by mutableStateOf<PageWindowState?>(null)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        OpenWindows.opened(this)
        lifecycleScope.launch {
            val (chosen, url) = choose() ?: return@launch finish()
            address = url
            profile = chosen
            if (!chosen.locked) start(chosen)
        }
        val settings = (application as JrnyApplication).services.settings.settings
        setContent {
            val theme by settings.collectAsState()
            JrnyTheme(theme.theme) {
                val shown = profile
                HiddenFromRecents(shown?.locked == true)
                val window = pages
                when {
                    shown == null -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
                    shown.locked && !unlocked -> {
                        val authenticator = rememberAuthenticator()
                        val title = stringResource(R.string.unlock_title)
                        WindowLockedScreen(shown.name, onUnlock = {
                            authenticator.ask(title) {
                                unlocked = true
                                start(shown)
                            }
                        })
                    }
                    window != null -> PageWindow(window) { Bar(window) }
                }
            }
        }
    }

    private fun start(profile: Profile) {
        if (pages != null) return
        val url = address ?: return
        pages = PageWindowState(this, profile, lifecycleScope, onClosed = ::finish, displayMode = displayMode).also { it.open(url) }
    }

    /** Leaving the window closes the lock again (SPEC, "Locks"). */
    override fun onStop() {
        super.onStop()
        unlocked = false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Engine.runtime(this).configurationChanged(newConfig)
        pages?.deviceThemeChanged()
    }

    override fun onDestroy() {
        pages?.destroy()
        pages = null
        OpenWindows.closed(this)
        super.onDestroy()
    }
}
