package app.jrny.browser.tab

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.URLUtil
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import app.jrny.browser.address.TrackingParameters
import app.jrny.browser.address.WebAddress
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadSource
import app.jrny.browser.engine.CertificateExceptions
import app.jrny.browser.engine.ContentBlockerStart
import app.jrny.browser.engine.closeShown
import app.jrny.browser.engine.Darkness
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.Extensions
import app.jrny.browser.engine.InsecureSites
import app.jrny.browser.engine.PageBridge
import app.jrny.browser.engine.PageFile
import app.jrny.browser.handoff.AppLink
import app.jrny.browser.handoff.HandoffRules
import app.jrny.browser.handoff.shareSheet
import app.jrny.browser.media.EngineMedia
import app.jrny.browser.media.Listen
import app.jrny.browser.media.MediaPlayback
import app.jrny.browser.media.PageMedia
import app.jrny.browser.media.Recording
import app.jrny.browser.media.RecordingDevice
import app.jrny.browser.profile.PageHold
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.ProgressDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.ScrollDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.ScreenLength
import org.mozilla.geckoview.SlowScriptResponse
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * A single open page, owned by exactly one Profile. It owns a GeckoSession in the Profile's
 * session context ([WebProfile]), and exposes the page's state as Compose state.
 *
 * A session's context can't change once it is open, so a Tab never changes Profile. Moving a
 * page to another Profile creates a new Tab (ADR 0003).
 *
 * Create, use and destroy a Tab on the main thread. [onPageChanged] runs whenever [url] or
 * [title] changes, even while nothing is drawn, so the Tab can be saved. [onVisited] runs for
 * each page the person goes to, for the history: not for a reload, Back or Forward, and not for a
 * saved page coming back. [onPageSeen] follows for the same page, once it has a title and again
 * when it has finished loading, with the title it has then (none, for a page that never names
 * itself). A page that only passes the person on to another one, a redirect's stop, is never
 * reported as seen.
 */
