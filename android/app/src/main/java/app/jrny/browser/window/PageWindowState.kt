package app.jrny.browser.window

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import app.jrny.browser.JrnyApplication
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadSource
import app.jrny.browser.download.FileNotice
import app.jrny.browser.download.saveFromPage
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.pageSettings
import app.jrny.browser.engine.darkness
import app.jrny.browser.handoff.AppLink
import app.jrny.browser.handoff.HandoffRules
import app.jrny.browser.library.VisitRecorder
import app.jrny.browser.media.MediaPlayback
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.Autoplay
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.site.AskAnswer
import app.jrny.browser.site.answerOf
import app.jrny.browser.tab.PermissionAsk
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

/**
 * The pages of one Custom Tab or web app window, all in [profile] (SPEC, "Custom Tabs", "Web
 * apps"). Its first page is [tabs]' first; a page it opens as a new window (`target=_blank`, a
 * sign-in window) goes on top, and closes back to the page under it. Its pages go into the
 * Profile's history, and its answers into the Profile's Site settings, as a Tab's do, unless the
 * window is [private]. The window itself is never saved.
 *
 * At most [MAX_PAGES] pages are live in one window, and [OpenWindows] keeps at most
 * [OpenWindows.MAX] windows open, so they add a few sessions to the browser's own.
 *
 * [displayMode] is the engine's: a web app's pages see themselves as `standalone`. Create and use
 * it on the main thread, and [destroy] it with its activity.
 */
