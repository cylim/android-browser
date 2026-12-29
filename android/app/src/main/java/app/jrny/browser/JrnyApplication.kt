package app.jrny.browser

import android.app.Application
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.download.Downloader
import app.jrny.browser.icons.SiteIconStore
import java.io.File
import app.jrny.browser.download.SystemDownloader
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.ProfileCleanup
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.HttpSearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.ui.clearPageFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class JrnyApplication : Application() {

    val database: JrnyDatabase by lazy { JrnyDatabase.open(this) }
    val repositories: Repositories by lazy { Repositories(database) }
    val downloader: Downloader by lazy { SystemDownloader(this) }

    /** Private Tabs live in memory for as long as the process does, across activity restarts. */
    val privateTabs = PrivateTabs()

    val services: BrowserServices by lazy {
        BrowserServices(
            context = this,
            repositories = repositories,
            downloader = downloader,
            privateTabs = privateTabs,
            settings = SettingsRepository(getSharedPreferences("settings", MODE_PRIVATE), existingInstall = installedBefore()),
            linkWrappers = LinkWrapperRepository(getSharedPreferences("settings", MODE_PRIVATE)),
            searchSuggestions = HttpSearchSuggestions(this),
            siteIcons = SiteIconStore(File(filesDir, "site-icons")),
            liveTabLimit = LiveTabLimit.forDevice(this),
        )
    }

    /**
     * Before any activity, in the app's own process: starts the browser engine and creates the
     * first Profile on first launch. GeckoView's content processes start the Application too, and
     * do none of this. The first Profile is made off the main thread, as Room's suspending calls
     * are, so opening and migrating the database never holds up the first frame: the window waits
     * for the Active Profile without blocking. The web data of Profiles deleted since the last cold
     * start is wiped once the engine has started.
     */
    private companion object {
        /** How long a Profile's wipe gets to finish before the Profile is forgotten. A wipe takes well under a second. */
        const val WIPE_SETTLE_MS = 10_000L
    }

    /** Whether this version came as an update of an Okapi installed before, not as a new install. */
    private fun installedBefore(): Boolean = runCatching {
        val info = packageManager.getPackageInfo(packageName, 0)
        info.firstInstallTime != info.lastUpdateTime
    }.getOrDefault(true)

    override fun onCreate() {
        super.onCreate()
        if (!Engine.isMainProcess(this)) return
        // Android ended the app, or the device restarted: what "Clear when Okapi closes" clears
        // goes before any page loads (SPEC, "Clear when Okapi closes").
        services.clearOnClose.atStart()
        // Photos and videos made for pages' file fields, and images shared or copied, last until the
        // next start (SPEC, "File upload" and "Link and image menu").
        val startedAt = System.currentTimeMillis()
        MainScope().launch(Dispatchers.IO) { clearPageFiles(cacheDir, startedAt) }
        Engine.runtime(this)
        // A site's notification or push may come before any window opens (SPEC, "Push").
        services.serveSites()
        // A download that waited for the network goes on in a Profile no window shows, or with none open (SPEC, "Browsing features").
        app.jrny.browser.download.DownloadWaits.elsewhere = services::goOnWaiting
        // While sync is on, it runs every few hours with Okapi closed too (SPEC, "Sync").
        app.jrny.browser.sync.SyncJob.follow(this, services.sync)
        MainScope().launch {
            repositories.profiles.ensureFirstProfile(getString(R.string.first_profile_name))
            // A bookmark's address kept for an "Undo" that the end of the app cut short (SPEC, "Pinned Tabs").
            repositories.bookmarks.forgetAllRemoved()
            // Icons of a Profile deleted just before Android ended the app (SPEC, "Site icons").
            services.siteIcons.keepProfiles(repositories.profiles.liveIds())
            ProfileCleanup(repositories.profiles) { id ->
                suspendCancellableCoroutine { handed -> WebProfile.of(id).clear(this@JrnyApplication) { handed.resume(Unit) } }
                // GeckoView gives no word when the wipe is done. The Profile is forgotten only
                // once it has had time to finish; if the app ends sooner, the next start wipes again.
                delay(WIPE_SETTLE_MS)
            }.run()
        }
    }
}