class Tab(
    private val context: Context,
    val profile: WebProfile,
    private val onPageChanged: (Tab) -> Unit = {},
    private val onVisited: (url: String) -> Unit = {},
    private val onPageSeen: (url: String, title: String) -> Unit = { _, _ -> },
    /** The page at [url] has shown its site's icon. */
    private val onIcon: (url: String, icon: Bitmap) -> Unit = { _, _ -> },
    /**
     * The page asks for the camera, the microphone or location. The owner answers it, or shows
     * it with [showPermissionAsk]. Without an owner every ask is refused.
     */
    private val onPermissionAsk: (Tab, PermissionAsk) -> Unit = { _, ask -> ask.deny() },
    /**
     * The page opened a link that belongs to another app ([tapped] when the person tapped it).
     * The owner hands it over, or offers it with [offerHandoff]. Without an owner it is offered.
     */
    private val onHandoff: (Tab, AppLink, tapped: Boolean) -> Unit = { tab, link, _ -> tab.offerHandoff(link) },
    /** Whether the Tab's Profile asks [SiteOrigin] for its desktop version (SPEC, "Desktop site"). */
    private val desktopFor: (SiteOrigin) -> Boolean = { false },
    /**
     * Whether the site's media plays by itself, with sound when `audible`, as the Profile's Site
     * settings and Settings → Autoplay say (SPEC, "Site permissions and Site settings").
     */
    private val autoplayFor: (SiteOrigin, audible: Boolean) -> Boolean = { _, audible -> !audible },
    /** Whether the Profile lets the site open pop-ups without a tap (SPEC, "New windows"). */
    private val popupsFor: (SiteOrigin) -> Boolean = { false },
    /** Whether the Profile keeps the site's scripts from running (SPEC, "JavaScript"). */
    private val scriptsBlockedFor: (SiteOrigin) -> Boolean = { false },
    /** False for a site whose pages the Profile never offers to translate (SPEC, "Translate pages"). */
    private val translationOfferedFor: (SiteOrigin) -> Boolean = { true },
    /** Whether the site's cookie notices are hidden, as its Site settings or Settings say (SPEC, "Cookie notices"). */
    private val cookieNoticesHiddenFor: (SiteOrigin) -> Boolean = { false },
    /** The zoom the Tab's Profile keeps for [SiteOrigin], in percent, or null for none (SPEC, "Zoom"). */
    private val zoomFor: (SiteOrigin) -> Int? = { null },
    /** Whether the app's theme is dark, and pages darkened when they have no dark theme of their own (SPEC, "Dark pages"). */
    dark: Darkness = Darkness(),
    /** Whether the Profile darkens the site's pages, or null where its Site settings follow Settings (SPEC, "Dark pages"). */
    private val darkChoiceFor: (SiteOrigin) -> Boolean? = { null },
    /** The color of the Tab's Profile now, for the accents of Okapi's error pages (SPEC, "Error pages"). */
    private val colorOf: () -> app.jrny.browser.profile.ProfileColor? = { null },
    /** The shown page's site lost its cookies and site data in this Tab's store, by [clearSiteData]: the host it named. */
    private val onSiteDataCleared: (host: String) -> Unit = {},
    /**
     * The page opens a new window at [uri] (`target=_blank`, `window.open`). The owner makes it a
     * Tab of the same Profile with [window], and gives its session, or null to open none.
     */
    private val onNewWindow: (opener: Tab, uri: String) -> GeckoResult<GeckoSession>? = { _, _ -> null },
    /** The page asks to close its window (`window.close()`), which a page may only for a window it opened. */
    private val onCloseWindow: (Tab) -> Unit = {},
    /** The person middle-clicked or Ctrl+clicked a link to the web page at the address, to open it in a new Tab behind this one. */
    private val onOpenBehind: (Tab, address: String) -> Unit = { _, _ -> },
    /**
     * Non-null for a Tab made for a window another Tab's page opens at this address: the engine
     * opens its session and loads the page itself.
     */
    window: String? = null,
    /** How pages see their window (`display-mode`), as GeckoSessionSettings names it, or null for a browser's (SPEC, "Web apps"). */
    private val displayMode: Int? = null,
    /** The engine described the Tab's page and its Back and Forward pages anew, as [sessionState]. */
    private val onSessionState: (GeckoSession.SessionState) -> Unit = {},
    /**
     * Which of these addresses the Tab's Profile has in its history, for the color of a visited
     * link. Without one, as for a Private Tab, no link shows as visited.
     */
    private val visitedOf: (suspend (List<String>) -> Set<String>)? = null,
    /**
     * The one `content:` address of a file another app opened in Okapi (SPEC, "Files from other
     * apps"), or null for a web page's Tab. Such a Tab loads that address only, and no frame: a
     * web link the person taps goes to [onFileLink], and anything else the file asks for is dropped.
     */
    private val localFile: String? = null,
    private val onFileLink: (address: String) -> Unit = {},
) {
    private val runtime = Engine.runtime(context)
    private val main = Handler(Looper.getMainLooper())

    /** Work for the Tab's page that waits on it, such as scrolling a restored page back. Ends with the Tab. */
    private val scope = MainScope()

    /** Whether pages are shown dark. It reaches the page that is open at once. */
    var dark: Darkness = dark
        set(value) {
            val newTheme = value.theme != field.theme
            field = value
            bridge.darkChanged()
            // The error page is made in the app's colors: made again in the new ones, here, with
            // no request to the site. Reload still asks the site (see reload).
            val failed = url
            val kind = loadError
            if (newTheme && loadFailed && kind != null && failed != null) {
                val page = ErrorPages.page(context, failed, kind, value.theme, colorOf(), certificateDetails = refusedCertificate != null, wasSecure = failedWasSecure)
                session.load(GeckoSession.Loader().uri(page).flags(GeckoSession.LOAD_FLAGS_FORCE_ALLOW_DATA_URI or GeckoSession.LOAD_FLAGS_REPLACE_HISTORY))
            }
        }

    /** The Desktop site choices a Private Tab made: it keeps them only here. A normal Tab follows its Profile's. */
    private val desktopHere = mutableMapOf<SiteOrigin, Boolean>()

    /** True while the Tab asks the shown page's site for its desktop version. */
    var desktopSite by mutableStateOf(false)
        private set

    /** False once the person let the shown page's site load fingerprinters and cryptominers (SPEC, "Fingerprinters and cryptominers"). */
    var blocksFingerprinters by mutableStateOf(true)
        private set

    /** The engine's exception for the shown page's site, which it hands over with each page; null before one. */
    private var trackingException: PermissionDelegate.ContentPermission? = null

    /**
     * Blocks the engine's list of fingerprinters and cryptominers on the shown page's site, or
     * lets them load there, in this Tab's store, and loads the page again. The engine keeps the
     * exception, in memory only for a Private Tab.
     */
    fun blockFingerprinters(on: Boolean) {
        val exception = trackingException ?: return
        val value = if (on) PermissionDelegate.ContentPermission.VALUE_DENY else PermissionDelegate.ContentPermission.VALUE_ALLOW
        TrackingExceptions.forSite(exception).forEach { runtime.storageController.setPermission(it, value) }
        blocksFingerprinters = on
        reload()
    }

    /**
     * Asks [origin] for its desktop version, or its mobile one, from now on in this Tab only: a
     * Private Tab's choice (SPEC, "Desktop site"). A normal Tab follows its Profile's choices,
     * which the owner keeps, and hears of them through [desktopChoicesChanged].
     */
    fun setDesktopSite(origin: SiteOrigin, on: Boolean) {
        desktopHere[origin] = on
        desktopChoicesChanged()
    }

    /**
     * The site's choice may have changed (it was set, reset, or has just been read at start): the
     * page loads again as its site wants it now, if that isn't how it was loaded.
     */
    fun desktopChoicesChanged() {
        val shown = url ?: return
        val desktop = wantsDesktop(SiteOrigin.of(shown))
        if (desktop == desktopSite && isDesktop(session) == desktop) return
        applyMode(session, desktop)
        if (!crashed && WebAddress.isWebAddress(shown)) session.reload()
    }

    /** A Private Tab's own zoom choices, which it keeps to itself until it closes (SPEC, "Zoom"). */
    private val zoomHere = mutableMapOf<SiteOrigin, Int>()

    /** The zoom of the shown page's site, in percent (SPEC, "Zoom"). */
    var zoom by mutableIntStateOf(Zoom.DEFAULT)
        private set

    private fun wantsZoom(origin: SiteOrigin?): Int = origin?.let { zoomHere[it] ?: zoomFor(it) } ?: Zoom.DEFAULT

    /** Zooms [origin] to [percent] in this Tab only: a Private Tab's choice. A normal Tab follows its Profile's. */
    fun setZoom(origin: SiteOrigin, percent: Int) {
        zoomHere[origin] = percent
        zoomChoicesChanged()
    }

    /** The site's zoom may have changed: the shown page takes it at once, without loading again. */
    fun zoomChoicesChanged() {
        val wanted = wantsZoom(SiteOrigin.of(loadedUrl ?: return))
        if (wanted == zoom) return
        zoom = wanted
        bridge.zoom(wanted)
    }

    /** The Profile's Site settings changed "Darken pages without a dark theme": the shown page follows at once. */
    fun darkChoicesChanged() = bridge.darkChanged()

    /** Settings or the Profile's Site settings changed "Hide cookie notices": the shown page follows at once. */
    fun cookieChoicesChanged() {
        val origin = SiteOrigin.of(loadedUrl ?: return) ?: return
        bridge.hideCookieNotices(cookieNoticesHiddenFor(origin))
    }

    private fun wantsDesktop(origin: SiteOrigin?): Boolean = origin != null && (desktopHere[origin] ?: desktopFor(origin))

    private fun isDesktop(of: GeckoSession) = of.settings.userAgentMode == GeckoSessionSettings.USER_AGENT_MODE_DESKTOP

    /**
     * The Profile blocked or allowed scripts on a site: the shown page loads again when its
     * scripts should run and don't, or the other way round.
     */
    fun scriptChoicesChanged() {
        val shown = url ?: return
        if (!WebAddress.isWebAddress(shown)) return
        val allow = !scriptsBlockedFor(SiteOrigin.of(shown) ?: return)
        if (session.settings.allowJavascript == allow) return
        session.settings.allowJavascript = allow
        if (!crashed) session.reload()
    }

    /** Lets the scripts of the page at [address] run in [of], unless its Profile blocked them for its site, from the next load on. */
    private fun applyScripts(of: GeckoSession, address: String?) {
        val origin = address?.takeIf(WebAddress::isWebAddress)?.let(SiteOrigin::of)
        val allow = origin == null || !scriptsBlockedFor(origin)
        if (of.settings.allowJavascript != allow) of.settings.allowJavascript = allow
    }

    /** Asks for desktop pages, with a desktop user agent and width, or mobile ones, from the next load on. */
    private fun applyMode(of: GeckoSession, desktop: Boolean) {
        if (of == session) desktopSite = desktop
        if (isDesktop(of) == desktop) return
        of.settings.userAgentMode = if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        of.settings.viewportMode = if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
    }

    /** Find in page, in whichever session shows the Tab's page, Reader view's while it shows (SPEC, "Find in page"). */
    val findInPage = FindInPage { reader?.session ?: session }

    /** Reader view of the shown page, while it shows over the page (SPEC, "Reader view"). */
    var reader: ReaderView? by mutableStateOf(null)
        private set

    /** The shown page's languages and its translation (SPEC, "Translate pages"). */
    val translation = PageTranslation({ session }, offers = { SiteOrigin.of(url ?: "")?.let(translationOfferedFor) ?: true })

    /** True while the shown page looks like an article, so Reader view can show it. */
    var readerable by mutableStateOf(false)
        private set

    /**
     * Shows the page's article in Reader view, with [look], over the page, then runs [opened].
     * [failed] runs when the page turns out to have none. The address stays the page's.
     */
    fun openReader(look: ReaderLook, opened: () -> Unit = {}, failed: () -> Unit) {
        val address = loadedUrl?.takeIf { it == url && !loadFailed && !pageStarting && WebAddress.isWebAddress(it) } ?: return failed()
        val page = bridge
        scope.launch {
            val article = page.article()?.let(Article::parse)
            // The page may have moved on meanwhile: the article is only for the page it came from.
            if (page != bridge || loadedUrl != address || url != address || pageStarting || reader != null) return@launch
            if (article == null) return@launch failed()
            reader = ReaderView.open(runtime, profile, address, article, look) { link ->
                // A link in the article loads in the Tab, without its tracking parameters, its
                // address shown once its page arrives, as a link on the page would.
                main.post {
                    closeReader()
                    val clean = TrackingParameters.strip(link)
                    start(clean, shown = false) { loadInto(session, clean) }
                }
            }
            opened()
        }
    }

    /** Listen reading Reader view's article aloud, while it does (SPEC, "Listen"). */
    var listen: Listen? by mutableStateOf(null)
        private set

    /**
     * Reads the page's article aloud at [rate] percent, in Reader view, which opens with [look]
     * first. [failed] runs when the page has no article to read. Never in a Private Tab: the
     * text goes to the device's speech app, another app.
     */
    fun listen(look: ReaderLook, rate: Int, failed: () -> Unit) {
        if (profile.isPrivate) return
        val shown = reader ?: return openReader(look, opened = { listen(look, rate, failed) }, failed = failed)
        val article = shown.article ?: return failed()
        val said = article.spoken().takeIf { it.isNotEmpty() } ?: return failed()
        stopListening()
        // One sound at a time: the page's pauses, and gets its controls back once Listen ends.
        held = media?.takeIf { it.controls is EngineMedia }
        held?.controls?.pause()
        val language = article.lang.takeIf(String::isNotBlank) ?: translation.status?.page
        val started = Listen.start(context, language?.let(java.util.Locale::forLanguageTag) ?: java.util.Locale.getDefault(), said, rate) { id ->
            reader?.takeIf { it === shown }?.mark(id)
        }
        started.onChanged = { if (listen === started) MediaPlayback.changed(context, this) }
        listen = started
        media = started.media
    }

    /** The page's own media while Listen holds the controls, kept up to date for when Listen ends. */
    private var held: PageMedia? = null

    /** Listen stops, and the page's own media, if any, takes the notification back. */
    fun stopListening() {
        val shown = listen ?: return
        listen = null
        shown.end()
        reader?.unmark()
        if (media !== shown.media) return
        media = held.also { held = null }
        MediaPlayback.changed(context, this)
    }

    /**
     * The shown page's article, as Reader view shows it, for the reading list to keep: null
     * unless [address] is the page loaded now and it looks like an article.
     */
    suspend fun articleOf(address: String): Article? {
        reader?.takeIf { it.address == address }?.let { return it.article }
        if (!readerable || loadedUrl != address || url != address || loadFailed || pageStarting) return null
        val page = bridge
        val article = page.article()?.let(Article::parse)
        return article?.takeIf { page == bridge && loadedUrl == address && url == address && !pageStarting }
    }

    /**
     * Shows [article], the reading list's copy of [address], in Reader view over the error page
     * of [address], which didn't load, with [note] above it (SPEC, "Reading list").
     */
    fun showCopy(address: String, article: Article, look: ReaderLook, note: String) {
        if (!loadFailed || url != address || reader != null) return
        reader = ReaderView.open(runtime, profile, address, article, look, note) { link ->
            main.post {
                closeReader()
                val clean = TrackingParameters.strip(link)
                start(clean, shown = false) { loadInto(session, clean) }
            }
        }
        titleFromCopy(article.title)
    }

    /** The Tab is named as the copy it shows of a page that didn't load, not as its error page. */
    private fun titleFromCopy(copied: String) {
        if (copied.isBlank()) return
        title = copied
        onPageChanged(this)
    }

    /**
     * The shown page as it is shown, for "Save page" (SPEC, "Saved pages"): its address and
     * `save.js`'s copy, at most [maxChars] characters with its style and pictures. Null unless a
     * web page has loaded and stays, and never in a Private Tab.
     */
    suspend fun savePage(maxChars: Int): Pair<String, String>? {
        if (profile.isPrivate) return null
        val address = loadedUrl?.takeIf { it == url && !loadFailed && !pageStarting && WebAddress.isWebAddress(it) } ?: return null
        val page = bridge
        val copy = page.savePage(maxChars) ?: return null
        return (address to copy).takeIf { page == bridge && loadedUrl == address && url == address && !pageStarting }
    }

    /**
     * Shows [page], saved of [address], over the error page of [address], which didn't load, with
     * [note] above it (SPEC, "Saved pages"). A link the person taps loads in the Tab.
     */
    fun showSavedPage(address: String, page: app.jrny.browser.library.SavedPage, look: ReaderLook, note: String) {
        if (!loadFailed || url != address || reader != null || profile.isPrivate) return
        reader = ReaderView.openSaved(runtime, profile, address, page, look, note) { link ->
            main.post {
                closeReader()
                val clean = TrackingParameters.strip(link)
                start(clean, shown = false) { loadInto(session, clean) }
            }
        }
        titleFromCopy(page.title)
    }

    /** Closes Reader view, which shows the page beneath as it was. */
    fun closeReader() {
        stopListening()
        val shown = reader ?: return
        reader = null
        findInPage.close()
        shown.close()
    }

    /** What the page's own scripts ask the person: an alert, a question, a list to choose from. */
    var prompt: PagePrompt? by mutableStateOf(null)
        private set

    /** The shown [prompt] has been answered. */
    fun closePrompt() {
        prompt = null
    }

    /** Counts the page's alerts and questions, so a page can't trap the person in them (SPEC, "Page dialogs"). */
    private val dialogGuard = DialogGuard(SystemClock::elapsedRealtime)

    /** Talks to the page's content script: its icon, dark pages, files it can fetch. */
    private var bridge: PageBridge = newBridge()

    /**
     * The session showing this Tab. It is replaced with a new one if its content process dies, so
     * observe it rather than keeping a reference.
     */
    var session: GeckoSession by mutableStateOf(newPageSession())
        private set

    /**
     * True for a Tab made for a window its opener's page opened, until the person goes back past
     * its first page: Back then closes it, and its opener shows again.
     */
    val isWindow: Boolean = window != null

    /** True while the engine is still opening a [window]'s session, which can't be shown before. */
    var opening by mutableStateOf(window != null)
        private set

    /**
     * Listens to the window's page once the engine has opened its session, which happens only
     * after the session was handed over. A window that never opens closes, unless its Tab
     * already has.
     */
    private fun attachWhenOpen(left: Int) {
        if (!scope.isActive) return
        if (session.isOpen) {
            bridge.attach(session)
            opening = false
        } else if (left > 0) {
            main.postDelayed({ attachWhenOpen(left - 1) }, WINDOW_OPEN_POLL_MS)
        } else {
            onCloseWindow(this)
        }
    }

    /** Closes the Tab of a window, as its page's `window.close()` would. */
    fun closeWindow() = onCloseWindow(this)

    /**
     * A file the page offers for download, until the person has answered. Only the response's
     * headers have arrived: nothing of the file is read before they agree.
     */
    var download: DownloadRequest? by mutableStateOf(null)
        private set

    /**
     * What a site asked for and the person must answer, or, when [PermissionAsk.decided], only
     * Android's permission is left to check. Shown by the owner with [showPermissionAsk].
     */
    var permissionAsk: PermissionAsk? by mutableStateOf(null)
        private set

    /**
     * True when the person opened a device on their own network that Android doesn't let Okapi
     * reach yet ([LocalNetwork]): the owner asks Android, then loads the page again.
     */
    var localNetworkAsk by mutableStateOf(false)

    /** The page's file field waits for files, until [answerFileChooser]. */
    var fileChooser: FileChooserAsk? by mutableStateOf(null)
        private set

    /** A site embedded in the page asks to use its cookies there, until [closeStorageAccess]. */
    var storageAccess: StorageAccessAsk? by mutableStateOf(null)
        private set

    /** The [storageAccess] ask has been answered. */
    fun closeStorageAccess() {
        storageAccess = null
    }

    /** A site asks for a username and password before it sends the page, until [closeHttpAuth]. */
    var httpAuth: HttpAuthAsk? by mutableStateOf(null)
        private set

    /** A script of the page runs so long that the page stopped responding, until [closeSlowScript]. */
    var slowScript: SlowScriptAsk? by mutableStateOf(null)
        private set

    /** The [slowScript] ask has been answered. */
    fun closeSlowScript() {
        slowScript = null
    }

    /**
     * A site asks for a certificate that identifies the person, until [closeClientCertificate].
     * It waits for the Tab to be shown, and for any other question to close: only then does
     * Android's chooser open. The engine takes any answer, even one the person never gave, as the
     * site's for the rest of the app's run, so an ask is never dismissed for them.
     */
    var clientCertificate: ClientCertificateAsk? by mutableStateOf(null)
        private set

    /** Asks of other sites that came while [clientCertificate] was open, in order. */
    private val laterCertificates = ArrayDeque<ClientCertificateAsk>()

    /**
     * The [clientCertificate] ask has been answered: the next site's ask, if any, comes. A refusal
     * refuses the others waiting too, so a page that asks for many hosts opens the chooser no
     * more than once after the person said no.
     */
    fun closeClientCertificate() {
        if (clientCertificate?.refused == true) {
            laterCertificates.forEach { it.choose(null) }
            laterCertificates.clear()
        }
        clientCertificate = laterCertificates.removeFirstOrNull()
    }

    /** The page shows a video fullscreen, until [exitFullscreen] or the page ends it. */
    var fullscreen: FullscreenVideo? by mutableStateOf(null)
        private set

    /**
     * What the page plays, while the engine's media session for it is active, for the media
     * notification and picture-in-picture (SPEC, "Media playback").
     */
    var media: PageMedia? by mutableStateOf(null)
        private set

    /** The camera and microphone the shown page records with now (SPEC, "Camera and microphone"). */
    var recording: Set<RecordingDevice> by mutableStateOf(emptySet())
        private set

    /** Sites whose next ask in this Tab goes to the person even when allowed, since "Stop" ended their recording. */
    private val askAgain = mutableSetOf<SiteOrigin>()

    private fun record(devices: Set<RecordingDevice>) {
        if (devices == recording) return
        recording = devices
        Recording.changed(context, this)
    }

    /**
     * Ends the shown page's recording: the page loads again, which ends every capture it holds,
     * and its site asks the person before it records again, even when its Profile allows it.
     */
    fun stopRecording() {
        if (recording.isEmpty()) return
        SiteOrigin.of(loadedUrl)?.let {
            allowedOnce.remove(it)
            askAgain += it
        }
        record(emptySet())
        reload()
    }

    /** True once for a site whose recording "Stop" ended: its next ask goes to the person. */
    fun takeAskAgain(origin: SiteOrigin): Boolean = askAgain.remove(origin)

    /**
     * The pop-up the shown page last opened without a tap, which stayed blocked, offered under the
     * page until the person answers it or the page goes (SPEC, "New windows").
     */
    var blockedPopup: BlockedPopup? by mutableStateOf(null)
        private set

    /**
     * True once Autoplay kept the shown page's media from playing by itself, until another page
     * starts: the address field marks it, with the way to the site's Autoplay choice.
     */
    var autoplayBlocked by mutableStateOf(false)
        private set

    /**
     * True once the shown page sent a sign-in form, as the engine saw it, until the window reads
     * it ([takeSignIn]). Okapi keeps no passwords, so the window may say that nothing saves it.
     * Nothing of the sign-in or its site is kept. Never in a Private Tab.
     */
    var signedIn by mutableStateOf(false)
        private set

    /** Whether the page sent a sign-in form since the last call, and forgets it. */
    fun takeSignIn(): Boolean = signedIn.also { signedIn = false }

    /** True once the person dismissed [blockedPopup]: the page's next pop-ups stay blocked without a notice. */
    private var popupNoticeDismissed = false

    /**
     * The site of the shown page while its sign-in field offers a passkey, which Okapi can't use:
     * told under the page until the person dismisses it or the page goes (SPEC, "Passkeys").
     * The site is the one the engine shows, never one the page names.
     */
    var passkeyNotice: SiteOrigin? by mutableStateOf(null)
        private set

    /** The sites whose passkey notice the person dismissed in this Tab, kept in memory only. */
    private val passkeyNoticeDismissed = mutableSetOf<SiteOrigin>()

    fun dismissPasskeyNotice() {
        passkeyNotice?.let(passkeyNoticeDismissed::add)
        passkeyNotice = null
    }

    private fun passkeyFieldEntered() {
        val origin = SiteOrigin.of(loadedUrl ?: return) ?: return
        if (origin !in passkeyNoticeDismissed) passkeyNotice = origin
    }

    /** The person dismissed [blockedPopup]: it stays blocked. */
    fun dismissBlockedPopup() = answerBlockedPopup(open = false)

    /** "Show" on [blockedPopup]: the engine opens it as the page asked, as a new window (SPEC, "New windows"). */
    fun showBlockedPopup() = answerBlockedPopup(open = true)

    private fun answerBlockedPopup(open: Boolean) {
        val popup = blockedPopup ?: return
        blockedPopup = null
        popupNoticeDismissed = true
        popup.answer(open)
    }

    /** The page's media ended, or the page did: the notification goes. */
    private fun endMedia() {
        held = null
        if (media == null) return
        media = null
        MediaPlayback.changed(context, this)
    }

    /**
     * A link to another app the page opened, offered under the page with "Open" until the person
     * answers or the page moves on (SPEC, "Links to other apps").
     */
    var handoff: AppLink? by mutableStateOf(null)
        private set

    fun offerHandoff(link: AppLink) {
        handoff = link
    }

    /** The page that opened the offered link: only another page's start ends the offer. */
    private var handoffPage: String? = null

    /** For an app offered for a web link, its site: the offer stays while the Tab shows that site. */
    private var handoffSite: String? = null

    /**
     * A tapped link to another site that an app opens, such as a video site's own app: the page
     * loads in the Tab, and the bar under it offers the app (SPEC, "Links to other apps").
     */
    private fun offerAppFor(address: String) {
        val site = siteOf(address)
        if (site.isEmpty() || site == siteOf(loadedUrl)) return
        val link = AppLink.forWeb(context, address) ?: return
        handoffPage = address
        handoffSite = site
        offerHandoff(link)
    }

    private fun siteOf(url: String?): String = WebAddress.splitAtRegistrableDomain(WebAddress.hostOf(url)).second

    fun dismissHandoff() {
        handoff = null
    }

    /** A link or an image the person is holding on the page, for its menu (SPEC, "Link and image menu"). */
    var pressed: PressedItem? by mutableStateOf(null)
        private set

    fun dismissPressed() {
        pressed = null
    }

    /**
     * Offers the file at [url] for download, as if the page had: the person agrees first. Used for
     * "Save image": the image is then fetched from the page, as the page would fetch it.
     */
    fun offerFile(url: String, mimeType: String = "") {
        val name = DownloadRequest.fileName(URLUtil.guessFileName(url, null, mimeType.ifBlank { null }), mimeType)
        val page = loadedUrl?.takeIf { WebAddress.isWebAddress(it) }?.substringBefore('#')
        download?.let(::discard)
        download = DownloadRequest(url, name, mimeType, -1, page, DownloadSource.FromPage)
    }

    /**
     * Runs [script] in the page's content script world, which sees the page's DOM, and gives its
     * result as JSON, or null when there is no page. Debug builds only, for tests. Call it on the
     * main thread.
     */
    suspend fun evaluate(script: String): String? = bridge.evaluate(script)

    /** Fetches [url] as the page would, with the Tab's Profile, or null when it can't be had. */
    suspend fun fetchFromPage(url: String): PageFile? = bridge.fetch(url)

    /**
     * The site's own search engine, read from the OpenSearch description its page names, fetched
     * as the page would, or null when it names none Okapi can search with (SPEC, "Browsing features").
     */
    suspend fun ownSearch(): app.jrny.browser.settings.CustomSearch? {
        val page = url?.takeIf { WebAddress.isWebAddress(it) } ?: return null
        val described = bridge.searchDescription()?.first?.takeIf { WebAddress.isWebAddress(it) } ?: return null
        val file = bridge.fetch(described, app.jrny.browser.settings.OpenSearch.MAX_BYTES) ?: return null
        return app.jrny.browser.settings.OpenSearch.parse(file.bytes, described, page)
    }

    /** The whole page's width and height in device pixels, or null when there is no page. */
    suspend fun pageSize(): Pair<Long, Long>? = bridge.pageSize()

    /**
     * The name of the search engine the page names as its own, "" when its link gives none, or
     * null when it names none. Only the page is asked.
     */
    suspend fun ownSearchName(): String? = bridge.searchDescription()?.second?.let(app.jrny.browser.settings.OpenSearch::cleanName)

    /** What the page asked with, so it can withdraw [permissionAsk]. */
    private var permissionSource: Any? = null

    /**
     * What sites were allowed once, for this Tab only (SPEC, "Site permissions and Site
     * settings"). It goes when the page leaves the site, and with the Tab.
     */
    private val allowedOnce = mutableMapOf<SiteOrigin, MutableSet<SiteSetting>>()

    /** The site of the last page that started, for [allowedOnce]. */
    private var pageOrigin: SiteOrigin? = null

    /** Lets [origin] use [settings] until the page leaves the site or the Tab closes. */
    fun allowOnce(origin: SiteOrigin, settings: Set<SiteSetting>) {
        allowedOnce.getOrPut(origin) { mutableSetOf() } += settings
    }

    fun isAllowedOnce(origin: SiteOrigin, setting: SiteSetting): Boolean = allowedOnce[origin]?.contains(setting) == true

    /** Shows [ask] for the person to answer, unless the page withdrew it meanwhile. */
    fun showPermissionAsk(ask: PermissionAsk) {
        if (ask.open) permissionAsk = ask
    }

    /** Refuses [ask], allows it without a question, or shows it, as [answer] says ([app.jrny.browser.site.answerOf]). */
    fun settlePermissionAsk(ask: PermissionAsk, answer: app.jrny.browser.site.AskAnswer) = when (answer) {
        app.jrny.browser.site.AskAnswer.Refuse -> {
            ask.deny()
            closePermissionAsk()
        }
        app.jrny.browser.site.AskAnswer.Allow -> showPermissionAsk(ask.asDecided())
        app.jrny.browser.site.AskAnswer.Ask -> showPermissionAsk(ask)
    }

    /** The shown [permissionAsk] has been answered. */
    fun closePermissionAsk() {
        permissionAsk = null
        permissionSource = null
        pendingAsk = null
    }

    /**
     * The ask the owner is deciding, from when the page made it until it is answered or shown. It
     * holds the Tab's one place for an ask while the owner reads the Profile's Site settings, so a
     * second ask meanwhile is refused.
     */
    private var pendingAsk: PermissionAsk? = null

    /**
     * Hands [files] to the page's file field, or none when the person cancelled. A file shared by
     * another app is copied first, off the main thread, so the page gets it a moment later.
     */
    fun answerFileChooser(files: List<Uri>?) {
        val ask = fileChooser ?: return
        fileChooser = null
        // Cancelling can't wait: it is also how a closing Tab answers, after its scope has ended.
        if (files.isNullOrEmpty()) ask.cancel() else scope.launch { handedFiles += ask.answer(files).map { pageStarts to it } }
    }

    /**
     * The files handed to the Tab's pages (SPEC, "File upload"), each with the [pageStarts] count of
     * the page it went to. Once a later page has loaded, that page's form has been sent, and its
     * files go; the rest go with the Tab.
     */
    private val handedFiles = mutableListOf<Pair<Int, java.io.File>>()
    private var pageStarts = 0

    private fun deleteHandedFiles(all: Boolean) {
        val done = handedFiles.filter { all || it.first < pageStarts }
        if (done.isEmpty()) return
        handedFiles -= done.toSet()
        val files = done.map { it.second }
        Thread { UploadFiles.delete(context, files) }.start()
    }

    /** The [httpAuth] ask has been answered. */
    fun closeHttpAuth() {
        httpAuth = null
    }

    /** Ends [fullscreen]: the video goes back into its page. */
    fun exitFullscreen() {
        val video = fullscreen ?: return
        fullscreen = null
        video.end()
    }

    /** Tells what the page shows fullscreen, or null when the page doesn't answer. */
    suspend fun measureFullscreen(): FullscreenContent? = bridge.measureFullscreen()

    /**
     * True while the Tab shows something the person must answer, or is about to: a page dialog, a
     * site's ask, a sign-in, a file field or a download offer. One shows at a time (SPEC, "Page
     * dialogs"), so anything else the page asks meanwhile is refused.
     */
    private val asking: Boolean
        get() = otherAsk || clientCertificate != null

    /** True while a question other than [clientCertificate] shows: Android's chooser waits for it to close. */
    val otherAsk: Boolean
        get() = prompt != null || permissionAsk != null || pendingAsk?.open == true || storageAccess != null || fileChooser != null || httpAuth != null ||
            download != null || slowScript != null

    /** Refuses or drops whatever the page is waiting on, when the page or the Tab goes away. */
    private fun endAsks() {
        permissionAsk?.deny()
        pendingAsk?.deny()
        closePermissionAsk()
        storageAccess?.answer(allow = false)
        closeStorageAccess()
        answerFileChooser(null)
        httpAuth?.cancel()
        closeHttpAuth()
        slowScript?.stop()
        closeSlowScript()
        laterCertificates.forEach { it.drop() }
        laterCertificates.clear()
        clientCertificate?.drop()
        closeClientCertificate()
        prompt?.dismiss()
        prompt = null
        exitFullscreen()
        handoff = null
        pressed = null
        dismissBlockedPopup()
    }

    /**
     * The address of the page on screen, or null before anything has loaded. Only a load the
     * person asked for, with [load] or [restore], shows its address before its page arrives: a
     * load the page starts never does, so a page can't put another site's address over its own
     * content (SPEC, "Tabs").
     */
    var url: String? by mutableStateOf(null)
        private set
    var title by mutableStateOf("")
        private set
    var isLoading by mutableStateOf(false)
        private set
    /** Load progress from 0 to 100. */
    var progress by mutableIntStateOf(0)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canGoForward by mutableStateOf(false)
        private set
    /** True after the page's content process crashed. [reload] loads the page again. */
    var crashed by mutableStateOf(false)
        private set
    /** How the shown page came over the network, or null until the engine says (SPEC, "Connection security"). */
    var security: PageSecurity? by mutableStateOf(null)
        private set

    /** True while a field of the shown page has the keyboard's focus, so the Rail can name the site typed into (SPEC, "Sidebar"). */
    var typing by mutableStateOf(false)
        private set

    /**
     * True while the Tab's page waits for uBlock Origin at the first start after the install,
     * a few seconds on most devices: the page's progress bar runs meanwhile (ContentBlockerStart).
     */
    var waitsForContentBlocker by mutableStateOf(false)
        private set

    /** The load that waits for uBlock Origin, which [loadWithoutContentBlocker] lets go. */
    private var heldByContentBlocker: GeckoResult<AllowOrDeny>? = null

    /** True once the person closed the bar that says the page waits, until another load waits. */
    var contentBlockerNoteClosed by mutableStateOf(false)

    /** Loads the waiting page now, before uBlock Origin runs: the person chose it, on the bar that says so. */
    fun loadWithoutContentBlocker() {
        val held = heldByContentBlocker ?: return
        loadsWithoutContentBlocker = true
        ContentBlockerStart.letGo(held)
    }

    /** True from [loadWithoutContentBlocker] until the next load that isn't a redirect: the load's redirects go on unheld too. */
    private var loadsWithoutContentBlocker = false

    /**
     * The shown page's password field, for the warning on a page that isn't secure (SPEC,
     * "Connection security"). The page's focused field stays focused when the page loses the
     * keyboard, so it is typed in only while the page has the keyboard too.
     */
    val passwordField: PasswordField
        get() = reportedPasswordField.let { if (it == PasswordField.Typing && !typing) PasswordField.Present else it }
    private var reportedPasswordField by mutableStateOf(PasswordField.None)

    /** The web app the page's manifest describes, when it asks for a window of its own, or null (SPEC, "Web apps"). */
    var webApp: app.jrny.browser.window.WebApp? by mutableStateOf(null)
        private set

    /**
     * True after Android ended the page's content process to free memory, until the Tab is shown
     * again ([showing]): nothing went wrong with the page, so it then loads again by itself.
     */
    var killed = false
        private set

    /** When [showing] last loaded a page again by itself, on the clock of [SystemClock.elapsedRealtime]. */
    private var revivedAt: Long? = null

    /**
     * The Tab is on screen. A page whose content process Android ended meanwhile loads again,
     * with its Back and Forward pages and scrolled to where it was, as when the person reloads
     * after a crash.
     */
    fun showing() {
        if (!killed) return
        killed = false
        revivedAt = SystemClock.elapsedRealtime()
        url?.let { restore(it, title, restoreScrollY, sessionState) }
    }

    /** The page's own title, or null when it has none (or only repeats the address). */
    val pageTitle: String? get() = pageTitle(title, url)

    /** The site's host for display, without a leading `www.`, or empty for a non-web page. */
    val displayHost: String get() = displayHost(url)

    /** How far the page is scrolled down, in pixels, as GeckoView last said. */
    private var pageScrollY = 0

    /**
     * The page's vertical scroll position, in pixels, to save with the Tab. While a restored page
     * is still loading, or waits for a reload after a crash, it's the position the page goes back
     * to, so saving the Tab in that moment doesn't lose it.
     */
    val scrollY: Int
        get() = if (restoreScrollY > 0) restoreScrollY else pageScrollY

    /** Where to scroll once the page being restored has loaded and is laid out, or 0. */
    private var restoreScrollY = 0

    /** True once the restored page has loaded. The restore ends when the next page starts. */
    private var restoreDone = false

    /** True from [restore] until the restored page has loaded: that load is not a new visit. */
    private var restoring = false

    /**
     * The saved title of the page being restored. The page's own title replaces it on screen, and
     * it comes back if the page fails to load.
     */
    private var restoringTitle: String? = null

    /** True once the page's own load failed, while Okapi's error page shows in its place. */
    private var loadFailed = false

    /** The address of the page that started last, and whether its load stopped without a page. */
    private var startedUrl: String? = null
    private var startedFailed = false

    /**
     * The page before [startedUrl], if its load stopped without a page. The engine can report that
     * failure after the next page started, and an error page for it would take that page's place.
     */
    private var supersededUrl: String? = null

    /** The page that was on its way when the person asked for another one. */
    private var outrunUrl: String? = null

    /**
     * The pages the person asked for that hadn't arrived when they asked for the next one. The
     * engine can still bring one, once it has moved the page to a process of its own site, and it
     * then drops the next one. Empty once a page arrives, or the last one asked for brings none.
     */
    private var overtaken: Set<String> = emptySet()

    /**
     * The loads the person's next one stops, each until its stop is told. Each keeps the address
     * the person asked for only once: a page that starts the same load again and again can't keep
     * that address over its own content.
     */
    private var stopsToCome: Set<String> = emptySet()

    /** The one of these addresses that names the page [uri]. The engine ends a bare host's address with a slash. */
    private fun Set<String>.naming(uri: String?) = uri?.let { page -> firstOrNull { it.removeSuffix("/") == page.removeSuffix("/") } }

    /**
     * The page the person asked for that the engine may drop: it can stop the page on its way as
     * it reports the failure of the one before. If the load then ends with no page, it goes again.
     */
    private var mayDrop: String? = null

    /** The address whose load failed, while [loadFailed]: another address that arrives ends the failure. */
    private var failedUrl: String? = null

    /** The page's failure is over: a new load starts, or Back or Forward shows a kept page. */
    private fun clearFailure() {
        loadFailed = false
        failedUrl = null
        loadError = null
        refusedCertificate = null
        certificateAsk = null
        dangerousSite = null
        dangerAsk = null
        clearDataAsk = false
    }

    /**
     * The title the back-forward list keeps for [address], at the entry shown now or the one Back
     * or Forward goes to, whichever the engine has reported last.
     */
    private fun keptTitle(address: String): String? {
        val list = history ?: return null
        return listOf(list.currentIndex, list.currentIndex + historyStepDirection)
            .mapNotNull { list.getOrNull(it) }
            .firstOrNull { it.uri == address }?.title?.takeIf { it.isNotBlank() }
    }

    /** Why the shown page failed to load, while Okapi's error page shows in its place, or null (SPEC, "Error pages"). */
    var loadError: ErrorPages.Kind? by mutableStateOf(null)
        private set

    /**
     * The certificate the engine refused for the failed page, while its error page shows: its
     * error page then offers "Details", which says what is wrong with it, and, for a device of the
     * person's own ([CertificateExceptions.local]), is the first of two steps past it. Null otherwise.
     */
    private var refusedCertificate: RefusedPage? = null

    /**
     * What is wrong with the refused certificate, shown after "Details" on the error page, with
     * "Continue" as the second step (SPEC, "Error pages"). Only Okapi's own error page, in the
     * Tab's own session, opens it, and only the person's tap on "Continue" lets the site through.
     */
    var certificateAsk: RefusedCertificate? by mutableStateOf(null)
        private set

    /**
     * "Details" on the error page of a refused certificate: the engine reads the certificate the
     * site shows, and the Tab shows what is wrong with it. Nothing shows for a site that keeps
     * to HTTPS only (HSTS) or whose error the engine never lets through.
     */
    internal fun showCertificateDetails() {
        val refused = refusedCertificate?.takeIf { loadFailed } ?: return
        CertificateExceptions.inspect(profile, refused.host, refused.port) { found ->
            if (found != null && loadFailed && refusedCertificate === refused) {
                certificateAsk = RefusedCertificate(refused.url, refused.host, refused.port, found.certificate, found.category, found.code, found.canContinue)
            }
        }
    }

    fun closeCertificateAsk() {
        certificateAsk = null
    }

    /**
     * True while "Clear cookies and site data", tapped on the page of a site that redirects in a
     * loop, asks the person to confirm (SPEC, "Error pages").
     */
    var clearDataAsk by mutableStateOf(false)
        private set

    fun closeClearDataAsk() {
        clearDataAsk = false
    }

    /** Whether the failed page's error page says the site was reached securely before, so a new theme keeps that text. */
    private var failedWasSecure = false

    /** The site Safe Browsing stopped, while its error page shows, or null. */
    private var dangerousSite: DangerousSite? = null

    /**
     * What Safe Browsing reports the stopped site for, shown after "Details" on its error page,
     * with "Visit anyway" as the second step (SPEC, "Error pages"). Only Okapi's own error page,
     * in the Tab's own session, opens it.
     */
    var dangerAsk: DangerousSite? by mutableStateOf(null)
        private set

    internal fun showDangerDetails() {
        dangerAsk = dangerousSite?.takeIf { loadFailed }
    }

    fun closeDangerAsk() {
        dangerAsk = null
    }

    /**
     * "Visit anyway": the stopped page loads once past Safe Browsing, in this Tab, in place of its
     * error page. Nothing is kept, so the next load of the site, here or anywhere, is checked again.
     */
    fun visitDangerousOnce() {
        val site = dangerAsk ?: return
        dangerAsk = null
        if (!loadFailed || url != site.url) return
        start(site.url) { loadInto(session, site.url, replace = true, pastSafeBrowsing = true) }
        dangerVisitLoading = site
    }

    /**
     * The site Safe Browsing reported, while the Tab shows the page "Visit anyway" opened past it,
     * or moves within that page: the address field and the connection sheet keep saying so, as
     * Chrome's address bar does (SPEC, "Error pages"). Null once another page shows.
     */
    var visitedDanger: DangerousSite? by mutableStateOf(null)
        private set

    /** The site "Visit anyway" is loading, until its page arrives. */
    private var dangerVisitLoading: DangerousSite? = null

    /** Shows the error page of [refused], as the engine would have, for a page it would let through. */
    private fun refuseCertificate(refused: RefusedPage) {
        closeReader()
        loadFailed = true
        failedUrl = refused.url
        loadError = ErrorPages.Kind.Insecure
        refusedCertificate = refused
        certificateAsk = null
        title = ""
        isLoading = false
        pageStarting = false
        url = refused.url
        security = null
        onPageChanged(this)
        val page = ErrorPages.page(context, refused.url, ErrorPages.Kind.Insecure, dark.theme, colorOf(), certificateDetails = true)
        session.load(GeckoSession.Loader().uri(page).flags(GeckoSession.LOAD_FLAGS_FORCE_ALLOW_DATA_URI))
    }

    /**
     * "Continue" after "Details": the refused certificate goes through for its host and port in
     * this Tab's store until the app's process ends, and the page loads again.
     */
    fun acceptCertificate() {
        val refused = certificateAsk?.takeIf { it.canContinue } ?: return
        certificateAsk = null
        CertificateExceptions.allow(profile, refused.host, refused.port, refused.certificate) { ok ->
            // The page takes its error page's place, so Back doesn't lead to the error page again.
            if (ok && loadFailed && url == refused.url) start(refused.url) { loadInto(session, refused.url, replace = true) }
        }
    }

    /** Loads [address] in the Tab. */
    fun load(address: String) = start(address) { loadInto(session, address) }

    /**
     * True once a page was asked to load in the Tab, so a saved page waiting for the extensions
     * (SPEC, "Extensions") doesn't replace one the person opened meanwhile.
     */
    var started = false
        private set

    /**
     * Starts the Tab on a page at [address], which [go] then loads. The address shows at once only
     * when [shown], for one the person asked for. The load is the person's unless [byPerson] is false.
     */
    private fun start(address: String, shown: Boolean = true, byPerson: Boolean = true, go: () -> Unit) {
        // A page asked for while the Tab waits out a wipe is the one it shows after.
        heldForWipe = false
        closeReader()
        applyMode(session, wantsDesktop(SiteOrigin.of(address)))
        applyScripts(session, address)
        crashed = false
        restoreScrollY = 0
        restoreDone = false
        restoring = false
        restoringTitle = null
        addressRequested = true
        val onItsWay = startedUrl.takeIf { pageStarting }
        // A load the page started itself is none the person asked for, so it never brings theirs back.
        overtaken = if (byPerson) overtaken + setOfNotNull(personLoadUri, onItsWay.takeIf { personLoadUri != null }) - address else emptySet()
        stopsToCome = if (byPerson) stopsToCome + setOfNotNull(personLoadUri, onItsWay) - address else emptySet()
        personLoadUri = address.takeIf { byPerson }
        outrunUrl = startedUrl.takeIf { isLoading && byPerson }
        loadsDecided++
        if (byPerson && LocalNetwork.blocked(context, address)) localNetworkAsk = true
        started = true
        tappedLoad = false
        if (shown) {
            url = address
            // The address shows at once: the page before's connection must not show beside it.
            security = null
        }
        onPageChanged(this)
        // A store being cleared loads nothing until the clear has ended.
        waitsForClear = true
        PageHold.after(profile) {
            waitsForClear = false
            if (!scope.isActive) return@after
            if (restoreInFlight) afterRestore = go else go()
        }
    }

    /** True while a page asked for waits for its store's clear to end ([PageHold]). */
    private var waitsForClear = false

    /**
     * True from the moment the engine is asked to bring back kept pages until the first of them
     * arrives. A load sent in that time can lose to them on Android 12, the Tab then showing the
     * kept page instead of the one asked for, so it waits in [afterRestore] until they arrive.
     */
    private var restoreInFlight = false
    private var afterRestore: (() -> Unit)? = null
    private val restoreLanded = Runnable { landRestore() }

    /** The kept pages have arrived, or never will: a load asked for meanwhile goes now. */
    private fun landRestore() {
        restoreInFlight = false
        main.removeCallbacks(restoreLanded)
        if (fromSiteOnLand) {
            fromSiteOnLand = false
            session.reload(GeckoSession.LOAD_FLAGS_BYPASS_CACHE)
        }
        val waiting = afterRestore ?: return
        afterRestore = null
        if (scope.isActive) waiting()
    }

    /**
     * Brings back a saved Tab: loads [address] and, once it has loaded, scrolls to [scrollY].
     * The page itself is never saved, so it loads afresh (SPEC, "Tabs"). The Tab keeps its saved
     * [title] until the page reports its own, so a page that fails to load doesn't lose its name.
     *
     * With [state], a [sessionState] kept in memory since the Tab was unloaded or its content
     * process ended, the Tab gets its Back and Forward pages back too, and the scroll position
     * the state holds. The engine describes the pages a moment after they load, so a state whose page
     * isn't [address] is too old, and only the address loads. A state kept on disk holds no
     * scroll position ([KeptHistory]), so [scrolls] is false for one and [scrollY] still applies.
     */
    fun restore(address: String, title: String, scrollY: Int, state: GeckoSession.SessionState? = null, scrolls: Boolean = true) {
        this.title = title
        val current = state?.takeIf { it.getOrNull(it.currentIndex)?.uri == address }
        if (current == null) {
            load(address)
        } else {
            start(address) {
                restoreInFlight = true
                main.postDelayed(restoreLanded, RESTORE_ARRIVES_MS)
                session.restoreState(current)
            }
        }
        restoring = true
        restoringTitle = title
        restoreScrollY = if (current == null || !scrolls) scrollY else 0
    }

    /** Shows a saved Tab's [title] while its kept pages are read, before [restore]. */
    fun showSavedTitle(title: String) {
        if (!started) this.title = title
    }

    /**
     * Forgets the Back and Forward pages, as clearing the history does. The page stays. The
     * engine describes the Tab anew only on a timer, so the old [sessionState] keeps only the
     * shown page now, with what was typed into it and its scroll: unloading the Tab, leaving the
     * app or [resumeAfterWipe] before must not bring back the pages the clear took.
     */
    fun purgeHistory() {
        session.purgeHistory()
        sessionState = sessionState?.let { ShownPageOnly.of(it) }
    }

    /**
     * The Tab's page and its Back and Forward pages, as the engine last described them, to bring
     * them back with [restore]. For a normal Tab, [BackForwardPages] also writes it to disk,
     * trimmed by [KeptHistory] to addresses and titles. A Private Tab's stays in memory only
     * (SPEC, "Tabs").
     */
    var sessionState: GeckoSession.SessionState? = null
        private set

    /** Back: closes Reader view while it shows, else goes to the page before. */
    fun goBack() {
        if (reader != null) return closeReader()
        if (!canGoBack) return
        historyStep = true
        historyStepDirection = -1
        session.goBack()
    }

    fun goForward() {
        if (!canGoForward) return
        historyStep = true
        historyStepDirection = 1
        session.goForward()
    }

    /**
     * The pages Back ([forward] false) or Forward goes to, nearest first, for the list a held Back
     * or Forward shows (SPEC, "Tabs"). Empty while Reader view shows, whose Back closes it.
     */
    fun historyPages(forward: Boolean): List<HistoryPage> {
        val list = history ?: return emptyList()
        if (reader != null) return emptyList()
        val current = list.currentIndex
        val indices = if (forward) (current + 1 until list.size) else (current - 1 downTo 0)
        // The blank page a new Tab starts on shows the Start Page, not a page of its own.
        return indices.filter { list[it].uri != "about:blank" }.map { HistoryPage(it, list[it].title.orEmpty(), list[it].uri) }
    }

    /** Goes to [page] of [historyPages], as that many steps of Back or Forward would. */
    fun goToHistory(page: HistoryPage) {
        val list = history ?: return
        if (page.index == list.currentIndex || page.index !in list.indices) return
        historyStep = true
        historyStepDirection = page.index - list.currentIndex
        session.gotoHistoryIndex(page.index)
    }

    /**
     * The address of the page that is loaded now. [url] can already be ahead of it, at the
     * address a load was asked for, while this page and its title are still what shows.
     */
    private var loadedUrl: String? = null

    /** True from Back or Forward until that page arrives: going back to a page isn't a new visit. */
    private var historyStep = false

    /** True from a page load starting until the new page takes over. A move within one page never sets it. */
    private var pageStarting = false

    /** True from [load] until its page arrives: the address came from the person, not from a link on the page. */
    private var addressRequested = false

    /** True from [reload] until the page arrives again. */
    private var reloading = false

    /** The page that has just stopped loading, reported as seen unless another page starts first. */
    private var pendingSeen: Runnable? = null

    /** True when the page loading next is one the person tapped a link to. */
    private var nextLoadByPerson = false

    /**
     * The address of the top-level load the person started, with a tap or an address they typed,
     * followed through its redirects until a page arrives. Only a response from that address is
     * theirs: a file a subframe or the page loads later isn't, though a tap brought the page.
     */
    private var personLoadUri: String? = null

    /**
     * Counts the loads the Tab starts and the page loads it decides. A load that waits for its
     * page's answer ([decidePage]) goes only if nothing came after it.
     */
    private var loadsDecided = 0

    /**
     * The top-level load in progress began with the person's tap on a link, followed through its
     * redirects: where it lands, an app that opens that site is offered (SPEC, "Links to other apps").
     */
    private var tappedLoad = false

    /** True while a new session loads the empty page it starts with, which no one asked for. */
    private var loadingOwnBlank = false

    /** The title the Tab had when the page now loading started, for when it turns out to be a file. */
    private var titleBeforeStart: String? = null

    /** The Tab's back/forward list, with each page's title, as GeckoView last told it. */
    private var history: GeckoSession.HistoryDelegate.HistoryList? = null

    /**
     * The title of the page Back or Forward goes to. A page that comes back from the back-forward
     * cache doesn't name itself again.
     */
    private fun historyStepTitle(): String? {
        if (!historyStep) return null
        val list = history ?: return null
        val target = list.currentIndex + historyStepDirection
        return list.getOrNull(target)?.title?.takeIf { it.isNotBlank() }
    }

    /** -1 for Back, 1 for Forward, while [historyStep]. */
    private var historyStepDirection = 0

    /**
     * Clears the cookies and site data of the shown page's site in this Tab's store only, then
     * loads the page again without them (SPEC, "Connection security"). [then] gets whether the
     * engine cleared them.
     */
    fun clearSiteData(then: (Boolean) -> Unit = {}) {
        val address = url?.takeIf(WebAddress::isWebAddress) ?: return then(false)
        val host = WebAddress.hostOf(address)
        InsecureSites.clearSiteData(host, profile) { cleared ->
            if (cleared && url == address) reloadCleared()
            if (cleared) onSiteDataCleared(host)
            then(cleared)
        }
    }

    /** Loads the page again once its site is cleared, or the page on its way, whose answer the clear dropped. */
    fun reloadCleared() {
        val coming = url?.takeIf { it != loadedUrl && !loadFailed }
        // One asked for during the clear waits for its end, and comes then.
        if (waitsForClear) return
        if (coming != null) load(coming) else reload()
    }

    fun reload() {
        val address = url
        if (crashed && address != null) {
            // The new session loads the page afresh, like an unloaded page coming back: it keeps
            // its title and its Back and Forward pages, scrolls back to where the old one was,
            // and is no new visit.
            restore(address, title, restoreScrollY, sessionState)
        } else if (loadFailed && address != null && WebAddress.isWebAddress(address)) {
            // The error page is what's loaded: the page itself is asked for again, in its place.
            loadInto(session, address, replace = true)
        } else {
            reloading = true
            session.reload()
        }
    }

    fun stop() {
        mayDrop = null
        session.stop()
    }

    /**
     * Loads [address], which the person or Okapi asked for. GeckoView refuses a `data:` page at
     * the top of a Tab unless the load says it may: only pages can't open one by themselves.
     * With [replace], the page takes the place of the one shown in Back and Forward.
     * With [pastSafeBrowsing], the engine doesn't check the address against its lists for this
     * load. GeckoView 162 leaves that flag out of the annotation on Loader.flags, hence the suppression.
     * With [fromPage], the load comes from [target]'s page, as a link of it would: the engine sends
     * that page as the referrer, as its referrer policy allows.
     */
    @SuppressLint("WrongConstant")
    private fun loadInto(target: GeckoSession, address: String, replace: Boolean = false, pastSafeBrowsing: Boolean = false, fromPage: Boolean = false) {
        // A load still on its way, such as a restored page, must not arrive after this one.
        target.stop()
        var flags = if (address.startsWith("data:", ignoreCase = true)) GeckoSession.LOAD_FLAGS_FORCE_ALLOW_DATA_URI else GeckoSession.LOAD_FLAGS_NONE
        if (replace) flags = flags or GeckoSession.LOAD_FLAGS_REPLACE_HISTORY
        if (pastSafeBrowsing) flags = flags or GeckoSession.LOAD_FLAGS_BYPASS_CLASSIFIER
        val loader = GeckoSession.Loader().uri(address).flags(flags)
        target.load(if (fromPage) loader.referrer(target) else loader)
    }

    /** Ends the [download] offer, after the person has answered it. Declining closes its response. */
    fun dismissDownload(kept: Boolean = false) {
        val offered = download ?: return
        download = null
        if (!kept) discard(offered)
    }

    private fun discard(request: DownloadRequest) {
        (request.source as? DownloadSource.Response)?.discard()
    }

    /** Frees the sessions. The Tab can't be used afterwards. */
    fun destroy() {
        scope.cancel()
        deleteHandedFiles(all = true)
        pendingSeen?.let(main::removeCallbacks)
        main.removeCallbacks(restoreLanded)
        endAsks()
        download?.let(::discard)
        download = null
        pagePrint?.finish(printed = false)
        closeReader()
        findInPage.close()
        allowedOnce.clear()
        endMedia()
        record(emptySet())
        bridge.detach()
        session.stop()
        session.closeShown()
    }

    /** Lays the page out as a PDF for Android's print dialog, which can also save it: [then] gets it, or null. */
    fun print(then: (java.io.InputStream?) -> Unit) {
        session.saveAsPdf().accept({ then(it) }, { then(null) })
    }

    /**
     * The page's own Print button (`window.print()`): the engine has laid the page out as a PDF,
     * which waits for the window to open Android's print dialog with [takePagePrint] (SPEC,
     * "Share, Copy link and Print").
     */
    var pagePrint: PagePrint? by mutableStateOf(null)
        private set

    /** True from [takePagePrint] until [printEnded]: the page's print dialog is open. */
    private var printing = false

    /** When the page's last print dialog closed, on the clock of [SystemClock.elapsedRealtime]. */
    private var printEndedAt: Long? = null

    /** Takes the [pagePrint] to open the print dialog with. Call [printEnded] once it has closed. */
    fun takePagePrint(): PagePrint? {
        val asked = pagePrint ?: return null
        pagePrint = null
        printing = true
        return asked
    }

    /** The print dialog the page asked for has closed. */
    fun printEnded() {
        printing = false
        printEndedAt = SystemClock.elapsedRealtime()
    }

    /**
     * The page asks to be printed. A page that asks again while its print dialog is open, or
     * within [PRINT_QUIET_MS] of it closing, is refused, so it can't hold the person in print
     * dialogs.
     */
    private fun askToPrint(pdf: java.io.InputStream): GeckoResult<Boolean> {
        val quiet = printEndedAt?.let { SystemClock.elapsedRealtime() - it < PRINT_QUIET_MS } == true
        val asked = PagePrint(pdf)
        if (printing || quiet || pagePrint != null) asked.finish(printed = false) else pagePrint = asked
        return asked.result
    }

    /** Asks the page that has loaded whether it has an article for Reader view. */
    private fun checkReaderable() {
        val page = bridge
        val address = loadedUrl?.takeIf { WebAddress.isWebAddress(it) } ?: return
        scope.launch {
            val yes = page.readerable()
            if (page == bridge && loadedUrl == address && !pageStarting && !loadFailed) readerable = yes
        }
    }

    private fun newBridge() = PageBridge(
        onIcon = { page, icon ->
            // The page's own, not an error page's.
            if (!loadFailed && page == loadedUrl) onIcon(page, icon)
        },
        zoomFor = { page -> wantsZoom(SiteOrigin.of(page)) },
        onOpenBehind = { address -> if (WebAddress.isWebAddress(address)) onOpenBehind(this, address) },
        onPasswordField = { field -> reportedPasswordField = field },
        onPasskeyField = ::passkeyFieldEntered,
        cookieNoticesFor = { page -> WebAddress.isWebAddress(page) && SiteOrigin.of(page)?.let(cookieNoticesHiddenFor) == true },
        // A site's own choice holds only while the app's theme is dark, as Settings' does.
        darkFor = { page -> SiteOrigin.of(page)?.takeIf { WebAddress.isWebAddress(page) }?.let(darkChoiceFor)?.let { it && dark.theme } ?: dark.pages },
    )

    /** A session for the Tab's page, which reports its loading, scrolling and history. */
    private fun newPageSession(): GeckoSession = newSession(PageNavigation(), PageContent()).apply {
        progressDelegate = PageProgress()
        scrollDelegate = PageScroll()
        val page = this
        followTyping { focused -> if (page == this@Tab.session) typing = focused }
        historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onHistoryStateChange(session: GeckoSession, historyList: GeckoSession.HistoryDelegate.HistoryList) {
                if (session == this@Tab.session) history = historyList
            }

            override fun getVisited(session: GeckoSession, urls: Array<String>): GeckoResult<BooleanArray> =
                VisitedLinks.answer(scope, urls, visitedOf)

            override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean> =
                GeckoResult.fromValue(visitedOf != null && VisitedLinks.isPage(flags) && VisitedLinks.onlyOpenIn(profile))
        }
    }

    private fun newSession(navigation: NavigationDelegate, content: ContentDelegate): GeckoSession {
        val settings = GeckoSessionSettings.Builder()
            // The Profile's own store (ADR 0004), in memory only for a Private Tab.
            .contextId(profile.name)
            .usePrivateMode(profile.isPrivate)
            .useTrackingProtection(false)
            .apply { this@Tab.displayMode?.let { displayMode(it) } }
            .build()
        return GeckoSession(settings).apply {
            VisitedLinks.opened(this, profile)
            navigationDelegate = navigation
            contentDelegate = content
            promptDelegate = Prompts()
            permissionDelegate = Permissions()
            mediaSessionDelegate = PageMediaSession()
            val recorder = this
            mediaDelegate = object : GeckoSession.MediaDelegate {
                // Only the shown session's page: one the Tab replaced may still report.
                override fun onRecordingStatusChanged(session: GeckoSession, devices: Array<out GeckoSession.MediaDelegate.RecordingDevice>) {
                    if (recorder != this@Tab.session) return
                    record(
                        devices.filter { it.status == GeckoSession.MediaDelegate.RecordingDevice.Status.RECORDING }.mapNotNullTo(mutableSetOf()) {
                            when (it.type) {
                                GeckoSession.MediaDelegate.RecordingDevice.Type.CAMERA -> RecordingDevice.Camera
                                GeckoSession.MediaDelegate.RecordingDevice.Type.MICROPHONE -> RecordingDevice.Microphone
                                else -> null
                            }
                        },
                    )
                }
            }
            translationsSessionDelegate = translation.delegate
            val of = this
            printDelegate = object : GeckoSession.PrintDelegate {
                // `window.print()`: the engine hands over the page laid out as a PDF.
                override fun onPrintWithStatus(pdf: java.io.InputStream): GeckoResult<Boolean> =
                    if (of == this@Tab.session) askToPrint(pdf) else GeckoResult.fromValue(false)
            }
        }
    }

    /** True for the Tab's own session, the page the person can see. */
    private fun shows(session: GeckoSession): Boolean = session == this.session

    private fun open(session: GeckoSession, bridge: PageBridge) {
        session.open(runtime)
        bridge.attach(session)
    }

    /**
     * Scrolls the restored page to [scrollY] once it has loaded. The page may not be laid out yet
     * when GeckoView says it has stopped loading, so it tries again a moment later.
     */
    private fun scrollWhenLaidOut(scrollY: Int) {
        val target = session
        val page = bridge
        fun attempt(left: Int) {
            if (target != session || !restoreDone || restoreScrollY != scrollY) return
            scope.launch {
                // The page scrolls itself, in CSS pixels, as GeckoView reports the position.
                // GeckoView's own scrollTo counts screen pixels, so it is only for a page the
                // content script can't reach.
                if (!page.scrollTo(scrollY)) {
                    target.panZoomController.scrollTo(ScreenLength.zero(), ScreenLength.fromPixels(scrollY.toDouble()), PanZoomController.SCROLL_BEHAVIOR_AUTO)
                }
                if (left > 0) {
                    main.postDelayed({ if (pageScrollY < scrollY) attempt(left - 1) else restoreScrollY = 0 }, SCROLL_RETRY_MS)
                } else {
                    restoreScrollY = 0
                }
            }
        }
        main.postDelayed({ attempt(SCROLL_RETRIES) }, SCROLL_RETRY_MS)
    }

    /**
     * A link turned out to be a file, not a page. The Tab offers the download and still shows the
     * page before, so its address and loading state go back to that page.
     */
    private fun offerDownload(from: GeckoSession, response: WebResponse) {
        val request = downloadRequest(response)
        // Only the response to the load the person started, read before the state below is reset.
        // A tap answers for one response: a later file from the same address needs a tap of its own.
        val byPerson = from == session && response.uri == personLoadUri
        personLoadUri = null
        when (from) {
            session -> {
                // The page before is still what shows, with its title.
                titleBeforeStart?.let { title = it }
                isLoading = false
                pageStarting = false
                addressRequested = false
                url = loadedUrl
                onPageChanged(this)
            }
            else -> return discard(request)
        }
        // An extension, such as addons.mozilla.org's "Add to Firefox": the engine fetches it
        // again to install it, once the person agrees (SPEC, "Extensions").
        // Only when the person asked for it: a page can't open the question by itself, again and again.
        if (Extensions.isExtension(response)) {
            discard(request)
            if (byPerson) Extensions.install(response.uri)
            return
        }
        // A file the page sends while another question is open is dropped: one at a time. The
        // person can't have tapped it meanwhile, so the page sent it by itself.
        if (asking && download == null) return discard(request)
        download?.let(::discard)
        download = request
    }

    private fun downloadRequest(response: WebResponse): DownloadRequest {
        // The page the link was on: only a web page, without its fragment.
        val page = loadedUrl?.takeIf { !addressRequested && WebAddress.isWebAddress(it) }?.substringBefore('#')
        return DownloadRequest.of(response, page)
    }

    /**
     * The content process stopped: it [crashed], or Android ended it to free memory. The session
     * can't be used again, so the Tab gets a fresh one. After Android ended it, the page loads
     * again once the Tab is [showing]. After a crash the Tab waits for the person to reload, so a
     * page that crashes doesn't crash it in a loop.
     *
     * GeckoView tells a crash apart only by its crash report, and Okapi makes none (ADR 0002), so
     * a crash mostly comes as Android ending the process. A page whose process ends again within
     * [REVIVED_MS] of loading again by itself counts as crashed.
     */
    private fun replaceDeadSession(dead: GeckoSession, crashed: Boolean) {
        if (dead != session) return
        val again = revivedAt?.let { SystemClock.elapsedRealtime() - it < REVIVED_MS } == true
        val crash = crashed || again
        takeFreshSession()
        // The dead session lets go of the Tab, as a closed one does (ShownSessions).
        dead.closeShown()
        this.crashed = crash
        killed = !crash && url != null
        // A load under way ended with the process: whoever follows the Tab's loads hears so.
        onPageChanged(this)
        // Android ends the page process first when memory runs short (SPEC, "Tabs").
        if (!crashed) app.jrny.browser.MemoryPressure.pageProcessEnded()
    }

    /**
     * Gives the Tab a fresh session with no page in it, keeping the address, title, scroll and the
     * Back and Forward pages of the one it had, for [restore] to bring them back.
     */
    private fun takeFreshSession() {
        closeReader()
        findInPage.close()
        readerable = false
        translation.reset()
        restoreScrollY = scrollY
        endAsks()
        endMedia()
        record(emptySet())
        bridge.detach()
        bridge = newBridge()
        history = null
        val fresh = newPageSession()
        open(fresh, bridge)
        applyMode(fresh, desktopSite)
        applyScripts(fresh, url)
        session = fresh
        security = null
        typing = false
        isLoading = false
        canGoBack = false
        canGoForward = false
        // The new session brings back nothing: a load that waited for the old one goes there.
        fromSiteOnLand = false
        landRestore()
    }

    /**
     * Ends the page before its Profile's store is wiped, so no script of it can write back what
     * it holds in memory (SPEC, "Clear browsing data"): the Tab takes a fresh session, and the old
     * one goes to an empty page, running the page's unload handlers, before it closes. [then] runs
     * once it has, or after [HOLD_MS] at most; [resumeAfterWipe] loads the page again. False, and
     * [then] doesn't run, for a Tab with no web page, which has nothing to hold.
     */
    fun holdForWipe(then: () -> Unit): Boolean {
        val address = url
        if (address == null || !WebAddress.isWebAddress(address) || heldForWipe) return false
        val old = session
        takeFreshSession()
        heldForWipe = true
        var done = false
        fun gone() {
            if (done) return
            done = true
            old.closeShown()
            then()
        }
        var blankStarted = false
        old.navigationDelegate = null
        // A page that asks to stay can't keep its scripts running through the wipe.
        old.promptDelegate = object : PromptDelegate {
            override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt): GeckoResult<PromptResponse> =
                GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))
        }
        var blankAsked = false
        fun leave() {
            if (blankAsked) return
            blankAsked = true
            old.loadUri("about:blank")
        }
        old.progressDelegate = object : ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (url == "about:blank") blankStarted = true
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (blankStarted) gone()
            }

            // What the person typed and where the page was scrolled, as of now: the engine
            // otherwise describes them only every 10 seconds. Kept in memory only, so the page
            // comes back with them; a write to disk here could bring back Back pages a clear took.
            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                if (blankAsked) return
                this@Tab.sessionState = sessionState
                leave()
            }
        }
        old.flushSessionState()
        main.postDelayed({ leave() }, FLUSH_MS)
        main.postDelayed({ gone() }, FLUSH_MS + HOLD_MS)
        return true
    }

    /**
     * Loads the page [holdForWipe] ended again, with its Back and Forward pages, scrolled to where
     * it was. With [signedOut], once its cookies are gone, the page comes from the site again:
     * the engine brings a kept page back from its cache, which would show what the page showed
     * signed in.
     */
    fun resumeAfterWipe(signedOut: Boolean = false) {
        if (!heldForWipe) return
        heldForWipe = false
        val address = url ?: return
        val kept = sessionState
        restore(address, title, restoreScrollY, kept)
        if (signedOut && kept?.let { it.getOrNull(it.currentIndex)?.uri == address } == true) fromSiteOnLand = true
    }

    /** True from a [resumeAfterWipe] that signed out until its kept page arrives, which then loads again from the site. */
    private var fromSiteOnLand = false

    /** True from [holdForWipe] until [resumeAfterWipe]. */
    private var heldForWipe = false

    /**
     * "Continue over http" on the error page of a site without a secure connection, while "Only
     * secure connections" is on or the Profile reached the site over https before: the site may
     * use http in this Profile's store until the app's process ends, and in this Tab without
     * being sent to https, and its page loads again (SPEC, "Secure connections"). Only while an
     * error page shows.
     */
    internal fun continueOverHttp() {
        // The engine names the failed page by its http address or by the https one it tried.
        fun insecureFailed(): String? = url?.takeIf { loadFailed && WebAddress.isWebAddress(it) }?.let { "http:" + it.substringAfter(':') }
        val insecure = insecureFailed() ?: return
        insecureChosen = SecureBefore.httpsOriginOf(insecure)
        InsecureSites.allow(insecure, profile) { allowed -> if (allowed && insecureFailed() == insecure) load(insecure) }
    }

    /** Only these load as a Tab's page. Anything else is handed to another app, or dropped. */
    private fun loadsHere(uri: String): Boolean {
        val scheme = schemeOf(uri)
        return WebAddress.isWebScheme(scheme) || scheme == "data" || scheme == "blob" || uri == "about:blank"
    }

    /**
     * Decides a page's load: a web page loads, asking its site for the desktop or mobile version
     * as the Profile wants; a link for another app, opened by the page itself, goes to the owner
     * to hand over (SPEC, "Links to other apps"). Anything else is dropped.
     */
    private fun decideLoad(from: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
        // GeckoView asks once more, with no address, while it turns a response into a download.
        if (request.uri.isBlank()) return GeckoResult.allow()
        if (localFile != null) {
            if (request.uri == localFile && request.target == NavigationDelegate.TARGET_WINDOW_CURRENT) return GeckoResult.allow()
            if (from == session && request.hasUserGesture && WebAddress.isWebAddress(request.uri)) main.post { onFileLink(request.uri) }
            return GeckoResult.deny()
        }
        // A dangerous site's "Go back": to the page before, or to the Start Page in a Tab with
        // none (SPEC, "Error pages"). Only Okapi's error page, shown in place of a page, has it.
        if (request.uri == ErrorPages.GO_BACK) {
            if (from == session && loadFailed) main.post { if (canGoBack) goBack() else load("about:blank") }
            return GeckoResult.deny()
        }
        // These two count only as the person's tap on Okapi's error page: another page, such as
        // the one that opened this Tab, can neither tap for them nor know their addresses.
        if (request.uri == ErrorPages.OPEN_INSECURE) {
            if (from == session && request.hasUserGesture) main.post(::continueOverHttp)
            return GeckoResult.deny()
        }
        // Only opens the details, with their "Continue": the error page can't let a site through by itself.
        if (request.uri == ErrorPages.CERTIFICATE_DETAILS) {
            if (from == session && request.hasUserGesture) main.post(::showCertificateDetails)
            return GeckoResult.deny()
        }
        if (request.uri == ErrorPages.DANGER_DETAILS) {
            if (from == session && request.hasUserGesture) main.post(::showDangerDetails)
            return GeckoResult.deny()
        }
        // Only asks: the dialog's "Clear" is the person's second step.
        if (request.uri == ErrorPages.CLEAR_SITE_DATA) {
            if (from == session && request.hasUserGesture) main.post { clearDataAsk = loadFailed && loadError == ErrorPages.Kind.RedirectLoop }
            return GeckoResult.deny()
        }
        if (loadsHere(request.uri)) {
            // A load into a new window is its Tab's, which gets its own mode when it opens.
            if (request.target == NavigationDelegate.TARGET_WINDOW_NEW) return GeckoResult.allow()
            // A device whose certificate another Profile let through is refused here, before
            // anything is sent to it: the engine's exception isn't kept to one Profile.
            // A tapped link to a device on the person's network, or "Try again" on its error page.
            if (from == session && request.hasUserGesture && request.target == NavigationDelegate.TARGET_WINDOW_CURRENT &&
                LocalNetwork.blocked(context, request.uri)
            ) {
                main.post { localNetworkAsk = true }
            }
            if (from == session) {
                RefusedPage.ifHeldElsewhere(profile, request.uri)?.let { refused ->
                    main.post { if (from == session) refuseCertificate(refused) }
                    return GeckoResult.deny()
                }
            }
            // An http address of a site the Profile reached over https before opens over https
            // only: the engine's HTTPS-First would fall back to http by itself when someone on the
            // network blocks the site's https (SPEC, "Secure connections"). Until the person
            // continues over http on the error page. A site whose own https sends to http, after
            // Okapi sent it there, gets its http page, or the two would send each other on forever.
            val secureOrigin = SecureBefore.httpsOriginOf(request.uri)
            val bouncedBack = request.isRedirect && upgradedFrom?.let(SecureBefore::httpsOriginOf) == secureOrigin
            if (from == session && secureOrigin != null && secureOrigin != insecureChosen && !bouncedBack &&
                request.target == NavigationDelegate.TARGET_WINDOW_CURRENT
            ) {
                val answer = GeckoResult<AllowOrDeny>()
                SecureBefore.check(profile, secureOrigin) { before ->
                    when {
                        from != session -> answer.complete(AllowOrDeny.DENY)
                        before -> {
                            answer.complete(AllowOrDeny.DENY)
                            // Without its tracking parameters when the page chose it, as any page's.
                            val secure = "https:" + cleanAddressOf(from, request).substringAfter(':')
                            loadInstead(request, secure)
                            upgradedFrom = "http:" + secure.substringAfter(':')
                        }
                        else -> decidePage(from, request).accept({ answer.complete(it) }, { answer.complete(AllowOrDeny.DENY) })
                    }
                }
                return answer
            }
            return decidePage(from, request)
        }
        val scheme = schemeOf(request.uri)
        if (HandoffRules.isForAnotherApp(scheme)) {
            AppLink.of(context, request.uri)?.let {
                handoffPage = loadedUrl
                handoffSite = null
                onHandoff(this, it, request.hasUserGesture)
            }
        }
        return GeckoResult.deny()
    }

    /**
     * The http address Okapi sent to https instead, as its Profile reached the site over https
     * before, until another page starts. Its failure is told as a site that has no secure connection.
     */
    private var upgradedFrom: String? = null

    /** The https origin whose http address the person chose to open on the error page, in this Tab. */
    private var insecureChosen: String? = null

    /**
     * [request]'s address, without its tracking parameters when the page chose it: a tapped link,
     * a redirect or a load the page starts by itself (SPEC, "Tracking parameters").
     */
    private fun cleanAddressOf(from: GeckoSession, request: NavigationDelegate.LoadRequest): String =
        if (from == session && (request.hasUserGesture || request.isRedirect || !request.isDirectNavigation) && WebAddress.isWebAddress(request.uri)) {
            TrackingParameters.strip(request.uri)
        } else {
            request.uri
        }

    /**
     * Loads [address] in place of [request], which the engine was refused, as [LoadOwner] says
     * whose it is.
     */
    private fun loadInstead(request: NavigationDelegate.LoadRequest, address: String, fromPage: Boolean = false) {
        val byPerson = LoadOwner.isPersons(request.hasUserGesture, request.isRedirect, request.isDirectNavigation, personLoadUri != null)
        val tapped = request.hasUserGesture || (request.isRedirect && tappedLoad)
        // The page's link, without its click ids, still comes from the page where that leaks
        // nothing ([TrackingParameters.keepsReferrer]).
        start(address, shown = false, byPerson = byPerson) { loadInto(session, address, fromPage = fromPage) }
        tappedLoad = tapped
        if (tapped) offerAppFor(address)
    }

    /** Decides the load of a web page that loads here, as [decideLoad] found it (SPEC, "Tracking parameters"). */
    private fun decidePage(from: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
        // A tapped link, a redirect and a load the page starts by itself go without their
        // tracking parameters (SPEC, "Tracking parameters"); an address Okapi loads, such as one
        // typed, goes as asked. The engine's own stripping would fetch its list from Mozilla's
        // servers. The page chose the link, so its address waits for its page, as any link's does.
        if (from == session) loadsDecided++
        val clean = cleanAddressOf(from, request)
        if (clean != request.uri) {
            // A load restarts without a body. So a form of the page that posts to this address
            // goes as it is: the engine names no method, and the page says whether it has one. A
            // page that lies only keeps its click ids, which it could as well send in a form's data.
            if (!request.isRedirect && from == session) {
                val page = loadedUrl
                val decision = loadsDecided
                val answer = GeckoResult<AllowOrDeny>()
                scope.launch {
                    val facts = withTimeoutOrNull(FORM_ASK_MS) { bridge.leaving(request.uri) }
                    when {
                        // The person or the page went on to another load meanwhile.
                        from != session || decision != loadsDecided -> answer.complete(AllowOrDeny.DENY)
                        facts?.first == true -> decideKeptPage(from, request).accept({ answer.complete(it) }, { answer.complete(AllowOrDeny.ALLOW) })
                        else -> {
                            loadInstead(request, clean, fromPage = TrackingParameters.keepsReferrer(page, clean, facts?.second))
                            answer.complete(AllowOrDeny.DENY)
                        }
                    }
                }
                return answer
            }
            main.post { if (from == session) loadInstead(request, clean) }
            return GeckoResult.deny()
        }
        return decideKeptPage(from, request)
    }

    /** Decides the load of a web page that goes to the address it asked for. */
    private fun decideKeptPage(from: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
        // A load Okapi started, from an address the person typed or Tab.load, comes with no
        // gesture: start() has already marked it as the person's.
        if (from == session && request.isDirectNavigation && !request.isRedirect) {
            nextLoadByPerson = false
        } else if (from == session && !request.isRedirect) {
            nextLoadByPerson = request.hasUserGesture
            personLoadUri = request.uri.takeIf { request.hasUserGesture }
            tappedLoad = request.hasUserGesture
        } else if (from == session && personLoadUri != null) {
            personLoadUri = request.uri
        }
        if (WebAddress.isWebAddress(request.uri)) applyMode(from, wantsDesktop(SiteOrigin.of(request.uri)))
        applyScripts(from, request.uri)
        if (from == session && tappedLoad && (request.hasUserGesture || request.isRedirect)) offerAppFor(request.uri)
        // At the first start, until uBlock Origin holds the page's requests itself.
        if (!WebAddress.isWebAddress(request.uri)) return GeckoResult.allow()
        if (from == session && !request.isRedirect) loadsWithoutContentBlocker = false
        if (from == session && loadsWithoutContentBlocker) return GeckoResult.allow()
        return ContentBlockerStart.allow { held, waits ->
            if (from != session) return@allow
            if (waits) {
                heldByContentBlocker = held
                contentBlockerNoteClosed = false
            } else if (heldByContentBlocker === held) {
                heldByContentBlocker = null
            } else {
                return@allow
            }
            waitsForContentBlocker = waits
        }
    }

    /** Navigation of the Tab's page. */
    private inner class PageNavigation : NavigationDelegate, ShownPage {
        override fun shownAddress(): String? = loadedUrl?.takeIf { it == url && !pageStarting && !loadFailed }

        override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
            decideLoad(session, request)

        override fun onSubframeLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> = when {
            localFile != null -> GeckoResult.deny()
            loadsHere(request.uri) || request.uri.startsWith("about:") -> GeckoResult.allow()
            schemeOf(request.uri) == "moz-extension" -> extensionFrame(request)
            else -> GeckoResult.deny()
        }

        /**
         * A frame of an extension's page, as a password manager draws its menu in a page: only an
         * extension's script may put it there, and only a page its `web_accessible_resources` let
         * the page load (SPEC, "Extensions"). The engine names a page that asks for one itself,
         * and none for an extension's script.
         */
        private fun extensionFrame(request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
            val trigger = request.triggerUri
            if (trigger != null && schemeOf(trigger) != "moz-extension") return GeckoResult.deny()
            val source = trigger ?: url?.takeIf(WebAddress::isWebAddress) ?: return GeckoResult.deny()
            val answer = GeckoResult<AllowOrDeny>()
            InsecureSites.webAccessible(request.uri, source) { answer.complete(if (it) AllowOrDeny.ALLOW else AllowOrDeny.DENY) }
            return answer
        }

        override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
            if (session != this@Tab.session || url == null || !loadsHere(url)) return
            // The kept pages have come: a load asked for meanwhile goes now, and this page,
            // which it replaces, isn't shown.
            if (restoreInFlight && url != "about:blank") {
                val replaced = afterRestore != null
                landRestore()
                if (replaced) return
            }
            trackingException = perms.firstOrNull { it.permission == PermissionDelegate.PERMISSION_TRACKING }
            blocksFingerprinters = trackingException?.value != PermissionDelegate.ContentPermission.VALUE_ALLOW
            // A new session starts at an empty page of its own, which no one went to. It can
            // arrive after the load the person started, which stays theirs.
            val ownBlank = url == "about:blank" && this@Tab.url != "about:blank"
            // An earlier page arrived in place of the one the person asked for since: that one is
            // asked for again below. Not when it still waits to be sent, after Back or Forward, or
            // when the shown page only changed its own address.
            val dropped = personLoadUri?.takeIf { pageStarting && overtaken.naming(url) != null && setOf(it).naming(url) == null && !waitsForClear && !historyStep }
            // A page has arrived: what loads from here on wasn't the person's tap.
            if (!ownBlank) {
                personLoadUri = null
                overtaken = emptySet()
                stopsToCome = emptySet()
            }
            // Okapi's error page shows in the failed page's place: the address stays the page's.
            if (ErrorPages.isErrorPage(url) || (loadFailed && url == "about:blank")) return
            if (ownBlank) return
            // A page Back or Forward brings from the back-forward cache asks no load first, so the
            // Tab follows the shown site's script choice here, for what the page loads next and a reload.
            applyScripts(session, url)
            if (loadFailed && url == failedUrl) {
                // GeckoView names the failed page itself while the error page shows. No visit.
                this@Tab.url = url
                pageStarting = false
                return onPageChanged(this@Tab)
            }
            if (loadFailed) {
                // Back or Forward from the error page to a page the back-forward cache kept: it
                // starts no load, so it ends the failure here, and it names itself no more.
                clearFailure()
                if (title.isBlank()) title = keptTitle(url).orEmpty()
            }
            // Also comes for a move within the page (history.pushState), which starts no new page.
            val newPage = pageStarting
            val isReload = reloading || (newPage && url == loadedUrl)
            reloading = false
            // The page before's connection says nothing about this one, whose own the engine
            // reports next. It stays while the address does, for a load that brings no page.
            if (newPage) {
                security = null
                typing = false
                visitedDanger = dangerVisitLoading
                dangerVisitLoading = null
            } else if (visitedDanger?.let { SiteOrigin.of(it.url) != SiteOrigin.of(url) } == true) {
                // Back to another page the engine kept, which starts no load.
                visitedDanger = null
            }
            // Reader view shows one page's article: the address it shows can't change under it.
            if (url != reader?.address) closeReader()
            this@Tab.url = url
            loadedUrl = url
            zoom = wantsZoom(SiteOrigin.of(url))
            pageStarting = false
            addressRequested = false
            onPageChanged(this@Tab)
            val step = historyStep
            historyStep = false
            if (!isReload && !restoring && !step) {
                onVisited(url)
                // A move within the page keeps the page's title, and nothing else will report it.
                // A new page's title can come before its address does: it is reported now.
                if (title.isNotBlank()) onPageSeen(url, title)
            }
            // Last, so the Tab names the page it shows if the one asked for brings none.
            dropped?.let(::load)
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            if (session == this@Tab.session) this@Tab.canGoBack = canGoBack
        }

        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
            if (session == this@Tab.session) this@Tab.canGoForward = canGoForward
        }

        /** A new window opens as a Tab of the same Profile, next to this one (SPEC, "New windows"). */
        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? =
            if (session == this@Tab.session) onNewWindow(this@Tab, uri) else null

        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
            if (session != this@Tab.session || uri == null) return null
            // An earlier page's failure, told after the person asked for the next page or after it
            // started: no error page, which would replace the next page. Null makes the engine
            // show nothing.
            val asked = personLoadUri
            if (uri != startedUrl && uri == supersededUrl || uri == outrunUrl && asked != null && uri != asked) {
                mayDrop = asked
                return null
            }
            // The page didn't load. Keep the title it was saved with, or none, so the Tab shows its site.
            loadFailed = true
            failedUrl = uri
            // The https address Okapi sent an http one of a site reached securely before to.
            val upgraded = upgradedFrom?.let { "https:" + it.substringAfter(':') == uri } == true
            loadError = when {
                LocalNetwork.blocked(context, uri) -> ErrorPages.Kind.LocalNetwork
                upgraded -> ErrorPages.kindAfterUpgrade(ErrorPages.kindOf(error, ErrorPages.online(context)))
                else -> ErrorPages.kindOf(error, ErrorPages.online(context))
            }
            val wasSecure = upgraded && loadError == ErrorPages.Kind.HttpOnly
            failedWasSecure = wasSecure
            refusedCertificate = RefusedPage.of(uri, error)
            certificateAsk = null
            dangerousSite = DangerousSite.of(uri, error)
            dangerAsk = null
            dangerVisitLoading = null
            visitedDanger = null
            title = restoringTitle.orEmpty()
            pageStarting = false
            url = uri
            security = null
            onPageChanged(this@Tab)
            return GeckoResult.fromValue(ErrorPages.page(context, uri, loadError!!, dark.theme, colorOf(), certificateDetails = refusedCertificate != null, wasSecure = wasSecure))
        }
    }

    /** Loading of the Tab's page. */
    private inner class PageProgress : ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            // A link for another app that was refused, or Okapi's error page, isn't a page start.
            if (session != this@Tab.session || ErrorPages.isErrorPage(url) || !loadsHere(url)) return
            // A new session's own empty page, which no one asked for: it isn't the Tab's page.
            loadingOwnBlank = url == "about:blank" && this@Tab.url != "about:blank"
            if (loadingOwnBlank) return
            pageStarts++
            if (url != mayDrop) mayDrop = null
            supersededUrl = startedUrl.takeIf { startedFailed }
            startedUrl = url
            startedFailed = false
            // The https try of an http address ends with this page, or another page comes.
            if (upgradedFrom?.let { "https:" + it.substringAfter(':') } != url) upgradedFrom = null
            // Reader view belongs to the page that was there, as does whether it has an article.
            closeReader()
            readerable = false
            webApp = null
            autoplayBlocked = false
            reportedPasswordField = PasswordField.None
            translation.reset()
            isLoading = true
            progress = 0
            clearFailure()
            // The page before was seen, unless it sent the person on by itself: the person asked
            // for this one, or tapped a link to it.
            pendingSeen?.let { seen ->
                main.removeCallbacks(seen)
                if (addressRequested || nextLoadByPerson) seen.run()
            }
            pendingSeen = null
            nextLoadByPerson = false
            // A new page starts without a title, not with the one of the page before. A reload
            // and a saved page coming back keep theirs. Cleared here, not when the page arrives:
            // GeckoView can report the new page's title before its address.
            titleBeforeStart = title
            if (!reloading && url != loadedUrl && !restoring) title = historyStepTitle().orEmpty()
            pageStarting = true
            if (restoreDone) {
                // The restored page had loaded, and this is the next page.
                restoreScrollY = 0
                restoringTitle = null
                restoreDone = false
            }
            // The address stays the shown page's until this one arrives (see [url]).
            // Find in page belongs to the page it was opened on.
            if (url != loadedUrl) findInPage.close()
            // An offer to open another app belongs to the page that made it.
            if (url != handoffPage && (handoffSite == null || siteOf(url) != handoffSite)) handoff = null
            // A print the page asked for belongs to it.
            if (url != loadedUrl) pagePrint?.let { pagePrint = null; it.finish(printed = false) }
            // So does a blocked pop-up's notice, and its dismissal.
            dismissBlockedPopup()
            popupNoticeDismissed = false
            passkeyNotice = null
            // A grant for once ends when the page leaves its site.
            val origin = SiteOrigin.of(url)
            if (origin != pageOrigin) allowedOnce.clear()
            pageOrigin = origin
            // Dialogs the person stopped stay stopped for the site, until another site's page starts.
            dialogGuard.pageStarted(displayHost(url))
            onPageChanged(this@Tab)
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            if (session == this@Tab.session) this@Tab.progress = progress
        }

        override fun onSecurityChange(session: GeckoSession, securityInfo: ProgressDelegate.SecurityInformation) {
            if (session != this@Tab.session || loadingOwnBlank) return
            val origin = runCatching { securityInfo.origin?.toUri() }.getOrNull()
            val port = origin?.port?.takeIf { it > 0 } ?: 443
            security = PageSecurity.of(securityInfo, exception = CertificateExceptions.holds(profile, securityInfo.host.orEmpty(), port))
        }

        override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
            // While held for a wipe, the fresh session describes only its empty page: the state
            // the old session flushed is the one resumeAfterWipe brings back.
            if (session != this@Tab.session || heldForWipe) return
            this@Tab.sessionState = sessionState
            onSessionState(sessionState)
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            if (session != this@Tab.session) return
            if (loadingOwnBlank) {
                loadingOwnBlank = false
                return
            }
            startedFailed = !success
            mayDrop?.let { dropped ->
                mayDrop = null
                if (!success && pageStarting) return loadInto(session, dropped)
            }
            isLoading = false
            // No page arrived: a 204, a stop, a file. The Tab goes back to the page it shows.
            if (pageStarting) {
                titleBeforeStart?.let { title = it }
                // Stopped for the next page the person asked for, whose address stays, this once.
                val stopped = stopsToCome.naming(startedUrl)
                if (stopped != null) {
                    stopsToCome = stopsToCome - stopped
                } else {
                    url = loadedUrl
                    addressRequested = false
                    overtaken = emptySet()
                }
            } else {
                // A later page arrived, so the earlier pages' forms have been sent.
                deleteHandedFiles(all = false)
            }
            pageStarting = false
            onPageChanged(this@Tab)
            if (loadFailed) return
            checkReaderable()
            // Seen once it has stayed a moment: a page whose script sends the person on as it loads
            // is a redirect's stop, and the next page starting cancels this.
            loadedUrl?.let { page ->
                val seen = Runnable { if (loadedUrl == page && !pageStarting) onPageSeen(page, title) }
                pendingSeen = seen
                main.postDelayed(seen, REDIRECT_GRACE_MS)
            }
            // A page that failed keeps its saved title and position for a reload.
            if (!restoreDone && restoring) {
                restoreDone = true
                restoring = false
                if (restoreScrollY > 0) scrollWhenLaidOut(restoreScrollY)
            }
        }
    }

    private inner class PageScroll : ScrollDelegate {
        override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
            if (session == this@Tab.session) pageScrollY = scrollY
        }
    }

    /** The Tab's page: its title, files, the link menu, fullscreen, closing its window and crashes. */
    private inner class PageContent : ContentDelegate {
        override fun onTitleChange(session: GeckoSession, title: String?) {
            if (session != this@Tab.session || loadFailed) return
            // A restored page keeps its saved title until it has one of its own.
            if (restoringTitle != null && title.isNullOrBlank()) return
            this@Tab.title = title.orEmpty()
            // While a load is on its way, the title is the shown page's, unless that load arrives.
            if (pageStarting) titleBeforeStart = this@Tab.title
            onPageChanged(this@Tab)
            // Before the new page has arrived, its address isn't known yet: it is reported then.
            if (!title.isNullOrBlank() && !pageStarting) loadedUrl?.let { onPageSeen(it, title) }
        }

        override fun onExternalResponse(session: GeckoSession, response: WebResponse) = offerDownload(session, response)

        // The page's web app, for Add to Home screen (SPEC, "Web apps").
        override fun onWebAppManifest(session: GeckoSession, manifest: org.json.JSONObject) {
            if (session == this@Tab.session) webApp = app.jrny.browser.window.WebApp.fromManifest(manifest, loadedUrl)
        }

        override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: ContentDelegate.ContextElement) {
            if (session != this@Tab.session) return
            // Holding a link, an image, or a video or audio with a web address opens its menu;
            // anything else keeps GeckoView's own handling, such as selecting text.
            val link = element.linkUri?.takeIf { it.isNotBlank() }
            val src = element.srcUri?.takeIf { it.isNotBlank() }
            val image = src?.takeIf { element.type == ContentDelegate.ContextElement.TYPE_IMAGE }
            val media = src?.takeIf(WebAddress::isWebAddress)?.let {
                when (element.type) {
                    ContentDelegate.ContextElement.TYPE_VIDEO -> PressedMedia(it, video = true)
                    ContentDelegate.ContextElement.TYPE_AUDIO -> PressedMedia(it, video = false)
                    else -> null
                }
            }
            if (link == null && image == null && media == null) return
            pressed = PressedItem(link = link, image = image, linkText = element.linkText?.trim()?.takeIf { link != null && it.isNotEmpty() }, media = media)
        }

        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
            if (session != this@Tab.session) return
            fullscreen = if (fullScreen) fullscreen ?: FullscreenVideo(loadedUrl) { session.exitFullScreen() } else null
        }

        override fun onCloseRequest(session: GeckoSession) {
            if (session == this@Tab.session) onCloseWindow(this@Tab)
        }

        /**
         * A script ran so long that the page stopped responding: the person chooses to wait or
         * stop it (SPEC, "Page dialogs"). A page that isn't on screen has its script stopped, as
         * the engine would, so it can't hold the device busy unseen. While another question is
         * open the script goes on, and the engine asks again shortly.
         */
        override fun onSlowScript(session: GeckoSession, scriptFileName: String): GeckoResult<SlowScriptResponse> {
            slowScript?.let { return it.result }
            // On screen means in a page view; a Tab in the background has none.
            if (!shows(session) || app.jrny.browser.ui.SessionViews.viewOf(session) == null) return GeckoResult.fromValue(SlowScriptResponse.STOP)
            if (asking) return GeckoResult.fromValue(SlowScriptResponse.CONTINUE)
            val ask = SlowScriptAsk(displayHost(loadedUrl))
            slowScript = ask
            ask.result.accept { if (slowScript === ask) slowScript = null }
            return ask.result
        }

        override fun onCrash(session: GeckoSession) = replaceDeadSession(session, crashed = true)

        override fun onKill(session: GeckoSession) = replaceDeadSession(session, crashed = false)
    }

    /** The page's media, as the engine's media session reports it, for [media]. */
    private inner class PageMediaSession : MediaSession.Delegate {
        /** Changes [media], or the media Listen holds aside, when it is the shown session's [mediaSession], and tells [MediaPlayback]. [plays]: the page plays again. */
        private fun change(session: GeckoSession, mediaSession: MediaSession, plays: Boolean = false, change: PageMedia.() -> Unit) {
            if (!shows(session)) return
            val current = listOfNotNull(media, held).firstOrNull { it.controls == EngineMedia(mediaSession) } ?: return
            current.change()
            // The page plays its sound again while Listen reads: the page's wins, and Listen stops.
            if (current === held && plays) stopListening()
            MediaPlayback.changed(context, this@Tab)
        }

        override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
            if (!shows(session)) return
            // The page's own sound takes the controls from Listen, which stops.
            stopListening()
            media = PageMedia(EngineMedia(mediaSession))
        }

        override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
            if (!shows(session)) return
            if (held?.controls == EngineMedia(mediaSession)) held = null
            if (media?.controls == EngineMedia(mediaSession)) endMedia()
        }

        override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) = change(session, mediaSession) { metadata = meta }

        override fun onFeatures(session: GeckoSession, mediaSession: MediaSession, features: Long) = change(session, mediaSession) { this.features = features }

        override fun onPlay(session: GeckoSession, mediaSession: MediaSession) = change(session, mediaSession, plays = true) { playing = true }

        override fun onPause(session: GeckoSession, mediaSession: MediaSession) = change(session, mediaSession) { playing = false }

        override fun onStop(session: GeckoSession, mediaSession: MediaSession) = change(session, mediaSession) { playing = false }

        override fun onPositionState(session: GeckoSession, mediaSession: MediaSession, state: MediaSession.PositionState) = change(session, mediaSession) { position = state }
    }

    /**
     * Passes a site's ask to the owner. A page that asks again while its ask is still shown is
     * refused: one question at a time.
     */
    private fun raise(ask: PermissionAsk, source: Any) {
        if (asking) return ask.deny()
        permissionSource = source
        pendingAsk = ask
        onPermissionAsk(this, ask)
    }

    /** What the page asks to use. */
    private inner class Permissions : PermissionDelegate {
        /**
         * GeckoView asks for Android's own permissions before it asks about the site. Okapi asks
         * Android only once the person allowed the site, so it says yes here and asks later.
         */
        override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) =
            callback.grant()

        override fun onContentPermissionRequest(session: GeckoSession, perm: PermissionDelegate.ContentPermission): GeckoResult<Int> {
            val answer = GeckoResult<Int>()
            val allow = PermissionDelegate.ContentPermission.VALUE_ALLOW
            val deny = PermissionDelegate.ContentPermission.VALUE_DENY
            when (perm.permission) {
                PermissionDelegate.PERMISSION_GEOLOCATION -> {
                    val site = SiteOrigin.of(perm.uri)
                    if (site == null || !shows(session)) {
                        answer.complete(deny)
                    } else {
                        // GeckoView never remembers the answer: Site settings do.
                        val ask = PermissionAsk(
                            site,
                            setOf(SiteSetting.Location),
                            onGrant = { answer.complete(allow); forget(perm) },
                            onDeny = { answer.complete(deny); forget(perm) },
                        )
                        raise(ask, perm)
                    }
                }
                // Notifications, which the engine keeps allowed or blocked for the Profile's site,
                // so a page can show one without asking again. A Private Tab never shows any
                // (SPEC, "Web notifications").
                PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> {
                    val site = SiteOrigin.of(perm.uri)
                    if (site == null || profile.isPrivate || !shows(session)) {
                        answer.complete(deny)
                    } else {
                        raise(PermissionAsk(site, setOf(SiteSetting.Notifications), onGrant = { answer.complete(allow) }, onDeny = { answer.complete(deny) }), perm)
                    }
                }
                // Media that may not play by itself waits for a tap.
                PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE, PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> {
                    val audible = perm.permission == PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE
                    val allowed = SiteOrigin.of(perm.uri)?.let { autoplayFor(it, audible) } == true
                    if (!allowed) autoplayBlocked = true
                    answer.complete(if (allowed) allow else deny)
                }
                // Protected video (DRM), as on streaming sites: asked, as Firefox does, and kept in
                // the site's settings like the camera's answer (SPEC, "Site permissions and Site settings").
                PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> {
                    val site = SiteOrigin.of(perm.uri)
                    if (site == null || !shows(session)) {
                        answer.complete(deny)
                    } else {
                        raise(PermissionAsk(site, setOf(SiteSetting.ProtectedContent), onGrant = { answer.complete(allow) }, onDeny = { answer.complete(deny) }), perm)
                    }
                }
                // A site asks the engine to keep its data when space runs low: asked, as Firefox
                // does, and kept in the Profile's Site settings. A Private Tab keeps nothing, so it
                // is refused there (SPEC, "Site permissions and Site settings").
                PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> {
                    val site = SiteOrigin.of(perm.uri)
                    if (site == null || profile.isPrivate || !shows(session)) {
                        answer.complete(deny)
                    } else {
                        // GeckoView keeps the answer for good: Site settings do, so a reset asks again.
                        val ask = PermissionAsk(
                            site,
                            setOf(SiteSetting.PersistentStorage),
                            onGrant = { answer.complete(allow); forget(perm) },
                            onDeny = { answer.complete(deny); forget(perm) },
                        )
                        raise(ask, perm)
                    }
                }
                // A site embedded in the page asks for its own cookies there, under Total Cookie
                // Protection: the person decides (SPEC, "Data protection"). Sign-in popups get
                // them from the engine without asking.
                PermissionDelegate.PERMISSION_STORAGE_ACCESS -> {
                    // GeckoView names the embedded site's page; the page around it is the Tab's.
                    val embedded = displayHost(perm.uri)
                    val site = displayHost(loadedUrl)
                    if (!shows(session) || asking || site.isEmpty() || embedded.isEmpty()) {
                        answer.complete(deny)
                    } else {
                        storageAccess = StorageAccessAsk(site, embedded, answer)
                    }
                }
                // A page can't reach devices on the person's network or on this device, such as a
                // router or a printer, and the person isn't asked (SPEC, "Data protection").
                PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS, PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS -> answer.complete(deny)
                else -> answer.complete(deny)
            }
            return answer
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out PermissionDelegate.MediaSource>?,
            audio: Array<out PermissionDelegate.MediaSource>?,
            callback: PermissionDelegate.MediaCallback,
        ) {
            // The camera and microphone are passed on. Sharing the screen isn't supported.
            val camera = video?.firstOrNull { it.source == PermissionDelegate.MediaSource.SOURCE_CAMERA }
            val microphone = audio?.firstOrNull { it.source == PermissionDelegate.MediaSource.SOURCE_MICROPHONE }
            val origin = SiteOrigin.of(uri)
            val asked = (video != null && camera == null) || (audio != null && microphone == null)
            if (origin == null || asked || (camera == null && microphone == null) || !shows(session)) {
                return callback.reject()
            }
            val wanted = buildSet {
                if (camera != null) add(SiteSetting.Camera)
                if (microphone != null) add(SiteSetting.Microphone)
            }
            raise(PermissionAsk(origin, wanted, onGrant = { callback.grant(camera, microphone) }, onDeny = callback::reject), callback)
        }

        /** The answer was for this request only: the next one asks again. */
        private fun forget(perm: PermissionDelegate.ContentPermission) {
            main.post { runCatching { runtime.storageController.setPermission(perm, PermissionDelegate.ContentPermission.VALUE_PROMPT) } }
        }
    }

    /** What the page's scripts and forms ask the person. */
    private inner class Prompts : PromptDelegate {
        /**
         * Shows [prompt]. A [script] dialog (an alert, a question, a text prompt) counts for
         * [dialogGuard], and one from a site the person stopped is dismissed at once.
         */
        private fun <P : PromptDelegate.BasePrompt> show(
            session: GeckoSession,
            prompt: P,
            script: Boolean = false,
            make: (PromptAnswer<P>) -> PagePrompt,
        ): GeckoResult<PromptResponse> {
            // The page on screen asks, not one still on its way.
            val site = displayHost(loadedUrl)
            val answer = PromptAnswer(prompt, onAnswered = { if (script) dialogGuard.ended() })
            // One at a time, and only from a page that is shown.
            if (asking || !shows(session) || (script && dialogGuard.refuses(site))) {
                answer.dismiss()
                return answer.result
            }
            val shown = make(answer)
            // The engine titles a script's dialog with the origin of the frame that called it
            // ("The page at https://ads.example says:"), so a frame of another site is named as
            // itself, not as the page. The guard still counts the page's dialogs.
            val caller = DIALOG_ORIGIN.find(prompt.title.orEmpty())?.value?.trimEnd('.', ':', ',', ')')
            shown.site = caller?.let(::displayHost)?.takeIf { script && it.isNotEmpty() } ?: site
            if (script) {
                shown.offersStop = dialogGuard.shows(site, restored = restoring || restoreDone)
                shown.onStop = { dialogGuard.block(site) }
            }
            prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
                override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) {
                    if (script) dialogGuard.ended()
                    if (this@Tab.prompt === shown) this@Tab.prompt = null
                }
            }
            this@Tab.prompt = shown
            return answer.result
        }

        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = show(session, prompt, script = true) { PagePrompt.Alert(it) }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = show(session, prompt, script = true) { PagePrompt.Confirm(it) }

        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = show(session, prompt, script = true) { PagePrompt.Text(it) }

        override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = show(session, prompt) { PagePrompt.LeavePage(it) }

        /** A folder reaches the engine only after the person agreed in Okapi's question ([FileChooserAsk]). */
        override fun onFolderUploadPrompt(session: GeckoSession, prompt: PromptDelegate.FolderUploadPrompt): GeckoResult<PromptResponse> =
            GeckoResult.fromValue(prompt.confirm(if (shows(session)) AllowOrDeny.ALLOW else AllowOrDeny.DENY))

        override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = show(session, prompt) { PagePrompt.Resend(it) }

        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = show(session, prompt) { PagePrompt.Choice(it) }

        override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt) = show(session, prompt) { PagePrompt.DateTime(it) }

        override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = show(session, prompt) { PagePrompt.Color(it) }

        /**
         * A pop-up the page opened without a tap stays blocked, unless the Profile allows the site
         * pop-ups. A shown page gets one notice, which a later pop-up doesn't replace or bring
         * back once dismissed, so the page can't keep it under the person's finger.
         */
        override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> {
            val site = SiteOrigin.of(loadedUrl)
            if (site != null && popupsFor(site)) return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))
            if (!shows(session) || site == null || blockedPopup != null || popupNoticeDismissed) {
                return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
            }
            // The answer waits for the person: "Show" lets the engine open it as the page asked.
            val answer = GeckoResult<PromptResponse>()
            blockedPopup = BlockedPopup(site, prompt.targetUri?.takeIf { WebAddress.isWebAddress(it) }) { open ->
                answer.complete(prompt.confirm(if (open) AllowOrDeny.ALLOW else AllowOrDeny.DENY))
            }
            return answer
        }

        /**
         * A frame of another site moved the whole page without a tap, as a frame-buster or a
         * payment check does, and the engine held it back. The page gets the same one notice as a
         * blocked pop-up, naming where the page would go, and "Open" lets it go there.
         */
        override fun onRedirectPrompt(session: GeckoSession, prompt: PromptDelegate.RedirectPrompt): GeckoResult<PromptResponse> {
            val target = prompt.targetUri?.takeIf { WebAddress.isWebAddress(it) }
            val site = target?.let { SiteOrigin.of(it) }
            if (!shows(session) || site == null || blockedPopup != null || popupNoticeDismissed) {
                return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
            }
            val answer = GeckoResult<PromptResponse>()
            blockedPopup = BlockedPopup(site, target, redirect = true) { go ->
                answer.complete(prompt.confirm(if (go) AllowOrDeny.ALLOW else AllowOrDeny.DENY))
            }
            return answer
        }

        /**
         * The engine saw the page send a sign-in form and asks to save it. Okapi keeps no
         * passwords: it declines, and the password manager, if there is one, offers through
         * Android Autofill. The login it was given is let go of here.
         */
        override fun onLoginSave(
            session: GeckoSession,
            request: PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.LoginSaveOption>,
        ): GeckoResult<PromptResponse> {
            if (!profile.isPrivate && shows(session)) signedIn = true
            return GeckoResult.fromValue(request.dismiss())
        }

        /** The page's own Share button, through Android's share sheet. */
        override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptResponse> {
            val text = listOfNotNull(prompt.text?.takeIf { it.isNotBlank() }, prompt.uri?.takeIf { it.isNotBlank() }).joinToString(" ")
            if (text.isEmpty()) return GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.FAILURE))
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
                .apply { prompt.title?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_TITLE, it) } }
            return try {
                context.startActivity(shareSheet(context, send))
                GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.SUCCESS))
            } catch (_: ActivityNotFoundException) {
                GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.FAILURE))
            }
        }

        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            val answer = PromptAnswer(prompt)
            // One at a time, and only from a page that is shown. A folder only from Android 11
            // on: before, GeckoView reads its files by path, which Okapi may not read.
            val folder = prompt.type == PromptDelegate.FilePrompt.Type.FOLDER && android.os.Build.VERSION.SDK_INT < 30
            if (asking || folder || !shows(session)) {
                // A tap on a folder field would otherwise do nothing at all, so the person hears why.
                if (folder && !asking && shows(session)) {
                    android.widget.Toast.makeText(context, app.jrny.browser.R.string.folder_upload_unsupported, android.widget.Toast.LENGTH_LONG).show()
                }
                answer.dismiss()
            } else {
                fileChooser = FileChooserAsk(context, answer, profile, scope) { asked ->
                    // As the page's own question: one at a time, and only while its page shows.
                    if (shows(session) && this@Tab.prompt == null) {
                        asked.site = displayHost(loadedUrl)
                        this@Tab.prompt = asked
                    } else {
                        asked.dismiss()
                    }
                }
            }
            return answer.result
        }

        /**
         * A site asks for a certificate that identifies the person (SPEC, "Client certificates"):
         * the one the Profile chose for the host before goes at once, and otherwise the person
         * picks one in Android's chooser once the Tab shows. A request of an old session, or one
         * while another question is open, gets none.
         */
        override fun onRequestCertificate(session: GeckoSession, request: PromptDelegate.CertificateRequest): GeckoResult<PromptResponse> {
            val answer = PromptAnswer(request)
            val host = request.host
            val kept = ClientCertificates.chosen(profile.name, host)
            val same = (listOfNotNull(clientCertificate) + laterCertificates).firstOrNull { it.host == host }
            when {
                session != this@Tab.session -> answer.dismiss()
                kept != null -> answer.confirm { it.confirm(kept) }
                same != null -> same.alsoAnswers(answer)
                else -> {
                    // Over another question too: the chooser waits for it (otherAsk).
                    val ask = ClientCertificateAsk(host, request.issuers, profile.isPrivate, profile.name, answer)
                    if (clientCertificate == null) clientCertificate = ask else laterCertificates += ask
                }
            }
            return answer.result
        }

        override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt): GeckoResult<PromptResponse> {
            val answer = PromptAnswer(prompt)
            // Only from a page that is shown, and not over another question. A new sign-in
            // replaces the one before.
            if (!shows(session) || (asking && httpAuth == null)) {
                answer.dismiss()
                return answer.result
            }
            httpAuth?.cancel()
            val asker = prompt.authOptions.uri.orEmpty()
            val uri = asker.toUri()
            val host = uri.host.orEmpty().ifEmpty { asker }
            val realm = SignInRealm.of(prompt.message)
            val options = prompt.authOptions
            httpAuth = HttpAuthAsk(
                host,
                if (uri.scheme != null && uri.host != null) "${uri.scheme}://${uri.host}" else host,
                realm,
                answer,
                retry = options.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED != 0,
                page = displayHost.takeIf { options.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.CROSS_ORIGIN_SUB_RESOURCE != 0 && it != host },
                unencrypted = options.level == PromptDelegate.AuthPrompt.AuthOptions.Level.NONE,
                passwordOnly = options.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0,
                private = profile.isPrivate,
            )
            return answer.result
        }
    }

    // Last, once every property above has its first value.
    init {
        if (window == null) {
            open(session, bridge)
        } else {
            // The window starts as an empty page its opener may write into, whatever address it
            // asked for: that address shows only once its page arrives.
            url = "about:blank"
            loadedUrl = "about:blank"
            applyMode(session, wantsDesktop(SiteOrigin.of(window)))
            applyScripts(session, window)
            attachWhenOpen(WINDOW_OPEN_POLLS)
        }
    }

    private companion object {
        /** The scheme of any address, `mailto:` and `data:` too, lowercased. */
        fun schemeOf(uri: String): String? = runCatching { uri.toUri().scheme?.lowercase() }.getOrNull()

        const val SCROLL_RETRIES = 5

        /** How long a page has to stay, after it stops loading, to count as seen and not a redirect's stop. */
        const val REDIRECT_GRACE_MS = 500L

        /** How long a load with click ids waits for its page to say whether a form of it posts there. */
        const val FORM_ASK_MS = 1_000L
        const val SCROLL_RETRY_MS = 150L

        /** How long after its print dialog closes a page's next request to print is ignored. */
        const val PRINT_QUIET_MS = 5_000L

        /** How soon after loading again by itself a page that dies again counts as crashing. */
        const val REVIVED_MS = 30_000L

        /** How long [holdForWipe] waits at most for a page to unload. */
        const val HOLD_MS = 2_000L

        /** How long [holdForWipe] waits at most for the engine to describe the page as it is now. */
        const val FLUSH_MS = 1_000L

        /** How long the engine may take to bring back kept pages before a load asked for meanwhile goes anyway. */
        const val RESTORE_ARRIVES_MS = 5_000L
        /** How often, and how long, a new window's Tab waits for the engine to open its session: 2 seconds. */
        const val WINDOW_OPEN_POLLS = 100
        const val WINDOW_OPEN_POLL_MS = 20L

        /** The calling frame's origin in the engine's title for a script dialog, in any of its languages. */
        val DIALOG_ORIGIN = Regex("[a-z][a-z0-9+.-]*://[^\\s\"'“”«»„]+", RegexOption.IGNORE_CASE)
    }
}

