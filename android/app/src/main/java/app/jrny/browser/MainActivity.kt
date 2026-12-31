package app.jrny.browser

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Intent
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import android.app.SearchManager
import app.jrny.browser.download.DownloadNotifications
import app.jrny.browser.notify.SiteNotifications
import app.jrny.browser.address.AddressInput
import app.jrny.browser.address.SharedText
import app.jrny.browser.address.WebAddress
import app.jrny.browser.shortcut.HomeShortcuts
import app.jrny.browser.shortcut.LauncherShortcuts
import app.jrny.browser.window.OpenInOkapi
import app.jrny.browser.window.roomForSecondWindow
import android.os.Build
import app.jrny.browser.window.SecondWindowActivity
import app.jrny.browser.tab.WindowSlot
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import android.widget.Toast
import kotlinx.coroutines.launch
import app.jrny.browser.ui.BrowserScreen
import app.jrny.browser.ui.PageAutofillRoot
import app.jrny.browser.ui.Sharing
import app.jrny.browser.ui.StartPage
import app.jrny.browser.ui.SystemBarsFollowTheme
import app.jrny.browser.ui.WindowFollowsTheme
import app.jrny.browser.ui.theme.JrnyTheme
import app.jrny.browser.ui.theme.isDark

open class MainActivity : ComponentActivity() {

    /** The Profiles and their Tabs. Visible to tests, which drive and inspect it. */
    @VisibleForTesting
    internal var browser: BrowserState? = null
        private set

    /** Whether the recent apps may show a preview of this window: off for a locked Profile (SPEC, "Locks"). */
    @VisibleForTesting
    internal var recentsPreview = true
        private set