class PageWindowState(
    private val context: Context,
    val profile: Profile,
    private val scope: CoroutineScope,
    /** Runs when the window's first page closes itself (`window.close()`). */
    private val onClosed: () -> Unit,
    private val displayMode: Int? = null,
    /**
     * The pages' web data store: the Profile's, or, for an ephemeral Custom Tab, a private one of
     * the window's own, which the window's activity ends when it closes.
     */
    val store: WebProfile = WebProfile.of(profile.id),
    /** The `content:` address of a file from another app, the one thing the window loads ([LocalFileActivity]). */
    private val localFile: String? = null,
    /** Runs for each of the window's pages when its address, title or loading changes ([Tab]'s own). */
    private val onPageChanged: (Tab) -> Unit = {},
) {
    /**
     * An ephemeral Custom Tab's window: as a Private Tab, it writes nothing to the Profile's
     * history, Site settings, site icons or list of downloads, and its address and dialogs stay
     * out of screenshots and the keyboard's learning (SPEC, "Custom Tabs").
     */
    val private: Boolean get() = store.isPrivate

    private val app = context.applicationContext as JrnyApplication
    private val repositories = app.repositories
    private val settings = app.services.settings.settings

    /** The window's pages, its first page first and the one on screen last. */
    val tabs = mutableStateListOf<Tab>()

    /** The page on screen. */
    val tab: Tab get() = tabs.last()

    private var desktopSites: Map<SiteOrigin, Boolean> = emptyMap()
    private var autoplaySites: Map<SiteOrigin, Boolean> = emptyMap()
    private var popupSites: Set<SiteOrigin> = emptySet()
    private var scriptBlockedSites: Set<SiteOrigin> = emptySet()
    private var cookieNoticeSites: Map<SiteOrigin, Boolean> = emptyMap()
    private var darkSites: Map<SiteOrigin, Boolean> = emptyMap()
    private var zoomedSites: Map<SiteOrigin, Int> = emptyMap()

    private fun deviceDark(): Boolean =
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    init {
        // The engine's settings are every window's: the browser window may not be open.
        applyEngineSettings()
        scope.launch { settings.drop(1).collect { applyEngineSettings() } }
        scope.launch { repositories.siteSettings.choices(SiteSetting.DesktopSite).collect { desktopSites = it[profile.id].orEmpty() } }
        scope.launch { repositories.siteSettings.choices(SiteSetting.Autoplay).collect { autoplaySites = it[profile.id].orEmpty() } }
        scope.launch { repositories.siteSettings.sitesOn(SiteSetting.Popups).collect { popupSites = it[profile.id].orEmpty() } }
        scope.launch {
            repositories.siteSettings.sitesOff(SiteSetting.JavaScript).collect {
                scriptBlockedSites = it[profile.id].orEmpty()
                tabs.forEach(Tab::scriptChoicesChanged)
            }
        }
        scope.launch {
            repositories.siteSettings.choices(SiteSetting.CookieNotices).collect {
                cookieNoticeSites = it[profile.id].orEmpty()
                tabs.forEach(Tab::cookieChoicesChanged)
            }
        }
        scope.launch {
            repositories.siteSettings.choices(SiteSetting.DarkPages).collect {
                darkSites = it[profile.id].orEmpty()
                tabs.forEach(Tab::darkChoicesChanged)
            }
        }
        scope.launch {
            settings.map { it.hideCookieNotices }.distinctUntilChanged().drop(1).collect { tabs.forEach(Tab::cookieChoicesChanged) }
        }
        scope.launch {
            repositories.siteSettings.zooms().collect {
                zoomedSites = it[profile.id].orEmpty()
                tabs.forEach(Tab::zoomChoicesChanged)
            }
        }
    }

    /** The device switched between light and dark. */
    fun deviceThemeChanged() {
        applyEngineSettings()
        val dark = settings.value.darkness(deviceDark())
        tabs.forEach { it.dark = dark }
    }

    private fun applyEngineSettings() = Engine.applyPageSettings(context, settings.value.pageSettings(deviceDark()))

    /** Opens the window's first page at [url], once no extension that doesn't work in its Profile runs (SPEC, "Extensions"). */
    fun open(url: String) {
        if (tabs.isNotEmpty()) return
        val tab = newTab(window = null)
        app.services.extensionGate.beforeOpening(profile.id) { if (tab in tabs) tab.load(url) }
    }

    private fun newTab(window: String?): Tab {
        val visits = if (private) null else VisitRecorder(repositories.history, scope, profile.id)
        val tab = Tab(
            context,
            store,
            onPageChanged = onPageChanged,
            onVisited = { visits?.visited(it) },
            onPageSeen = { url, title -> visits?.seen(url, title) },
            // Links show as visited from the Profile's history, as in its Tabs; an ephemeral window's never do.
            visitedOf = if (private) null else { urls -> repositories.history.visitedOf(profile.id, urls) },
            onIcon = { url, icon -> if (!private) scope.launch { app.services.siteIcons.save(profile.id, url, icon) } },
            onPermissionAsk = ::answerPermissionAsk,
            onHandoff = ::handOff,
            desktopFor = { desktopSites[it] ?: settings.value.desktopEverywhere },
            autoplayFor = { origin, audible -> settings.value.autoplay.allows(audible, autoplaySites[origin], Autoplay.onCellular(context)) },
            popupsFor = { it in popupSites },
            scriptsBlockedFor = { it in scriptBlockedSites },
            cookieNoticesHiddenFor = { cookieNoticeSites[it] ?: settings.value.hideCookieNotices },
            zoomFor = { zoomedSites[it] },
            dark = settings.value.darkness(deviceDark()),
            darkChoiceFor = { darkSites[it] },
            colorOf = { profile.color },
            onNewWindow = { _, uri -> openWindow(uri) },
            onCloseWindow = ::closeWindow,
            window = window,
            displayMode = displayMode,
            localFile = localFile,
            // A web link tapped in the file opens as a Private Tab: the file came from outside every Profile.
            onFileLink = { OpenInOkapi.open(context, profile.id, it, private = true) },
        )
        // The lock screen's media controls never name a locked Profile's page.
        if (locked) MediaPlayback.hidden += tab
        tabs += tab
        return tab
    }

    /** A page opens a new window: it goes on top, while the window has room for it. */
    private fun openWindow(uri: String): GeckoResult<GeckoSession> {
        if (tabs.size >= MAX_PAGES) return GeckoResult.fromValue(null)
        return GeckoResult.fromValue(newTab(window = uri).session)
    }

    /** [tab]'s page closed its window, or Back left its first page: the page under it shows again. */
    fun closeWindow(tab: Tab) {
        if (tab === tabs.firstOrNull()) return onClosed()
        if (tabs.remove(tab)) tab.destroy()
    }

    /**
     * Answers a site's ask from the Profile's Site settings, or shows it (SPEC, "Site permissions
     * and Site settings"), as for a Tab. A page under another one is refused. Notifications are
     * refused here without a question: they are asked for in the browser window, which shows them.
     */
    private fun answerPermissionAsk(tab: Tab, ask: PermissionAsk) {
        if (tab !== this.tab || SiteSetting.Notifications in ask.wanted) {
            ask.deny()
            return tab.closePermissionAsk()
        }
        // After "Stop" ended the site's recording, the person is asked again (SPEC, "Camera and microphone").
        val askAgain = (SiteSetting.Camera in ask.wanted || SiteSetting.Microphone in ask.wanted) && tab.takeAskAgain(ask.origin)
        fun answer(kept: Map<SiteSetting, Boolean?>) =
            tab.settlePermissionAsk(ask, answerOf(ask.wanted, settings.value.blockedPermissions, kept, askAgain) { tab.isAllowedOnce(ask.origin, it) })
        // A private window never reads or keeps an answer: each grant lasts while the page stays on its site, as in a Private Tab.
        if (private) return answer(emptyMap())
        scope.launch {
            val kept = ask.wanted.associateWith { repositories.siteSettings.get(profile.id, ask.origin, it) }
            if (tab !== this@PageWindowState.tab) tab.settlePermissionAsk(ask, AskAnswer.Refuse) else answer(kept)
        }
    }

    /** Keeps the person's "Always allow" or "Block" in the Profile's Site settings. */
    fun rememberPermission(origin: SiteOrigin, wanted: Set<SiteSetting>, allowed: Boolean) {
        if (private) return
        scope.launch { wanted.forEach { repositories.siteSettings.set(profile.id, origin, it, allowed) } }
    }

    /** A link for another app, as in a Tab (SPEC, "Links to other apps"). */
    private fun handOff(tab: Tab, link: AppLink, tapped: Boolean) {
        link.webAddress?.let { address ->
            android.os.Handler(android.os.Looper.getMainLooper()).post { tab.load(address) }
            return
        }
        if (tab === this.tab && HandoffRules.goesAtOnce(link.scheme, tapped, private) && link.open(context)) return
        tab.offerHandoff(link)
    }

    /**
     * Saves the file [tab] offered, which the person agreed to keep, into Downloads and the
     * Profile's list of downloads, as from a Tab (SPEC, "Browsing features"). A short message
     * says when it is saved, or that it couldn't be.
     */
    fun saveDownload(tab: Tab, request: DownloadRequest) {
        val notice = FileNotice(private = private, locked = profile.locked, resumable = !private && WebAddress.isWebAddress(request.url))
        scope.launch {
            val saved = when (val source = request.source) {
                is DownloadSource.Response -> {
                    val body = source.body ?: return@launch
                    withContext(Dispatchers.IO) { app.downloader.receive(request.fileName, request.mimeType, request.size, body, notice) }
                        ?.let { it to request.mimeType }
                }
                DownloadSource.FromPage -> saveFromPage(context, app.downloader, tab, request)
            }
            if (saved != null && !private) repositories.downloads.addSaved(profile.id, saved.first, request.copy(mimeType = saved.second))
            val full = saved == null && withContext(Dispatchers.IO) { !app.downloader.hasRoom(request.size) }
            val message = context.getString(if (saved != null) R.string.window_download_started else R.string.window_download_failed, request.fileName)
            Toast.makeText(context, if (full) context.getString(R.string.download_no_space) + "\n" + message else message, Toast.LENGTH_SHORT).show()
        }
    }

    /** "Open in Okapi": the page on screen as a full Tab of the Profile, in the browser window; a Private Tab from a private window. */
    fun openInOkapi() {
        val url = tab.url ?: return
        OpenInOkapi.open(context, profile.id, url, private)
    }

    /** Whether a page waits for another app the window opened for it: Android's file picker, the camera or the certificate chooser. */
    val waitsForAnotherApp: Boolean get() = tabs.any { it.fileChooser != null || it.clientCertificate != null }

    /** Whether the Profile's lock is on, which [lockChanged] follows after the window opened. */
    private var locked = profile.locked

    /** The Profile's lock went on or off while the window is open: the media controls follow it. */
    fun lockChanged(on: Boolean) {
        if (on == locked) return
        locked = on
        tabs.forEach { if (on) MediaPlayback.hidden += it else MediaPlayback.hidden -= it }
        MediaPlayback.relabel(context)
    }

    fun destroy() {
        tabs.forEach {
            MediaPlayback.hidden -= it
            it.destroy()
        }
        tabs.clear()
    }

    companion object {
        /** The most pages one window keeps: its own, and the windows its pages open on top. */
        const val MAX_PAGES = 3
    }
}