private typealias Uri = android.net.Uri

/**
 * What the person is holding on the page: a link, an image, a video or audio, or an image or a
 * video that is a link. [linkText] is the link's text, when it has any.
 */
data class PressedItem(val link: String?, val image: String?, val linkText: String? = null, val media: PressedMedia? = null)

/** A video or audio element the person holds, by the web address of what it plays. */
data class PressedMedia(val address: String, val video: Boolean)

/**
 * A pop-up the page at [site] opened without a tap, blocked (SPEC, "New windows"). [target] is
 * the web address it asked for, or null for one with none, such as an empty window the page
 * would write into, which can't be opened again. With [redirect], it is instead a frame's move
 * of the whole page to [target], and [site] is where the page would go.
 */
class BlockedPopup(val site: SiteOrigin, val target: String?, val redirect: Boolean = false, private val reply: (open: Boolean) -> Unit) {
    private var answered = false

    /** Opens it, or keeps it blocked. Only the first answer counts. */
    fun answer(open: Boolean) {
        if (answered) return
        answered = true
        reply(open)
    }
}

/**
 * The certificate the site at [host] and [port] showed for [url], which the engine refused (SPEC,
 * "Error pages"), with what is wrong with it, the engine's error [code], and whether the person
 * may let it through ([canContinue]): only on a device of their own.
 */
