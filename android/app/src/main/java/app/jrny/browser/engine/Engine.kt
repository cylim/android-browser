package app.jrny.browser.engine

import android.app.Application
import android.content.Context
import android.os.Looper
import app.jrny.browser.BuildConfig
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension

/**
 * The browser engine: one GeckoView runtime for the whole app (ADR 0006). Every Tab's
 * GeckoSession runs in it, and each Profile is a session context inside it (ADR 0004).
 *
 * Create and use it on the main thread, and only in the app's main process: GeckoView's content
 * processes start the Application too, and must not start a second runtime.
 */
object Engine {
    private var runtime: GeckoRuntime? = null

    /** The built-in extension that lets Okapi talk to pages ([PageBridge]), once it is installed. */
    private var bridge: WebExtension? = null

    private val waitingForBridge = mutableListOf<(WebExtension) -> Unit>()

    /** True once Gecko has started and answered the bridge's install, whether it worked or not. */
    private var started = false

    private val waitingForStart = mutableListOf<() -> Unit>()

    /** The runtime, made on first use with the app's settings for every page. */
    fun runtime(context: Context): GeckoRuntime {
        check(Looper.myLooper() == Looper.getMainLooper()) { "GeckoRuntime on the main thread only" }
        runtime?.let { return it }
        val app = context.applicationContext
        val settings = GeckoRuntimeSettings.Builder()
            // Page console output, and GeckoView's own messages with page addresses in them, stay
            // out of the system log (SPEC, "Data protection").
            .consoleOutput(false)
            .debugLogging(false)
            .remoteDebuggingEnabled(BuildConfig.DEBUG)
            .aboutConfigEnabled(false)
            .extensionsWebAPIEnabled(false)
            // Okapi keeps no passwords itself; Android Autofill fills them (SPEC, "Browsing features").
            .loginAutofillEnabled(false)
            // Pinch zoom works on every page, also one that asks to stop it (SPEC, "Text size").
            .forceUserScalableEnabled(true)
            .doubleTapZoomingEnabled(true)
            .inputAutoZoomEnabled(true)
            .preferredColorScheme(GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM)
            // On by default, before the app's settings arrive (SPEC, "Global Privacy Control").
            .globalPrivacyControlEnabled(true)
            .contentBlocking(
                ContentBlocking.Settings.Builder()
                    // Sites can't follow the person across sites with cookies: each site gets its own
                    // jar for what it embeds (Total Cookie Protection). Sign-in popups still work.
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    // uBlock Origin, a default extension, blocks ads and trackers (ADR 0008). The
                    // engine blocks only the fingerprinters and cryptominers on its own lists, as
                    // Firefox for Android does by default (SPEC, "Fingerprinters and cryptominers").
                    .antiTracking(ContentBlocking.AntiTracking.FINGERPRINTING or ContentBlocking.AntiTracking.CRYPTOMINING)
                    .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.NONE)
                    .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                    .build(),
            )
            .build()
        val created = GeckoRuntime.create(app, settings)
        runtime = created
        setPrefs()
        installBridge(created)
        Extensions.start(created, app)
        return created
    }

    /**
     * Applies [pages] to every page, open or not: these settings belong to the whole engine.
     */
    fun applyPageSettings(context: Context, pages: PageSettings) {
        val settings = runtime(context).settings
        // The engine follows Android's font size by itself, and takes no factor while it does.
        val zoom = pages.textZoom
        if (settings.automaticFontSizeAdjustment != (zoom == null)) settings.setAutomaticFontSizeAdjustment(zoom == null)
        if (zoom != null && settings.fontSizeFactor != zoom / 100f) settings.setFontSizeFactor(zoom / 100f)
        val categories = if (pages.safeBrowsing) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE
        if (settings.contentBlocking.safeBrowsingCategories != categories) settings.contentBlocking.setSafeBrowsing(categories)
        val scheme = if (pages.dark) GeckoRuntimeSettings.COLOR_SCHEME_DARK else GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        if (settings.preferredColorScheme != scheme) settings.setPreferredColorScheme(scheme)
        // HTTPS-Only: an http address is upgraded, and one that has no secure connection fails
        // with ERROR_HTTPS_ONLY instead of falling back (SPEC, "Secure connections").
        val insecure = if (pages.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL
        if (settings.allowInsecureConnections != insecure) settings.setAllowInsecureConnections(insecure)
        // Global Privacy Control: pages are told the person doesn't want their data sold or shared.
        if (settings.globalPrivacyControl != pages.globalPrivacyControl) settings.setGlobalPrivacyControl(pages.globalPrivacyControl)
        // Secure DNS: the engine asks the chosen resolver over https, and with [PageSettings.dnsStrict]
        // never the network's own (SPEC, "Secure DNS").
        val resolver = pages.dnsResolver
        val mode = when {
            resolver == null -> GeckoRuntimeSettings.TRR_MODE_OFF
            pages.dnsStrict -> GeckoRuntimeSettings.TRR_MODE_ONLY
            else -> GeckoRuntimeSettings.TRR_MODE_FIRST
        }
        // GeckoView's getters for these throw until they are set, so Okapi keeps what it set.
        if (appliedDns != resolver to mode) {
            if (resolver != null) settings.setTrustedRecursiveResolverUri(resolver)
            settings.setTrustedRecursiveResolverMode(mode)
            appliedDns = resolver to mode
        }
    }

    /** The Secure DNS resolver and mode last given to the engine, or null before any. */
    private var appliedDns: Pair<String?, Int>? = null

    /** True while Safe Browsing checks pages. */
    fun safeBrowsing(context: Context): Boolean =
        runtime(context).settings.contentBlocking.safeBrowsingCategories != ContentBlocking.SafeBrowsing.NONE

    /**
     * Engine preferences GeckoView has no setting for:
     * - A PDF the site sends as a file to save (an attachment) is offered as a download, as any
     *   file is; one it sends as a page still shows in the engine's PDF viewer (SPEC, "Browsing
     *   features").
     * - HTTPS-First: every http address, in normal and Private Tabs, is tried over https first,
     *   and the engine falls back to http by itself when the site has no secure connection
     *   (SPEC, "Secure connections").
     * - A site embedded in a page that asks for its cookies there (the Storage Access API) is
     *   never given them by the engine alone: the person is asked. Sign-in popups and sign-in
     *   redirects still get them without asking, as in Firefox (SPEC, "Data protection").
     */
    @androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    private fun setPrefs() {
        for (name in PDF_ATTACHMENT_PREFS) {
            GeckoPreferenceController.setGeckoPref(name, false, GeckoPreferenceController.PREF_BRANCH_DEFAULT)
        }
        for (name in HTTPS_FIRST_PREFS) {
            GeckoPreferenceController.setGeckoPref(name, true, GeckoPreferenceController.PREF_BRANCH_DEFAULT)
        }
        GeckoPreferenceController.setGeckoPref("dom.storage_access.auto_grants", false, GeckoPreferenceController.PREF_BRANCH_DEFAULT)
    }

    private val HTTPS_FIRST_PREFS = listOf("dom.security.https_first", "dom.security.https_first_pbm")

    /** The engine's preferences that open a PDF attachment in its viewer, all turned off. */
    internal val PDF_ATTACHMENT_PREFS = listOf("browser.download.open_pdf_attachments_inline", "pdfjs.handleOctetStream", "pdfjs.openAttachmentsInNewTab")

    /** Runs [then] with the bridge extension, now if it is installed, else once it is. */
    fun withBridge(then: (WebExtension) -> Unit) {
        val ready = bridge
        if (ready != null) then(ready) else waitingForBridge += then
    }

    private fun installBridge(runtime: GeckoRuntime) {
        runtime.webExtensionController.ensureBuiltIn(PageBridge.LOCATION, PageBridge.ID).accept({ extension ->
            if (extension != null) {
                bridge = extension
                InsecureSites.listen(extension)
                val waiting = waitingForBridge.toList()
                waitingForBridge.clear()
                waiting.forEach { it(extension) }
            }
            markStarted()
        }, {
            // Pages still load; only icons, dark pages and files from the page wait for it.
            markStarted()
        })
    }

    /** Gecko answers the install only once it has started, so either answer means it has. */
    private fun markStarted() {
        if (started) return
        started = true
        val waiting = waitingForStart.toList()
        waitingForStart.clear()
        waiting.forEach { it() }
    }

    /**
     * Deletes everything the session context [contextId] keeps: cookies, site storage, cache.
     * One asked for before Gecko has started might not reach it, so it is handed over only once
     * Gecko has started ([whenStarted]). GeckoView gives no word when the wipe is done; [handedOver]
     * runs right after it is handed over.
     */
    fun clearContext(context: Context, contextId: String, handedOver: () -> Unit = {}) {
        val storage = runtime(context).storageController
        whenStarted {
            storage.clearDataForSessionContext(contextId)
            handedOver()
        }
    }

    /**
     * Runs [then] once Gecko has started, now if it has. GeckoView has no call for that; it
     * answers the built-in extension's install once it has, whether the install worked or not.
     */
    private fun whenStarted(then: () -> Unit) {
        if (started) then() else waitingForStart += then
    }

    /**
     * Clears the engine's cache of pages and images. The cache is kept apart for each Profile, so no
     * Profile can read another's, but it can only be cleared for all of them at once.
     */
    fun clearCaches(context: Context) {
        runtime(context).storageController.clearData(StorageController.ClearFlags.ALL_CACHES)
    }

    /** True in the app's own process, where the runtime may live; false in GeckoView's content processes. */
    fun isMainProcess(app: Application): Boolean = Application.getProcessName() == app.packageName
}

/** The app's settings that belong to the engine, so to every page at once. */
data class PageSettings(
    /** How large pages' text is, in percent, or null to follow Android's font size (SPEC, "Text size"). */
    val textZoom: Int?,
    /** Whether Safe Browsing checks pages. */
    val safeBrowsing: Boolean,
    /** Whether pages are asked for their dark theme (SPEC, "Dark pages"). */
    val dark: Boolean,
    /** Whether only secure connections open: an http page that has no https one doesn't (SPEC, "Secure connections"). */
    val httpsOnly: Boolean = false,
    /** Whether pages are told not to sell or share the person's data (SPEC, "Global Privacy Control"). */
    val globalPrivacyControl: Boolean = true,
    /** The Secure DNS resolver's address, or null while Secure DNS is off (SPEC, "Secure DNS"). */
    val dnsResolver: String? = null,
    /** Whether pages load only through [dnsResolver], never the network's own resolver. */
    val dnsStrict: Boolean = false,
)
