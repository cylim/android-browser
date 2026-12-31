package app.jrny.browser.window

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.annotation.VisibleForTesting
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import app.jrny.browser.JrnyApplication
import app.jrny.browser.LiveTabLimit
import app.jrny.browser.R
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.GatedPages
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.UploadFiles
import app.jrny.browser.ui.PrivateTextInput
import app.jrny.browser.ui.HiddenFromRecents
import app.jrny.browser.ui.PageAutofillRoot
import app.jrny.browser.ui.rememberAuthenticator
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.launch

/**
 * A window with one Profile's pages outside the browser window: a Custom Tab or a web app (SPEC,
 * "Custom Tabs", "Web apps"). It finds its Profile and first address with [choose], then shows
 * [PageWindow] under [Bar].
 *
 * A Profile with its lock on is covered until the person unlocks, and covered again whenever
 * they leave the window, which unloads its pages; nothing loads before an unlock, and the window
 * stays out of the recent apps' previews (SPEC, "Locks").
 *
 * The extension gate sees its pages as it sees the browser's Tabs (SPEC, "Extensions"): an
 * extension that doesn't work in its Profile is off while it shows, and before an extension of
 * another Profile starts, the window's pages unload once it is behind. They load again at the
 * page it showed when the window comes back.
 */
abstract class PageWindowActivity : ComponentActivity(), GatedPages {
    /** The Profile and first address, or null to open nothing. */
    protected abstract suspend fun choose(): Pair<Profile, String>?

    /** How its pages see the window (`display-mode`), or null for a browser's. */
    protected open val displayMode: Int? = null

    /** Whether the window stays out of the recent apps' previews while [profile] shows. */
    protected open fun hiddenFromRecents(profile: Profile?): Boolean = profile?.locked == true

    /** Whether the recent apps may show a preview of this window. Visible to tests. */
    @VisibleForTesting
    internal var recentsPreview = true
        private set

    override fun setRecentsScreenshotEnabled(enabled: Boolean) {
        recentsPreview = enabled
        super.setRecentsScreenshotEnabled(enabled)
    }

    /**
     * Whether the window's pages use a private store of their own, as the caller of an ephemeral
     * Custom Tab asks: read once [choose] returns, and the store goes when the window closes.
     */
    protected open val private: Boolean = false

    /** The `content:` address of the file the window shows, the only thing it loads, or null for web pages ([LocalFileActivity]). */
    protected open val localFile: String? = null

    /** The window's private store, from its first page until the window closes. */
    private var privateStore: WebProfile? = null

    /**
     * From the private window's first page until it closes, a session without a page keeps its
     * store's sign-ins through an unload: the engine empties every private store once no private
     * session is open. Opened only at an unload, it comes too late, as Private Tabs' does.
     */
    private var heldStore: org.mozilla.geckoview.GeckoSession? = null

    private val settings get() = (application as JrnyApplication).services.settings.settings

    /**
     * Whether leaving the window closes a lock over it: its Profile's, or for a private window
     * "Lock Private Tabs when you leave", as over a Private Tab (SPEC, "Locks").
     */
    private fun covered(profile: Profile) = profile.locked || (private && settings.value.lockPrivateTabs)

    @Composable
    protected abstract fun Bar(window: PageWindowState)

    /** Runs as [Tab]'s own callback, at once, for each change of a page's address, title or loading. */
    protected open fun pageChanged(tab: Tab) {}

    private var profile by mutableStateOf<Profile?>(null)

    /** The window's Profile, once chosen: kept while its pages are unloaded. */
    internal val profileId: ProfileId? get() = profile?.id
    private var address: String? = null
    private var unlocked by mutableStateOf(false)

    /** True while the window is visible. */
    private var visible = false

    private val gate get() = (application as JrnyApplication).services.extensionGate