class RefusedCertificate(
    val url: String,
    val host: String,
    val port: Int,
    val certificate: java.security.cert.X509Certificate,
    val category: Int? = null,
    val code: String = "",
    val canContinue: Boolean = true,
) {
    val problems: List<CertificateExceptions.Problem> get() = CertificateExceptions.problemsOf(certificate, host, category)
}

/** A page Safe Browsing stopped, at [url] on [host], and what it is reported for. */
class DangerousSite(val url: String, val host: String, val danger: Danger) {
    enum class Danger { Deceptive, Malware, Unwanted }

    companion object {
        /** [uri]'s failed load, when Safe Browsing stopped it, or null for any other error. */
        fun of(uri: String, error: WebRequestError): DangerousSite? {
            if (error.category != WebRequestError.ERROR_CATEGORY_SAFEBROWSING) return null
            val danger = when (error.code) {
                WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI -> Danger.Deceptive
                WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI -> Danger.Unwanted
                else -> Danger.Malware
            }
            return DangerousSite(uri, runCatching { uri.toUri().host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: uri, danger)
        }
    }
}

/** A page at [host] and [port] that didn't open for its certificate. */
class RefusedPage(val url: String, val host: String, val port: Int) {
    companion object {
        /**
         * [uri]'s failed load, when its certificate was refused, or null for any other error, such
         * as a connection that failed for another reason. A host the engine knows from HSTS fails
         * with an error of its own, and its page gets "Details" too. GeckoView 162 gives no
         * certificate with the error, so "Details" reads it again.
         */
        fun of(uri: String, error: WebRequestError): RefusedPage? {
            if (error.code != WebRequestError.ERROR_SECURITY_BAD_CERT && error.code != WebRequestError.ERROR_BAD_HSTS_CERT) return null
            val address = runCatching { uri.toUri() }.getOrNull() ?: return null
            if (address.scheme?.lowercase() != "https") return null
            val host = address.host?.takeIf { it.isNotEmpty() } ?: return null
            return RefusedPage(uri, host, address.port.takeIf { it > 0 } ?: 443)
        }

        /** The page at [uri], when another store than [profile]'s let its certificate through ([CertificateExceptions.heldElsewhere]). */
        fun ifHeldElsewhere(profile: WebProfile, uri: String): RefusedPage? {
            val address = runCatching { uri.toUri() }.getOrNull() ?: return null
            if (address.scheme?.lowercase() != "https") return null
            val host = address.host ?: return null
            val port = address.port.takeIf { it > 0 } ?: 443
            return RefusedPage(uri, host, port).takeIf { CertificateExceptions.heldElsewhere(profile, host, port) }
        }
    }
}
