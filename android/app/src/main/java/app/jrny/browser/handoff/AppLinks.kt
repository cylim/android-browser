package app.jrny.browser.handoff

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import app.jrny.browser.address.WebAddress
import java.net.URISyntaxException

/**
 * A link a page opened that belongs to another app, ready to hand over (SPEC, "Links to other
 * apps"). Only the link goes: the intent is rebuilt so that a page can't name a component, add a
 * selector, or pass on access to the app's files.
 */
class AppLink private constructor(
    /** The address the page opened, as it was. */
    val url: String,
    val scheme: String,
    private val intent: Intent?,
    /** The web address an `intent:` link names for when no app can open it, or null. */
    val fallback: String?,
    /** The web address an `intent:` link carries itself, which stays in the Tab, or null. */
    val webAddress: String?,
    /** For a web link ([forWeb]), the one app that opens it, or null when several do. */
    private val app: String? = null,
    /** The app store's page for the app the link names, once no app opened it, or null. */
    private val store: Intent? = null,
) {
    /** The name of the app that would open it, when Android tells the app which one. */
    fun appName(context: Context): String? {
        // A browser is the default for a web link: only the app found for it is named.
        if (WebAddress.isWebScheme(scheme)) return app
        val target = intent ?: return null
        val info = context.packageManager.resolveActivity(target, PackageManager.MATCH_DEFAULT_ONLY) ?: return null
        // Android's own chooser stands in when several apps could open it: no one app to name.
        if (info.activityInfo.packageName == "android") return null
        return info.loadLabel(context.packageManager).toString().takeIf { it.isNotBlank() }
    }

    /** False for a link that can't be handed to any app: a broken `intent:` link, or one that failed to open. */
    val openable: Boolean get() = intent != null

    /**
     * The same link, known now to open in no app: the bar says so. When the link names its app
     * and an app store on the device can show that app, the bar offers its page there.
     */
    fun unopenable(context: Context): AppLink {
        val named = intent?.`package`?.takeIf { it.matches(PACKAGE) }
        val page = named?.let { browsable(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$it"))) }
            ?.takeIf { context.packageManager.queryIntentActivities(it, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty() }
        return AppLink(url, scheme, null, fallback = null, webAddress = null, app = app, store = page)
    }

    /** True for a link no app opened whose app an app store can show. */
    val inStore: Boolean get() = store != null

    /** Opens the app store's page for the link's app. False when that failed. */
    fun openStore(context: Context): Boolean = store?.let { start(context, it) } ?: false

    /** Hands the link to its app. False when no app can open it. */
    fun open(context: Context): Boolean = intent?.let { start(context, it) } ?: false

    private fun start(context: Context, target: Intent): Boolean = try {
        context.startActivity(target)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    companion object {
        /** The link at [url] as a handoff, or null when it is no link to another app. */
        fun of(context: Context, url: String): AppLink? {
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (!HandoffRules.isForAnotherApp(scheme)) return null
            if (scheme != "intent") {
                // As other browsers send them: apps that may be opened from a browser take phone,
                // mail, message and map links as a view of the link.
                val view = browsable(Intent(Intent.ACTION_VIEW, uri))
                // Where Android shows Okapi the apps (every app before Android 11, else only for the
                // schemes the manifest lists), a link that no app opens offers no Open: the bar says
                // so at once. For another scheme Okapi can't know until Open.
                val seen = Build.VERSION.SDK_INT < 30 || scheme in LISTED_SCHEMES
                if (seen && context.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY).isEmpty()) {
                    return AppLink(url, scheme, null, fallback = null, webAddress = null)
                }
                return AppLink(url, scheme, view, fallback = null, webAddress = null)
            }
            val parsed = try {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } catch (_: URISyntaxException) {
                return AppLink(url, scheme, null, fallback = null, webAddress = null)
            }
            val fallback = parsed.getStringExtra("browser_fallback_url")?.takeIf(WebAddress::isWebAddress)
            // A page hands no app a file or a content address, as in Chrome. For a file: address
            // Android throws at Open, which ended the app.
            if (parsed.data?.scheme?.lowercase() in setOf("file", "content")) {
                return AppLink(url, scheme, null, fallback = null, webAddress = null)
            }
            // An intent for a web page that names no app is just a web link, and so is one that
            // names a browser: Okapi itself would open it as an Incoming Link, out of a Private Tab
            // or into another Profile, and another browser is never handed a web page (forWeb).
            val web = parsed.dataString?.takeIf { address ->
                WebAddress.isWebAddress(address) && parsed.`package`.let { it == null || it in browsers(context, Uri.parse(address).scheme!!) }
            }
            val safe = Intent(parsed.action ?: Intent.ACTION_VIEW).apply {
                parsed.data?.let { data -> if (parsed.type != null) setDataAndType(data, parsed.type) else setData(data) }
                if (parsed.data == null && parsed.type != null) type = parsed.type
                parsed.`package`?.let { setPackage(it) }
                parsed.categories?.forEach(::addCategory)
            }
            return AppLink(url, scheme, browsable(safe), fallback, web)
        }

        /**
         * A web link that an app other than a browser opens, such as a video site's app, or null
         * when only browsers do (SPEC, "Links to other apps"). Browsers are the apps that open
         * any web address; an app is one that opens this one but not any. "Open" asks Android
         * for an app that isn't a browser, so it never lands in another browser.
         */
        fun forWeb(context: Context, url: String): AppLink? {
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase()?.takeIf(WebAddress::isWebScheme) ?: return null
            val packages = context.packageManager
            fun handlers(address: Uri) = packages.queryIntentActivities(browsable(Intent(Intent.ACTION_VIEW, address)), PackageManager.MATCH_DEFAULT_ONLY)
            val browserActivities = browserActivities(context, scheme)
            val browsers = browserActivities.map { it.packageName }.toSet()
            val apps = handlers(uri).filter { it.activityInfo.packageName !in browsers && it.activityInfo.packageName != context.packageName }
            if (apps.isEmpty()) return null
            val only = apps.map { it.activityInfo.packageName }.distinct().singleOrNull()
            val name = only?.let { apps.first().loadLabel(packages).toString().takeIf(String::isNotBlank) }
            val view = browsable(Intent(Intent.ACTION_VIEW, uri))
            val intent = when {
                Build.VERSION.SDK_INT >= 30 -> view.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
                // Android 10 has no such flag. The one app gets the link by name, or Android's
                // chooser offers the apps without the browsers.
                only != null -> view.setPackage(only)
                else -> Intent.createChooser(view, null).putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS,
                    browserActivities.map { ComponentName(it.packageName, it.name) }.toTypedArray(),
                )
            }
            return AppLink(url, scheme, intent, fallback = null, webAddress = null, app = name)
        }

        /** The activities that open any [scheme] web address: the browsers', Okapi's own among them. */
        private fun browserActivities(context: Context, scheme: String) = context.packageManager
            .queryIntentActivities(browsable(Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://$ANY_SITE/"))), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }

        private fun browsers(context: Context, scheme: String): Set<String> =
            browserActivities(context, scheme.lowercase()).map { it.packageName }.toSet() + context.packageName

        /** The schemes besides the web's that the manifest's `<queries>` lists, so Android shows Okapi their apps. */
        internal val LISTED_SCHEMES = setOf("tel", "mailto", "sms", "smsto", "geo", "market", "zoommtg", "zoomus", "msteams", "slack", "whatsapp", "tg", "sgnl", "spotify")

        /** An Android package name, as an app store's address takes it. */
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

        /** A site no app claims: what opens it is a browser. `.invalid` never names a real site. */
        private const val ANY_SITE = "okapi.invalid"

        /**
         * Only an activity that says it may be opened from a browser, and no flag that would pass
         * on access to the app's files.
         */
        private fun browsable(intent: Intent): Intent = intent.apply {
            component = null
            selector = null
            clipData = null
            flags = 0
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
    }
}
