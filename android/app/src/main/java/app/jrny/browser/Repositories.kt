package app.jrny.browser

import androidx.compose.ui.graphics.asAndroidBitmap
import app.jrny.browser.backup.Backups
import app.jrny.browser.engine.ExtensionGate
import app.jrny.browser.engine.ExtensionLimits
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.Extensions
import app.jrny.browser.notify.SiteNotifications
import app.jrny.browser.push.UnifiedPush
import app.jrny.browser.push.WebPush
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.download.DownloadRepository
import app.jrny.browser.download.Downloader
import app.jrny.browser.download.DownloadWaits
import app.jrny.browser.download.failure
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.library.BookmarkRepository
import app.jrny.browser.library.HistoryRepository
import app.jrny.browser.profile.ProfileRepository
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.SiteRuleRepository
import app.jrny.browser.site.SiteSettingsRepository
import app.jrny.browser.tab.TabRepository

/** Everything the app keeps in its database, behind one repository per kind. */
class Repositories(database: JrnyDatabase) {
    val profiles = ProfileRepository(database.profiles())
    val tabs = TabRepository(database.tabs())
    val history = HistoryRepository(database.history())

    init {
        // Where each Profile went over https before, for an http address of the site (SPEC, "Secure connections").
        app.jrny.browser.tab.SecureBefore.inHistory = { id, origin -> id.value.toLongOrNull()?.let { database.history().visited(it, origin) } == true }
    }
    val bookmarks = BookmarkRepository(database.bookmarks())
    val downloads = DownloadRepository(database.downloads())
    val siteRules = SiteRuleRepository(database.siteRules())
    val siteSettings = SiteSettingsRepository(database.siteSettings())
    val closedTabs = app.jrny.browser.tab.ClosedTabRepository(database.closedTabs())
    val shortcuts = app.jrny.browser.shortcut.ShortcutRepository(database.shortcuts())
    val readingList = app.jrny.browser.library.ReadingListRepository(database.readingList())

    /** The Profiles each extension works in (SPEC, "Extensions"). */
    val extensionLimits = app.jrny.browser.engine.ExtensionLimitRepository(database.extensionLimits())

    /** Sites' push subscriptions (SPEC, "Push"). Backups leave them out. */
    val pushSubscriptions = database.pushSubscriptions()

    /** Each normal Tab's Back and Forward pages (SPEC, "Tabs"). Backups and sync leave them out. */
    val tabPages = database.tabPages()

    /** Everything at once, for backups (SPEC, "Backup"). */
    val backup = database.backup()

    /** What a sync writes (SPEC, "Sync"). */
    val sync = database.sync()
}