    /** The window's pages, once its Profile is known and open. Visible to tests. */
    internal var pages by mutableStateOf<PageWindowState?>(null)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        OpenWindows.opened(this)
        gate.open(this)
        lifecycleScope.launch {
            val (chosen, url) = choose() ?: return@launch finish()
            address = url
            profile = chosen
            if (!chosen.locked) {
                // Just opened by the person: a lock of Private Tabs closes once they leave.
                unlocked = true
                start(chosen)
            }
            follow(chosen.id)
        }
        val settings = (application as JrnyApplication).services.settings.settings
        // Android Autofill sees the page's fields through the root (PageAutofillRoot).
        val content = ComposeView(this)
        setContentView(PageAutofillRoot(this).apply { addView(content) })
        content.setContent {
            val theme by settings.collectAsState()
            JrnyTheme(theme.theme) {
                val shown = profile
                HiddenFromRecents(hiddenFromRecents(shown))
                val window = pages
                when {
                    shown == null -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
                    (shown.locked || (private && theme.lockPrivateTabs)) && !unlocked -> {
                        val authenticator = rememberAuthenticator()
                        val title = stringResource(R.string.unlock_title)
                        // In the Profile's color, as the browser's cover is, not the web app's.
                        app.jrny.browser.ui.theme.ProfileTheme(androidx.compose.ui.graphics.Color(shown.color.argb)) {
                            WindowLockedScreen(shown.name, onUnlock = {
                                authenticator.ask(title) {
                                    unlocked = true
                                    start(shown)
                                }
                            })
                        }
                    }
                    // As in a Private Tab, the keyboard learns nothing.
                    window != null -> PrivateTextInput(window.private) { PageWindow(window) { Bar(window) } }
                    // Unloaded, until the page loads again.
                    else -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
                }
            }
        }
    }

    /**
     * Follows the stored Profile, whose lock the person may turn on or off in the browser while
     * the window is open. A lock turned on while the window shows covers it once they leave, as
     * the browser's does; while it is behind, [leaveBehind] runs. A deleted Profile closes it.
     */
    private suspend fun follow(id: ProfileId) {
        val repositories = (application as JrnyApplication).repositories
        repositories.profiles.profiles.collect { stored ->
            val now = stored.firstOrNull { it.id == id } ?: return@collect finish()
            val was = profile
            profile = now
            pages?.lockChanged(now.locked)
            when {
                now.locked && was?.locked == false -> if (visible) unlocked = true else leaveBehind()
                !now.locked && visible -> start(now)
            }
        }
    }

    /**
     * A lock turned on while the window is behind. Android took the window's picture in Recents
     * before the lock, and only a task that goes away loses it, so a window with a task of its own,
     * as a web app has, closes with its task. Its shortcut opens it again behind the lock. A Custom
     * Tab in the calling app's task unloads its pages and shows the lock when the person comes back.
     */
    private fun leaveBehind() {
        if (isTaskRoot) finishAndRemoveTask() else unloadPages()
    }

    private fun start(profile: Profile) {
        if (pages != null) return
        val url = address ?: return
        // The extensions follow the window in front.
        gate.serve(profile.id)
        // As a Private Tab, for the window's whole life: no screenshots, recordings or previews, its dialogs' included.
        // Counted with the other asks, so a lock's own ask that ends doesn't clear it (SecureWindow).
        if (private && privateStore == null) app.jrny.browser.ui.keepSecure(window)
        val store = if (private) privateStore ?: WebProfile.ephemeralOf(profile.id, nextPrivateWindow.incrementAndGet()).also(::holdStore) else WebProfile.of(profile.id)
        pages = PageWindowState(this, profile, lifecycleScope, onClosed = ::finish, displayMode = displayMode, store = store, localFile = localFile, onPageChanged = ::pageChanged).also { it.open(url) }
        OpenWindows.pagesLive()
    }

    /** Back in front: the pages load again where they were, unless the lock covers them. */
    override fun onStart() {
        super.onStart()
        visible = true
        val shown = profile ?: return
        gate.serve(shown.id)
        if (!covered(shown) || unlocked) start(shown)
    }

    /** Leaving the window closes the lock again, and unloads a locked Profile's pages (SPEC, "Locks"). */
    override fun onStop() {
        super.onStop()
        visible = false
        unlocked = false
        // A trip the page started itself, to Android's file picker, the camera or the certificate
        // chooser, keeps the page loaded behind the lock, as the browser keeps its Tab on screen,
        // so the page gets the answer.
        if (profile?.let(::covered) == true && pages?.waitsForAnotherApp != true) unloadPages()
        gate.pagesChanged()
    }

    /**
     * A window that floated with its fullscreen video is opened again: the person had left it,
     * though Android only paused it, so a locked Profile's lock closes now, as on leaving.
     * Closing the floating window stops it instead ([onStop]).
     */
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode || isFinishing || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        if (profile?.let(::covered) == true) {
            unlocked = false
            unloadPages()
        }
    }

    /** How many pages the window keeps live, which count toward the live Tab limit (SPEC, "Tabs"). */
    internal val livePages: Int get() = pages?.tabs?.size ?: 0

    /** Unloads the pages while the window isn't on screen. They load again when it comes back. */
    internal fun unloadIfHidden() {
        if (!visible) unloadPages()
    }

    /**
     * Android warns that memory runs short: a window not on screen unloads its pages, as the
     * browser's Tabs not on screen do. On screen it keeps them.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (LiveTabLimit.afterWarning(level, LiveTabLimit.MOST) != null) unloadIfHidden()
    }

    /**
     * Closes the pages and keeps only the address on screen, to load again. A private window keeps
     * its store, still signed in, until it closes, as Private Tabs do.
     */
    private fun unloadPages() {
        val window = pages ?: return
        address = window.tab.url ?: address
        pages = null
        window.destroy()
    }

    private fun holdStore(store: WebProfile) {
        privateStore = store
        heldStore = org.mozilla.geckoview.GeckoSession(
            org.mozilla.geckoview.GeckoSessionSettings.Builder().contextId(store.name).usePrivateMode(true).build(),
        ).apply { open(Engine.runtime(this@PageWindowActivity)) }
    }

    /**
     * Ends the window's private store: no page uses its name again, and its site databases and
     * files go now. The engine keeps a private store's cookies and cache in memory until no
     * private page is open in the app, out of every page's reach.
     */
    private fun endPrivateStore() {
        val store = privateStore ?: return
        privateStore = null
        store.clear(this)
        UploadFiles.discard(this, store)
    }

    override val liveProfiles: Set<ProfileId> get() = pages?.let { setOf(it.profile.id) }.orEmpty()

    override fun unload(keptOut: (ProfileId) -> Boolean): Boolean {
        val window = pages ?: return false
        if (visible || !keptOut(window.profile.id)) return false
        unloadPages()
        return true
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Engine.runtime(this).configurationChanged(newConfig)
        pages?.deviceThemeChanged()
    }

    override fun onDestroy() {
        pages?.destroy()
        pages = null
        heldStore?.close()
        heldStore = null
        // An ephemeral Custom Tab's sign-ins, storage and files go with it.
        endPrivateStore()
        gate.close(this)
        OpenWindows.closed(this)
        super.onDestroy()
    }

    private companion object {
        /** Counts the private windows since the app started, so each gets a store of its own. */
        val nextPrivateWindow = java.util.concurrent.atomic.AtomicInteger()
    }
}
