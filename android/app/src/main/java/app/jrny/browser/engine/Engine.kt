package app.jrny.browser.engine

import android.app.Application
import android.content.Context
import android.os.Looper
import app.jrny.browser.BuildConfig
import app.jrny.browser.tab.FullscreenOrientation
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import java.io.File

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
            // A page's web app manifest, fetched from its own site, for Add to Home screen (SPEC, "Web apps").
            .webManifest(true)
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
                    // Bounce trackers are only recorded, as in Firefox for Android: a purge would sign
                    // people out of a provider they reach only by redirect (SPEC, "Bounce tracking").
                    .bounceTrackingProtectionMode(ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED_DRY_RUN)
                    .build(),
            )
            // Site isolation: each site of each Profile, and of each Private Tab store, gets page
            // processes of its own, and each runs as an isolated Android process, started from the
            // app's own zygote, without the app's files or permissions (SPEC, "Profiles"; ADR 0019).
            .fissionEnabled(true)
            .appZygoteProcessEnabled(true)
            .build()
        deleteFormHistory(app)
        val created = GeckoRuntime.create(app, settings)
        runtime = created
        // Every site gets its own processes, not only those the engine counts as high value. It is
        // GeckoView 162's default; naming it keeps it if an engine update would change that (ADR 0019).
        created.settings.setWebContentIsolationStrategy(GeckoRuntimeSettings.STRATEGY_ISOLATE_EVERYTHING)
        // Ordinary Profiles get the engine's baseline fingerprinting protection with the targets
        // Firefox for Android has for normal browsing from 160: canvas readings that differ by site
        // and by Profile, the screen without its bars, and the touch points rounded (SPEC,
        // "Fingerprinters and cryptominers"). GeckoView 162's baseline has them already; naming
        // them keeps them if an engine update or Mozilla's experiments would drop them. Private
        // Tabs keep the stronger protection, the engine's default.
        created.settings.setBaselineFingerprintingProtection(true)
        created.settings.setBaselineFingerprintingProtectionOverrides(BASELINE_FINGERPRINTING)
        // A fullscreen page may lock the screen's orientation, until fullscreen ends (SPEC, "Fullscreen video").
        created.orientationController.delegate = FullscreenOrientation
        setPrefs()
        installBridge(created)
        Extensions.start(created, app)
        return created
    }

    /** What the baseline fingerprinting protection adds in ordinary Profiles; the names are the engine's (RFPTargets.inc). */
    const val BASELINE_FINGERPRINTING = "+EfficientCanvasRandomization,+ScreenAvailToResolution,+MaxTouchPointsCollapse"

    /** Whether the engine downloads Google's Safe Browsing lists, as last set in this process. */
    private var googleLists: Boolean? = null

    /** The languages sites were last asked for in this process, empty for the device's. */
    private var appliedLanguages: List<String>? = null

    /** The engine preference that the Accept-Language header and navigator.languages come from. */
    private const val ACCEPT_LANGUAGES = "intl.accept_languages"

    /** The languages last given to the engine to translate always, in this process. */
    private var appliedAlways: Set<String>? = null

    /**
     * Applies [pages] to every page, open or not: these settings belong to the whole engine.
     *
     * Safe Browsing off stops every contact with Google: pages aren't checked, and Google's lists
     * are no longer downloaded, which GeckoView's own setting leaves on. Mozilla's list of harmful
     * extensions stays on, since it comes from Remote Settings, not from Google (SPEC, "What the
     * engine contacts by itself").
     */
    @androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    fun applyPageSettings(context: Context, pages: PageSettings) {
        val settings = runtime(context).settings
        // The engine follows Android's font size by itself, and takes no factor while it does.
        val zoom = pages.textZoom
        if (settings.automaticFontSizeAdjustment != (zoom == null)) settings.setAutomaticFontSizeAdjustment(zoom == null)
        if (zoom != null && settings.fontSizeFactor != zoom / 100f) settings.setFontSizeFactor(zoom / 100f)
        val categories = if (pages.safeBrowsing) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.HARMFULADDON
        if (settings.contentBlocking.safeBrowsingCategories != categories) settings.contentBlocking.setSafeBrowsing(categories)
        // A user preference outlives the process, so it is set once in each, whichever way it goes.
        if (googleLists != pages.safeBrowsing) {
            googleLists = pages.safeBrowsing
            for (name in GOOGLE_LIST_UPDATES) {
                GeckoPreferenceController.setGeckoPref(name, pages.safeBrowsing, GeckoPreferenceController.PREF_BRANCH_USER)
            }
        }
        val scheme = if (pages.dark) GeckoRuntimeSettings.COLOR_SCHEME_DARK else GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        if (settings.preferredColorScheme != scheme) settings.setPreferredColorScheme(scheme)
        // HTTPS-Only: an http address is upgraded, and one that has no secure connection fails
        // with ERROR_HTTPS_ONLY instead of falling back (SPEC, "Secure connections").
        val insecure = if (pages.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL
        if (settings.allowInsecureConnections != insecure) settings.setAllowInsecureConnections(insecure)
        // The engine keeps these languages in its own preferences; Okapi's settings say which.
        if (appliedAlways != pages.alwaysTranslate) {
            appliedAlways = pages.alwaysTranslate
            Translations.translateAlways(pages.alwaysTranslate)
        }
        // Sites are asked for these languages in the Accept-Language header and navigator.languages.
        // The engine's own language, for its dates and numbers in pages, stays the app's.
        if (appliedLanguages != pages.websiteLanguages) {
            val first = appliedLanguages == null
            appliedLanguages = pages.websiteLanguages
            when {
                pages.websiteLanguages.isNotEmpty() -> GeckoPreferenceController.setGeckoPref(ACCEPT_LANGUAGES, pages.websiteLanguages.joinToString(","), GeckoPreferenceController.PREF_BRANCH_USER)
                // Giving the engine its locales again makes it work out the device's list, as it does as it starts.
                !first -> settings.setLocales(settings.locales)
            }
        }
        // Global Privacy Control: pages are told the person doesn't want their data sold or shared.
        if (settings.globalPrivacyControl != pages.globalPrivacyControl) settings.setGlobalPrivacyControl(pages.globalPrivacyControl)
        // The engine reads the authorities a person installed (AndroidCAStore's "user:" entries) only with this on.
        if (settings.enterpriseRootsEnabled != pages.deviceCertificates) settings.setEnterpriseRootsEnabled(pages.deviceCertificates)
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
        runtime(context).settings.contentBlocking.safeBrowsingCategories and ContentBlocking.SafeBrowsing.PHISHING != 0

    /** The engine preferences that download Google's Safe Browsing lists. */
    internal val GOOGLE_LIST_UPDATES = listOf("browser.safebrowsing.features.phishing.update", "browser.safebrowsing.features.malware.update")

    /** Sets [PREFS], the engine preferences GeckoView has no setting for. */
    @androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    private fun setPrefs() {
        for ((name, value) in PREFS) {
            GeckoPreferenceController.setGeckoPref(name, value, GeckoPreferenceController.PREF_BRANCH_DEFAULT)
        }
    }

    /**
     * The engine preferences Okapi sets.
     * - A PDF the site sends as a file to save (an attachment) is offered as a download, as any
     *   file is; one it sends as a page still shows in the engine's PDF viewer (SPEC, "Browsing
     *   features").
     * - The engine's network checks are off: a plain-http fetch from firefox-portal-detection.com
     *   and DNS lookups of example.org, cloudflare-dns.com and ipv4only.arpa, which Android already
     *   makes for every app. So is the fetch of each added extension's store listing from
     *   services.addons.mozilla.org, which Okapi never shows (SPEC, "What the engine contacts by
     *   itself").
     * - Form history is off: the engine would keep what people type into forms, every Profile's in
     *   one file for 180 days, and Okapi never offers it (SPEC, "Data protection").
     * - HTTPS-First: every http address, in normal and Private Tabs, is tried over https first,
     *   and the engine falls back to http by itself when the site has no secure connection
     *   (SPEC, "Secure connections").
     * - A site embedded in a page that asks for its cookies there (the Storage Access API) is
     *   never given them by the engine alone: the person is asked. Sign-in popups and sign-in
     *   redirects still get them without asking, as in Firefox (SPEC, "Data protection").
     * - Web Authentication (passkeys and security keys) is off, so pages see no
     *   `PublicKeyCredential` and offer their other sign-ins. GeckoView 162 hands every request to
     *   `WebAuthnTokenManager`, whose class needs Google's FIDO library to load, even on its way to
     *   Android's Credential Manager. The build leaves that library out (ADR 0002), so one call
     *   from any page ended the whole app (SPEC, "Browsing features", ADR 0017).
     */
    internal val PREFS = mapOf(
        "browser.download.open_pdf_attachments_inline" to false,
        "pdfjs.handleOctetStream" to false,
        "pdfjs.openAttachmentsInNewTab" to false,
        "network.connectivity-service.enabled" to false,
        "extensions.getAddons.cache.enabled" to false,
        "browser.formfill.enable" to false,
        "dom.security.https_first" to true,
        "dom.security.https_first_pbm" to true,
        "dom.storage_access.auto_grants" to false,
        "security.webauth.webauthn" to false,
    )

    /**
     * Deletes the form history the engine kept before Okapi turned it off ([PREFS]). Its file
     * holds every Profile's entries at once, and no call of GeckoView's clears it. Runs before
     * Gecko opens the file, at every start.
     */
    internal fun deleteFormHistory(app: Context) {
        File(app.filesDir, "mozilla").walkTopDown().maxDepth(2)
            .filter { it.isFile && it.name.startsWith("formhistory.sqlite") }
            .forEach { it.delete() }
    }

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
     * Gecko has started ([whenStarted]). GeckoView's own call gives no word when the wipe is done,
     * so the built-in extension makes the engine's same wipe and answers once every part of it
     * has finished; [done] then gets true. Without the extension, as in the first moments after a
     * start, GeckoView's call does it, and [done] gets false right after it is handed over. An
     * extension that hasn't answered within [CLEAR_WAIT_MS] counts as absent, so every caller
     * gets an answer, and the pages it holds come back.
     */
    fun clearContext(
        context: Context,
        contextId: String,
        done: (finished: Boolean) -> Unit = {},
        /** The built-in extension's wipe; a test gives one that never answers. */
        wipe: (contextId: String, then: (Boolean) -> Unit) -> Unit = InsecureSites::clearContext,
        waitMs: Long = CLEAR_WAIT_MS,
    ) {
        val storage = runtime(context).storageController
        // The certificates the person chose for its sites go too (SPEC, "Client certificates").
        app.jrny.browser.tab.ClientCertificates.forget(contextId)
        // And the engine's own memory of them, which its wipe of the context leaves.
        InsecureSites.forgetClientCertificates(contextId)
        var answered = false
        val answer = { finished: Boolean ->
            if (!answered) {
                answered = true
                if (!finished) storage.clearDataForSessionContext(contextId)
                done(finished)
            }
        }
        android.os.Handler(Looper.getMainLooper()).postDelayed({ answer(false) }, waitMs)
        whenStarted { wipe(contextId, answer) }
    }

    /** How long a wipe waits for the built-in extension's answer; GeckoView's own call then does a whole store's. */
    const val CLEAR_WAIT_MS = 15_000L

    /**
     * Blocks fingerprinters and cryptominers again on every site the store [contextId] let load
     * them (SPEC, "Clear browsing data"), with the value "Block fingerprinters" sets.
     */
    fun clearTrackingExceptions(context: Context, contextId: String) {
        val storage = runtime(context).storageController
        whenStarted {
            storage.getAllPermissions().accept { all ->
                all.orEmpty()
                    .filter { it.permission == PermissionDelegate.PERMISSION_TRACKING && it.contextId == contextId }
                    .forEach { storage.setPermission(it, PermissionDelegate.ContentPermission.VALUE_DENY) }
            }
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
    /** The languages the engine translates as their pages load (SPEC, "Translate pages"). */
    val alwaysTranslate: Set<String> = emptySet(),
    /** Whether certificate authorities installed in Android's settings are trusted (SPEC, "Connection security"). */
    val deviceCertificates: Boolean = false,
    /** The languages sites are asked for, or empty for the device's (SPEC, "Languages for websites"). */
    val websiteLanguages: List<String> = emptyList(),
)

/**
 * Whether the app's [theme] is dark, and whether [pages] are shown dark: "Darken pages" is on and
 * the theme is dark (SPEC, "Dark pages"). Okapi's own pages, such as an error page, follow the theme.
 */
data class Darkness(val theme: Boolean = false, val pages: Boolean = false)

/** How dark the app and its pages are, with [deviceDark] for a theme that follows the device. */
fun app.jrny.browser.settings.Settings.darkness(deviceDark: Boolean): Darkness {
    val dark = when (theme) {
        app.jrny.browser.settings.ThemeChoice.Dark -> true
        app.jrny.browser.settings.ThemeChoice.Light -> false
        app.jrny.browser.settings.ThemeChoice.System -> deviceDark
    }
    return Darkness(theme = dark, pages = darkenPages && dark)
}

/** The engine's part of these settings, which every window that shows pages gives it. */
fun app.jrny.browser.settings.Settings.pageSettings(deviceDark: Boolean): PageSettings =
    PageSettings(textZoom.takeUnless { textFollowsDevice }, safeBrowsing, darkness(deviceDark).pages, httpsOnly, globalPrivacyControl, secureDns.address, secureDns.strict, alwaysTranslate, trustDeviceCertificates, websiteLanguages)