/** What a [BrowserState] works with besides the screen: what is stored, and the services around it. */
class BrowserServices(
    /** The application's context. */
    private val context: android.content.Context,
    val repositories: Repositories,
    val downloader: Downloader,
    val privateTabs: PrivateTabs,
    val settings: SettingsRepository,
    /** The Link Wrappers that Site Rules see through, kept with the settings. */
    val linkWrappers: LinkWrapperRepository,
    val searchSuggestions: SearchSuggestions,
    val siteIcons: SiteIconStore,
    /** How many Tabs stay live at once: the app's comes from the device's memory (SPEC, "Tabs"). */
    val liveTabLimit: Int = LiveTabLimit.MOST,
    /** Where "Check for new versions" asks for the latest release: GitHub's list, or a test's server. */
    private val releaseList: String = app.jrny.browser.engine.ReleaseList.ADDRESS,
    /** A server on this device that stands in for GitHub's releases, in tests and debug builds only, or "" for GitHub (ADR 0020). */
    private val updateServer: String = BuildConfig.UPDATE_SERVER,
) {
    /**
     * The browser windows, at most two, each with a Profile of its own (SPEC, "Two browser
     * windows"). They follow the Active Profile: a link or a notification goes to the window that
     * shows its Profile, and a deleted Profile's window shows another.
     */
    val windows = app.jrny.browser.window.BrowserWindows<BrowserState>()

    /**
     * What each Tab's page last looked like, for the Tab Overview's grid, in every window: in
     * memory only, within room set by the device's memory, as the live Tabs are (SPEC, "Tab Overview").
     */
    val previews = app.jrny.browser.tab.TabPreviews<androidx.compose.ui.graphics.ImageBitmap>(liveTabLimit * PREVIEW_BYTES_PER_LIVE_TAB) {
        it.asAndroidBitmap().allocationByteCount.toLong()
    }

    /**
     * The pages and Back and Forward pages of the Tabs unloaded in this run, in any window, to
     * bring them back when shown. Kept in memory only, never on disk (SPEC, "Tabs").
     */
    val unloadedStates = mutableMapOf<app.jrny.browser.tab.TabId, Pair<ProfileId, org.mozilla.geckoview.GeckoSession.SessionState>>()

    /** Tabs just opened for a link, whose first page is a visit when they go live, in whichever window (BrowserState). */
    val firstVisits = mutableSetOf<app.jrny.browser.tab.TabId>()

    /** The private stores whose session ended, emptied once no window has a page of them. */
    val endedStores = mutableSetOf<app.jrny.browser.profile.WebProfile>()

    /** A session without a page for each private store whose session goes on, for every window (BrowserState). */
    val heldStores = mutableMapOf<app.jrny.browser.profile.WebProfile, org.mozilla.geckoview.GeckoSession>()

    /** The pages saved by "Save page", in the app's own storage (SPEC, "Saved pages"). */
    val savedPages = app.jrny.browser.library.SavedPages(java.io.File(context.noBackupFilesDir, "saved-pages"))

    /** Makes and restores backups of what [repositories], [settings] and [linkWrappers] keep. */
    val backups = Backups(
        repositories.backup,
        settings,
        linkWrappers,
        canLimit = Extensions::canLimit,
        fallbackProfile = { context.getString(R.string.menu_profile) },
        fallbackFolder = { context.getString(R.string.folder_name_fallback) },
    )

    /** It lives as long as the services do: as long as the process, for the app's. */
    private val scope = kotlinx.coroutines.MainScope()

    /** Runs [work] past the end of the window that asks, as a closing window's last write. */
    fun outliving(work: suspend () -> Unit) {
        scope.launch { work() }
    }

    init {
        // A link, a notification or a moved Tab goes to the window that shows its Profile, and a
        // deleted Profile's window shows another (SPEC, "Two browser windows").
        scope.launch { repositories.profiles.activations.collect(windows::activated) }
        scope.launch { repositories.profiles.profiles.collect { all -> windows.profilesChanged(all.map { it.id }) } }
        // The media notification and the lock screen never name a locked Profile's page. Set here,
        // not by a window, so no closed window stays reachable through them.
        app.jrny.browser.media.MediaPlayback.locked = { tab -> windows.all.any { it.lockedPage(tab) } }
        Extensions.focusedWindow = { windows.focusedLast }
        Extensions.forgetLimit = { id -> scope.launch { repositories.extensionLimits.forget(id) } }
    }

    /** "Clear when Okapi closes" (SPEC). */
    val clearOnClose: app.jrny.browser.profile.ClearOnClose by lazy {
        app.jrny.browser.profile.ClearOnClose(context, repositories, downloader, siteIcons, { webPush }, scope)
    }

    /** Sync through the folder the person picked (SPEC, "Sync"). Its settings and ledger stay out of Android's backup. */
    val sync: app.jrny.browser.sync.Sync by lazy {
        app.jrny.browser.sync.Sync(
            app.jrny.browser.sync.SyncStore(context.getSharedPreferences("sync", android.content.Context.MODE_PRIVATE), java.io.File(context.noBackupFilesDir, "sync")),
            repositories.sync,
            backups,
            folderOf = { app.jrny.browser.sync.DocumentFolder(context.contentResolver, android.net.Uri.parse(it)) },
            scope,
            // The windows are read on the main thread; a sync runs on another.
            openTab = { profile, url, title ->
                val list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { windows.listFor(profile) }
                repositories.tabs.openBehind(list, url, title = title) != null
            },
            machine = app.jrny.browser.sync.SyncFile.machineOf(
                android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID),
                context.packageName,
            ),
        )
    }

    /** "Check for new versions" (SPEC, "About"; ADR 0016). */
    val releases: app.jrny.browser.engine.ReleaseCheck by lazy {
        app.jrny.browser.engine.ReleaseCheck(
            settings,
            ask = app.jrny.browser.engine.HttpReleaseList(context, updateServer.takeIf { it.isNotEmpty() }?.let { "$it/latest" } ?: releaseList, BuildConfig.UPDATE_ASSET)::ask,
            online = { app.jrny.browser.engine.HttpReleaseList.online(context) },
            own = app.jrny.browser.engine.AppVersion.parse(BuildConfig.VERSION_NAME),
        )
    }

    /**
     * Okapi's installer of its own new versions, in the GitHub build (ADR 0020), or null in the
     * Google Play build, which Play updates.
     */
    val updater: app.jrny.browser.update.AppUpdater? by lazy { app.jrny.browser.update.appUpdater(context, scope, updateServer) }

    /**
     * Downloads the newer version the release list named, while "Install new versions" is on:
     * by itself only on an unmetered network, on any network when the person taps ([byTap]).
     */
    fun downloadUpdate(byTap: Boolean = false) {
        val updater = updater ?: return
        if (!settings.settings.value.installUpdates || updater.managedBy != null) return
        val known = releases.known.value ?: return
        val version = known.version ?: return
        val asset = known.asset ?: return
        if (!byTap && !unmetered()) return
        updater.download(version, asset, byTap)
    }

    private fun unmetered(): Boolean = runCatching {
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }.getOrDefault(false)

    /** The Profiles each extension works in (SPEC, "Extensions"); null until read. */
    val extensionLimits: StateFlow<ExtensionLimits?> = repositories.extensionLimits.limits.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * How many files each Profile has coming from the engine now, such as downloads, and pushes
     * whose service worker is awake: an extension kept out of the Profile waits for them.
     */
    val openFiles = MutableStateFlow<Map<ProfileId, Int>>(emptyMap())

    /**
     * Keeps each extension to the Profiles the person chose for it, across the browser window and
     * every Custom Tab and web app window, which share these services. Made on the main thread.
     */
    val extensionGate: ExtensionGate by lazy {
        ExtensionGate(scope, extensionLimits, Extensions, openFiles.map { it.keys }.stateIn(scope, SharingStarted.Eagerly, emptySet()))
    }

    private suspend fun liveProfile(id: ProfileId) = repositories.profiles.profiles.first().firstOrNull { it.id == id }

    private suspend fun allowsNotifications(profile: ProfileId, site: app.jrny.browser.site.SiteOrigin) =
        repositories.siteSettings.get(profile, site, app.jrny.browser.site.SiteSetting.Notifications) == true

    /**
     * Sites' notifications, from open pages and from pushes (SPEC, "Web notifications"), for
     * every window and for a push that comes while none is open. Made on the main thread.
     */
    val siteNotifications: SiteNotifications by lazy {
        SiteNotifications(context, scope, profileOf = ::liveProfile, allowed = ::allowsNotifications)
    }

    /** Push through the chosen UnifiedPush distributor (SPEC, "Push"). Made on the main thread. */
    val webPush: WebPush by lazy {
        WebPush(
            context,
            scope,
            repositories.pushSubscriptions,
            distributor = { settings.settings.value.pushDistributor?.takeIf { UnifiedPush.isInstalled(context, it) } },
            profileOf = ::liveProfile,
            allowed = ::allowsNotifications,
            controller = { Engine.runtime(context).webPushController },
        )
    }

    /**
     * Goes on with the downloads that waited for the network and that no window took, those of a
     * Profile no window shows, or all of them when Android ended the app meanwhile (SPEC,
     * "Browsing features"). Each is fetched once no extension kept out of its Profile runs, as a
     * push wakes its site. A Profile whose lock is on, or that is gone, has its file wait for the
     * person's Retry. Main thread only.
     */
    fun goOnWaiting(files: Set<String>) = files.forEach { file -> scope.launch { goOnWaiting(file) } }

    private suspend fun goOnWaiting(file: String) {
        val (id, download) = repositories.downloads.byFile(file) ?: return DownloadWaits.forget(context, file)
        val profile = liveProfile(id)
        val failure = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { downloader.savedStatus(file).failure }
        if (profile == null || profile.locked || !download.webFile || failure != app.jrny.browser.download.Failure.Network) return DownloadWaits.forget(context, file)
        DownloadWaits.goOn(file) {
            openFiles.update { it + (id to (it[id] ?: 0) + 1) }
            try {
                kotlinx.coroutines.suspendCancellableCoroutine<Unit> { gone -> extensionGate.beforeOpening(id) { gone.resumeWith(Result.success(Unit)) } }
                val offset = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { downloader.written(file) }
                // A site that isn't reached keeps it waiting for the next time the network comes back.
                if (app.jrny.browser.download.goOn(context, downloader, id, download, file, offset, locked = false) == app.jrny.browser.download.Refetch.NoFile) DownloadWaits.forget(context, file)
            } finally {
                openFiles.update { files -> (files[id] ?: 1).let { if (it <= 1) files - id else files + (id to it - 1) } }
            }
        }
    }

    /**
     * Takes a push message from the distributor (SPEC, "Push"). One that passes [WebPush]'s
     * checks wakes its site's service worker once no extension kept out of its Profile runs, and
     * this returns when the worker's notification shows, or after [WAKE_MS]. Main thread only.
     */
    suspend fun receivePush(token: String, message: ByteArray?, id: String?, sender: String?) {
        val shown = MutableStateFlow(emptySet<app.jrny.browser.notify.NotificationSource>())
        kotlinx.coroutines.coroutineScope {
            val watch = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                siteNotifications.posted.collect { from -> shown.update { it + from } }
            }
            var awake: ProfileId? = null
            try {
                val source = webPush.message(token, message, id, sender) { profile, go ->
                    awake = profile
                    openFiles.update { it + (profile to (it[profile] ?: 0) + 1) }
                    extensionGate.beforeOpening(profile, go)
                }
                if (source != null) withTimeoutOrNull(WAKE_MS) { shown.first { source in it } }
            } finally {
                watch.cancel()
                awake?.let { profile -> openFiles.update { files -> (files[profile] ?: 1).let { if (it <= 1) files - profile else files + (profile to it - 1) } } }
            }
        }
    }

    /**
     * Gives the engine these services' notifications and push. The app does it at its start, so
     * a page in any window, or a service worker a push wakes, reaches them. Main thread only.
     */
    fun serveSites() {
        val runtime = Engine.runtime(context)
        if (runtime.webNotificationDelegate !== siteNotifications) {
            runtime.webNotificationDelegate = siteNotifications
            siteNotifications.cancelLeftOver()
        }
        runtime.webPushController.setDelegate(webPush)
        // A recording notification names the site and Profile only while the Profile has no lock (SPEC, "Camera and microphone").
        if (!recordingServed) {
            recordingServed = true
            app.jrny.browser.media.Recording.cancelLeftOver(context)
            val profiles = repositories.profiles.profiles.stateIn(scope, SharingStarted.Eagerly, emptyList())
            app.jrny.browser.media.Recording.profileOf = { id -> profiles.value.firstOrNull { it.id == id } }
            scope.launch { profiles.collect { app.jrny.browser.media.Recording.relabel(context) } }
        }
    }

    private var recordingServed = false

    private companion object {
        /** Room for the Tab Overview's previews for each Tab the device keeps live: about 12 previews. */
        const val PREVIEW_BYTES_PER_LIVE_TAB = 4L * 1024 * 1024

        /** How long a push keeps the process and its Profile's engine work, within Android's 10 seconds for a receiver. */
        const val WAKE_MS = 8_000L
    }
}