    override fun setRecentsScreenshotEnabled(enabled: Boolean) {
        recentsPreview = enabled
        super.setRecentsScreenshotEnabled(enabled)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Tabs come back from the database, after a recreation or after Android killed the app.
        val app = application as JrnyApplication
        // A request for the browser while one window is open goes to that window, unless it asks
        // for a window of its own (SPEC, "Two browser windows").
        val open = app.services.windows.focusedLast?.activityClass
        // The Profile a window opens with comes only from Okapi: another app can't choose where its link opens.
        val requested = intent.getStringExtra(EXTRA_PROFILE)?.takeIf { intent.getStringExtra(EXTRA_WINDOW_KEY) == windowKey }
        if (savedInstanceState == null && requested == null && open != null && open != javaClass) {
            startActivity(Intent(intent).setClass(this, open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        // Only the Profile's id is kept, never a Tab or anything private.
        val restored = (savedInstanceState?.getString(KEY_PROFILE) ?: requested)?.let(::ProfileId)
        // A window opened for a Profile the other window shows starts with an empty Tab; a rebuilt one keeps its own (ADR 0018).
        val slot = if (this is SecondWindowActivity) WindowSlot.Second else WindowSlot.First
        val browser = BrowserState(this, app.services, lifecycleScope, restored, slot, opensNew = savedInstanceState == null && requested != null)
        this.browser = browser
        browser.activityClass = javaClass
        browser.onBringToFront = { startActivity(Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        browser.onCloseWindow = { finishAndRemoveTask() }
        browser.onOpenWindow = { profile ->
            val other = if (this is SecondWindowActivity) MainActivity::class.java else SecondWindowActivity::class.java
            // Beside this one in split screen, else a window of its own in Recents.
            startActivity(Intent(this, other).putExtra(EXTRA_PROFILE, profile.value).putExtra(EXTRA_WINDOW_KEY, windowKey).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
        }
        savedInstanceState?.let(browser::restoreUndo)
        // Not after a restore: the link's Tab is already saved, and would open a second time.
        if (savedInstanceState == null) {
            openIncomingLink(intent)
            openShortcut(intent)
            openWebNotification(intent)
            openRecording(intent)
            openWindowPage(intent)
            openNewTab(intent)
            openSharedText(intent)
            retryDownload(intent)
            openDownloadedFile(intent)
        }
        val content = ComposeView(this)
        setContentView(ShortcutKeys(this, ::takeShortcut).apply { addView(PageAutofillRoot(this@MainActivity).apply { addView(content) }) })
        content.setContent {
            // The theme is a setting: the device's, or always light or dark.
            val settings by browser.settings.collectAsState()
            SystemBarsFollowTheme(settings.theme.isDark())
            WindowFollowsTheme(settings.theme.isDark())
            JrnyTheme(settings.theme) {
                CompositionLocalProvider(LocalShortcutRequests provides shortcutRequests) {
                    BrowserScreen(browser, onSetDefaultBrowser = if (canBecomeDefaultBrowser) ::askToBeDefaultBrowser else null)
                }
            }
        }
    }

    /**
     * The search widget's voice search: the words the recognizer heard are searched for, or
     * opened as an address, in a new Tab of the Active Profile, as a search shared from another app.
     */
    private val voiceSearch = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == RESULT_OK && !spoken.isNullOrBlank()) searchFor(spoken)
    }

    /** Opens [text] as typed into the address field, in a new Tab of the Active Profile. */
    private fun searchFor(text: String) {
        val browser = browser ?: return
        lifecycleScope.launch {
            val profile = browser.active.filterNotNull().first().profile
            AddressInput.toAddress(text, browser.settings.value.searchEngine.searchTemplate)?.let { browser.openLinkInProfile(profile, it) }
        }
    }

    /** What the shortcuts ask of the window: the address field, a panel, or printing. */
    private val shortcutRequests = ShortcutRequests(
        print = { Sharing.print(this, it) },
        roomForSecondWindow = { roomForSecondWindow(resources.configuration.screenWidthDp, isInMultiWindowMode, Build.VERSION.SDK_INT) },
        say = { android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show() },
    )

    /** Keys whose press a shortcut used, so their release goes no further either. */
    private val taken = mutableSetOf<Int>()

    /**
     * Runs the browser's keyboard shortcut ([Shortcut]) that [event] presses, if it presses one.
     * True keeps the press and the release from the keyboard app and the views.
     */
    private fun takeShortcut(event: KeyEvent): Boolean {
        val browser = browser ?: return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> when {
                event.repeatCount > 0 -> event.keyCode in taken
                else -> {
                    val shortcut = Shortcut.of(event) ?: return false
                    browser.run(shortcut, shortcutRequests).also { if (it) taken += event.keyCode }
                }
            }
            KeyEvent.ACTION_UP -> taken.remove(event.keyCode)
            else -> false
        }
    }

    /**
     * The shortcuts while the view with the focus has no place on the screen yet: Android gives
     * [ShortcutKeys] no key then.
     *
     * androidx.core marks its own override restricted; calling the activity's own super is meant.
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = takeShortcut(event) || super.dispatchKeyEvent(event)

    /** Ctrl and the mouse wheel zoom the page as Ctrl and + or - do, wherever the pointer is (SPEC, "Mouse"). */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val shortcut = Shortcut.ofScroll(event)
        val browser = browser
        return if (shortcut != null && browser != null) browser.run(shortcut, shortcutRequests) else super.dispatchGenericMotionEvent(event)
    }

    /** Lists the shortcuts in Android's keyboard shortcut helper (Meta+/). */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += Shortcut.group(this)
    }

    /** The activity is singleTask, so a link from another app arrives here while it's open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openIncomingLink(intent)
        openShortcut(intent)
        openWebNotification(intent)
        openRecording(intent)
        openWindowPage(intent)
        openNewTab(intent)
        openSharedText(intent)
        retryDownload(intent)
        openDownloadedFile(intent)
    }

    /**
     * A finished download's notification was tapped: the file opens in an app that shows it, or
     * Downloads opens and says no app can (SPEC, "Browsing features"). Only a key this process
     * made names a file; any other key opens Downloads.
     */
    private fun openDownloadedFile(intent: Intent?) {
        if (intent?.action != DownloadNotifications.ACTION_OPEN) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val file = intent.getStringExtra(DownloadNotifications.EXTRA_OPEN)?.let(DownloadNotifications::takeOpen)
        // The type the site gave, as the Downloads row opens it: Android's own for an unknown name is any file's.
        val view = file?.let { (address, type) ->
            val uri = android.net.Uri.parse(address)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, type.ifBlank { contentResolver.getType(uri) }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val opened = view != null && try {
            startActivity(view)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        }
        if (opened) return
        shortcutRequests.panel.value = app.jrny.browser.ui.Panel.Downloads
        if (file != null) shortcutRequests.say(R.string.cant_open_file)
    }

    /**
     * "Retry" on a failed download's notification (SPEC, "Browsing features"). Only a key this
     * process made names a file. A key it didn't make, as after Android ended the app, opens
     * Downloads, where the file's Retry is one tap away.
     */
    private fun retryDownload(intent: Intent?) {
        if (intent?.action != DownloadNotifications.ACTION_RETRY) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val file = intent.getStringExtra(DownloadNotifications.EXTRA_RETRY)?.let(DownloadNotifications::takeRetry)
            ?: return run { shortcutRequests.panel.value = app.jrny.browser.ui.Panel.Downloads }
        DownloadNotifications.cancel(this, file)
        browser?.retrySaved(file)
    }

    /**
     * A site's notification was tapped (SPEC, "Web notifications"). The intent carries only a
     * random key that this process made; any other key, from another app too, opens nothing.
     */
    private fun openWebNotification(intent: Intent?) {
        if (intent?.action != SiteNotifications.ACTION_TAP) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val key = intent.getStringExtra(SiteNotifications.EXTRA_KEY) ?: return
        browser?.openWebNotification(key, intent.getStringExtra(SiteNotifications.EXTRA_ACTION))
    }

    /**
     * A recording notification (SPEC, "Camera and microphone") or the media notification (SPEC,
     * "Media playback") was tapped: only a key this process made shows a Tab.
     */
    private fun openRecording(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val key = intent.getStringExtra(app.jrny.browser.media.Recording.EXTRA_KEY) ?: return
        val tab = when (intent.action) {
            app.jrny.browser.media.Recording.ACTION_SHOW -> app.jrny.browser.media.Recording.tabFor(key)
            app.jrny.browser.media.MediaPlayback.ACTION_SHOW -> app.jrny.browser.media.MediaPlayback.tabFor(key)
            else -> null
        }
        tab?.let { browser?.showTab(it) }
    }

    /**
     * "Open in Okapi" in a Custom Tab or a web app: its page as a new Tab of its Profile (SPEC,
     * "Custom Tabs"). Only a key this process made opens anything.
     */
    private fun openWindowPage(intent: Intent?) {
        if (intent?.action != OpenInOkapi.ACTION) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val page = intent.getStringExtra(OpenInOkapi.EXTRA_KEY)?.let(OpenInOkapi::take) ?: return
        browser?.openInProfile(page.profile, page.url, page.private)
    }

    /**
     * Text another app shares with Okapi, a web search it asks for, or a selection's "Search in
     * Okapi" (SPEC, "Incoming Links"). Only the text is read. An address opens as an Incoming
     * Link, through the Site Rules; other text is searched for in a new Tab of the Active Profile.
     */
    private fun openSharedText(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra(SearchManager.QUERY)
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            else -> return
        }
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val browser = browser ?: return
        when (val shared = SharedText.of(text?.toString())) {
            is SharedText.Link -> browser.openIncomingLink(shared.url)
            is SharedText.Search -> searchFor(shared.text)
            null -> Unit
        }
    }

    /**
     * A launcher shortcut or the search widget: an empty Tab, or Private Tab, in the Active Profile,
     * once it is known (SPEC, "Launcher shortcuts and search widget"). A new, empty Tab takes the
     * address field's focus by itself. A normal Tab that shows the Start Page is used as it is, so
     * empty Tabs don't pile up.
     */
    private fun openNewTab(intent: Intent?) {
        if (intent?.action == LauncherShortcuts.ACTION_VOICE_SEARCH && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            // The recognizer can be removed after the widget was drawn.
            try {
                voiceSearch.launch(app.jrny.browser.ui.VoiceSearch.intent())
            } catch (_: android.content.ActivityNotFoundException) {
            }
            return
        }
        val private = when (intent?.action) {
            LauncherShortcuts.ACTION_NEW_TAB -> false
            LauncherShortcuts.ACTION_NEW_PRIVATE_TAB -> true
            else -> return
        }
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val browser = browser ?: return
        lifecycleScope.launch {
            val current = browser.active.filterNotNull().first()
            val selected = current.selected
            when {
                private -> browser.openPrivateTab(current.profile)
                !selected.isPrivate && StartPage.shows(browser.currentUrl(selected)) -> shortcutRequests.requestAddress()
                else -> browser.openTab(current.profile)
            }
        }
    }

    /**
     * Opens a Home Screen Shortcut's page in its own Profile (SPEC, "Add to Home screen"). The
     * intent names only the shortcut's random id; the address and the Profile are looked up here.
     */
    private fun openShortcut(intent: Intent?) {
        if (intent?.action != HomeShortcuts.ACTION_OPEN) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val id = intent.getStringExtra(HomeShortcuts.EXTRA_ID) ?: return
        val browser = browser ?: return
        lifecycleScope.launch {
            if (!browser.openShortcut(id)) {
                Toast.makeText(this@MainActivity, R.string.shortcut_profile_deleted, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Android warns that memory runs short: Tabs not on screen unload (SPEC, "Tabs"). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        browser?.memoryWarning(level)
    }

    /** Before Android 14, the warning that memory is critically short. */
    @Deprecated("Android 14 and later send onTrimMemory only")
    override fun onLowMemory() {
        super.onLowMemory()
        browser?.memoryWarning(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
    }

    /** Dark mode doesn't recreate the activity (configChanges), so the browser hears of it here. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Pages hear of rotation and resizing through the engine (screen.orientation).
        app.jrny.browser.engine.Engine.runtime(this).configurationChanged(newConfig)
        browser?.deviceThemeChanged()
    }

    override fun onResume() {
        super.onResume()
        refreshDefaultBrowser()
        app.jrny.browser.engine.Extensions.checkUpdatesIfDue()
    }

    /**
     * Opens an Incoming Link as a new Tab in the Active Profile (SPEC, "Incoming Links"). The
     * intent comes from another app, so only its address is used, and only a web address.
     * Reopening the app from Recents redelivers the old intent, which must not open the link again.
     */
    private fun openIncomingLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val address = intent.data ?: return
        if (!WebAddress.isWebScheme(address.scheme)) return
        // The app names itself so that its next link can take the same Tab, as in Chrome. Any app
        // can give any name: it only picks the Tab, never the Profile.
        val app = runCatching { intent.getStringExtra(android.provider.Browser.EXTRA_APPLICATION_ID) }.getOrNull()?.takeIf { it.length <= 256 }
        val newTab = runCatching { intent.getBooleanExtra(android.provider.Browser.EXTRA_CREATE_NEW_TAB, false) }.getOrDefault(false)
        browser?.openIncomingLink(address.toString(), app, newTab)
    }

    /** True while Android would let the person make Okapi the default browser, and it isn't. */
    private var canBecomeDefaultBrowser by mutableStateOf(false)

    private val defaultBrowserRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshDefaultBrowser()
    }

    private fun refreshDefaultBrowser() {
        val roles = getSystemService(RoleManager::class.java)
        canBecomeDefaultBrowser = roles.isRoleAvailable(RoleManager.ROLE_BROWSER) && !roles.isRoleHeld(RoleManager.ROLE_BROWSER)
    }

    /** Shows Android's own "set as default browser" dialog. */
    private fun askToBeDefaultBrowser() {
        defaultBrowserRequest.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_BROWSER))
    }

    /** Leaving the app closes every lock that is on (SPEC, "Locks"). */
    override fun onStart() {
        super.onStart()
        browser?.started(floating = isInPictureInPictureMode)
        browser?.foreground()
        // While the window shows, a download a broken connection stopped goes on once the device is online again.
        // From the application: on Android 12 and before, ConnectivityManager keeps the context it was
        // made with in a static field, and a window's context would stay in memory after it closes.
        runCatching { applicationContext.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(online) }
    }

    private val online = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread { browser?.networkReturned() }
        }
    }

    override fun onStop() {
        super.onStop()
        runCatching { applicationContext.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(online) }
        browser?.flush()
        // Every lock closes once no browser window is left on screen.
        browser?.stopped()
        // What changed here reaches the folder when the person leaves (SPEC, "Sync").
        browser?.sync?.syncSoon()
    }

    /**
     * A window floating in picture-in-picture counts as off screen, though Android only pauses it:
     * the person left it. Every lock closes once no window is on screen, at the latest as a window
     * comes back. Closing the floating window stops it instead (SPEC, "Locks").
     */
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isFinishing || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        browser?.floatingChanged(isInPictureInPictureMode)
    }

    /** The window that has the focus, in split screen too, is where links and new Tabs go. */
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        browser?.hasFocus = isTopResumedActivity
        if (isTopResumedActivity) browser?.focused()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        browser?.saveUndo(outState)
        browser?.profile?.let { outState.putString(KEY_PROFILE, it.value) }
    }

    override fun onDestroy() {
        // Finishing means the person closed the window (it left Recents, or the task ended), not
        // that Android is rebuilding it. Private Tabs end with it (SPEC, "Private Tabs").
        if (isFinishing) {
            // While the other window shows this one's Profile, it gets this one's Tabs (ADR 0018).
            browser?.handOverOnClose((application as JrnyApplication).services)
            browser?.closeAllPrivateTabs()
            browser?.clearProfilesOnClose()
        }
        browser?.destroy()
        browser = null
        super.onDestroy()
    }

    companion object {
        /** The Profile a new window opens with: its id, which isn't private. */
        const val EXTRA_PROFILE = "app.jrny.browser.extra.PROFILE"
        private const val EXTRA_WINDOW_KEY = "app.jrny.browser.extra.WINDOW_KEY"

        /** A random key this process made, which a window's [EXTRA_PROFILE] must come with. */
        private val windowKey = java.util.UUID.randomUUID().toString()
        private const val KEY_PROFILE = "window-profile"

        /** The browser window focused last, where a link from another app goes, or the first one. */
        fun windowClass(context: android.content.Context): Class<*> =
            (context.applicationContext as JrnyApplication).services.windows.focusedLast?.activityClass ?: MainActivity::class.java
    }
}
