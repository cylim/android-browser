package app.jrny.browser.tab

import android.content.Context
import android.util.Base64
import androidx.core.net.toUri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.jrny.browser.R
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.ui.theme.accentOn
import app.jrny.browser.ui.theme.accentSurfaces
import app.jrny.browser.ui.theme.appColors
import org.mozilla.geckoview.WebRequestError

/**
 * The page Okapi shows in a Tab when a page can't be loaded (SPEC, "Error pages"): what went
 * wrong in plain words, and a way to try again or, for a dangerous site, to go back. It is a
 * `data:` page made here, so it needs nothing from the network and can't be mistaken for the site.
 */
object ErrorPages {
    /** Why a page didn't load, as the error page says it. */
    enum class Kind { Offline, TimedOut, NotFound, Insecure, SecureFailed, HttpOnly, Dangerous, Refused, LocalNetwork, RedirectLoop, Proxy, BadContent, BadAddress, NoFile, Other }

    /**
     * Why [error] stopped a page. Without a network the engine reports an unknown host, or a
     * refused connection for a name it still remembers, so while the device isn't [online] a
     * network error is told as no connection, not as a typo or a site that is down. Online, a
     * connection that timed out or broke off is told as a site that took too long, so the person
     * isn't sent to check a network that works. A secure connection that couldn't be set up, such
     * as with a site that speaks only an outdated protocol, is told apart from a certificate Okapi
     * doesn't trust, which may be someone posing as the site.
     */
    fun kindOf(error: WebRequestError, online: Boolean = true): Kind = when {
        error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> Kind.Dangerous
        error.code == WebRequestError.ERROR_HTTPS_ONLY -> Kind.HttpOnly
        // Before the category, which it belongs to.
        error.code == WebRequestError.ERROR_SECURITY_SSL -> Kind.SecureFailed
        error.category == WebRequestError.ERROR_CATEGORY_SECURITY -> Kind.Insecure
        error.code == WebRequestError.ERROR_BAD_HSTS_CERT -> Kind.Insecure
        // The site answered for these, so the network works.
        error.code == WebRequestError.ERROR_REDIRECT_LOOP -> Kind.RedirectLoop
        error.code == WebRequestError.ERROR_CORRUPTED_CONTENT || error.code == WebRequestError.ERROR_UNSAFE_CONTENT_TYPE ||
            error.code == WebRequestError.ERROR_INVALID_CONTENT_ENCODING -> Kind.BadContent
        // These come from the address or the device's files, not from the network.
        error.code == WebRequestError.ERROR_MALFORMED_URI || error.code == WebRequestError.ERROR_DATA_URI_TOO_LONG -> Kind.BadAddress
        error.code == WebRequestError.ERROR_FILE_NOT_FOUND || error.code == WebRequestError.ERROR_FILE_ACCESS_DENIED -> Kind.NoFile
        !online -> Kind.Offline
        error.code == WebRequestError.ERROR_PROXY_CONNECTION_REFUSED || error.code == WebRequestError.ERROR_UNKNOWN_PROXY_HOST -> Kind.Proxy
        error.code == WebRequestError.ERROR_UNKNOWN_HOST -> Kind.NotFound
        error.code == WebRequestError.ERROR_OFFLINE -> Kind.Offline
        error.code == WebRequestError.ERROR_NET_TIMEOUT || error.code == WebRequestError.ERROR_NET_INTERRUPT ||
            error.code == WebRequestError.ERROR_NET_RESET -> Kind.TimedOut
        error.code == WebRequestError.ERROR_CONNECTION_REFUSED || error.code == WebRequestError.ERROR_PORT_BLOCKED -> Kind.Refused
        else -> Kind.Other
    }

    /**
     * Why the https try of an http address failed, as [kind] tells it, when Okapi sent the address
     * to https because its Profile reached the site securely before. Only a secure connection that
     * couldn't be made while the network works is told as a site with none, which someone on the
     * network may be blocking. A report of Safe Browsing, no connection, a name that isn't found or
     * a certificate that isn't trusted keeps its own page (SPEC, "Secure connections").
     */
    fun kindAfterUpgrade(kind: Kind): Kind = when (kind) {
        Kind.Refused, Kind.TimedOut, Kind.SecureFailed, Kind.Other -> Kind.HttpOnly
        else -> kind
    }

    /** Whether Android has a default network that reaches the internet. */
    var online: (Context) -> Boolean = { context ->
        runCatching {
            val connectivity = context.applicationContext.getSystemService(android.net.ConnectivityManager::class.java)
            connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(true)
    }

    /**
     * The error page for [failed], an address that couldn't be loaded, as a `data:` address. It has
     * the app's own background and text, and its button and link take the accent of the Tab's
     * Profile [color], as the browser's do (SPEC, "Styling"), or the app's own without one.
     */
    fun page(context: Context, failed: String, kind: Kind, dark: Boolean, color: ProfileColor? = null, certificateDetails: Boolean = false, wasSecure: Boolean = false): String {
        val (title, body) = when (kind) {
            Kind.Offline -> R.string.error_offline_title to R.string.error_offline_body
            Kind.TimedOut -> R.string.error_timed_out_title to R.string.error_timed_out_body
            Kind.NotFound -> R.string.error_not_found_title to R.string.error_not_found_body
            Kind.Insecure -> R.string.error_insecure_title to R.string.error_insecure_body
            Kind.SecureFailed -> R.string.error_secure_failed_title to R.string.error_secure_failed_body
            Kind.HttpOnly -> R.string.error_http_only_title to if (wasSecure) R.string.error_was_secure_body else R.string.error_http_only_body
            Kind.Dangerous -> R.string.error_dangerous_title to R.string.error_dangerous_body
            Kind.Refused -> R.string.error_refused_title to R.string.error_refused_body
            Kind.LocalNetwork -> R.string.error_local_network_title to R.string.error_local_network_body
            Kind.RedirectLoop -> R.string.error_redirect_loop_title to R.string.error_redirect_loop_body
            Kind.Proxy -> R.string.error_proxy_title to R.string.error_proxy_body
            Kind.BadContent -> R.string.error_bad_content_title to R.string.error_bad_content_body
            Kind.BadAddress -> R.string.error_bad_address_title to R.string.error_bad_address_body
            Kind.NoFile -> R.string.error_no_file_title to R.string.error_no_file_body
            Kind.Other -> R.string.error_other_title to R.string.error_other_body
        }
        val host = failed.toUri().host.orEmpty()
        val action = if (kind == Kind.Dangerous) {
            """<a class="button" href="$GO_BACK">${escape(context.getString(R.string.error_go_back))}</a>
<a class="other" href="$DANGER_DETAILS">${escape(context.getString(R.string.error_certificate_details))}</a>"""
        } else if (kind == Kind.HttpOnly) {
            """<a class="button" href="$GO_BACK">${escape(context.getString(R.string.error_go_back))}</a>
<a class="other" href="$OPEN_INSECURE">${escape(context.getString(R.string.error_open_insecure))}</a>"""
        } else if (kind == Kind.RedirectLoop) {
            """<a class="button" href="${escape(failed)}">${escape(context.getString(R.string.error_try_again))}</a>
<a class="other" href="$CLEAR_SITE_DATA">${escape(context.getString(R.string.clear_site_data))}</a>"""
        } else if (certificateDetails) {
            """<a class="button" href="${escape(failed)}">${escape(context.getString(R.string.error_try_again))}</a>
<a class="other" href="$CERTIFICATE_DETAILS">${escape(context.getString(R.string.error_certificate_details))}</a>"""
        } else {
            """<a class="button" href="${escape(failed)}">${escape(context.getString(R.string.error_try_again))}</a>"""
        }
        val look = colors(context, dark, color, danger = kind == Kind.Dangerous)
        val (background, text, muted, accent) = listOf(look.background, look.text, look.muted, look.accent).map(::css)
        val onAccent = css(look.onAccent)
        // The page is in the app's language, and right to left where that language is (SPEC, "Languages").
        val locale = context.resources.configuration.locales[0]
        val dir = if (android.text.TextUtils.getLayoutDirectionFromLocale(locale) == android.view.View.LAYOUT_DIRECTION_RTL) "rtl" else "ltr"
        // A warning sign before a dangerous site's title, which a screen reader skips: the title says it.
        val warning = if (kind == Kind.Dangerous) {
            """<svg class="warning" viewBox="0 0 24 24" aria-hidden="true"><path d="M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z"/></svg>"""
        } else {
            ""
        }
        val html = """<!doctype html><html lang="${escape(locale.toLanguageTag())}" dir="$dir"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escape(host.ifEmpty { context.getString(title) })}</title>
<style>
html,body{margin:0;background:$background;color:$text;font-family:sans-serif}
main{max-width:520px;margin:0 auto;padding:64px 24px}
h1{font-size:22px;font-weight:500;margin:0 0 12px}
p{font-size:16px;line-height:1.5;color:$muted;margin:0 0 8px;word-wrap:break-word}
.actions{display:flex;flex-wrap:wrap;align-items:center;gap:16px;margin-top:24px}
.button{display:inline-flex;align-items:center;box-sizing:border-box;min-height:48px;padding:12px 24px;border-radius:24px;background:$accent;color:$onAccent;text-decoration:none;font-weight:500}
.warning{display:block;width:48px;height:48px;margin:0 0 16px;fill:$accent}
.other{display:inline-flex;align-items:center;box-sizing:border-box;min-height:48px;padding:12px 16px;color:$accent;text-decoration:none;font-weight:500}
</style></head><body><main>
$warning<h1>${escape(context.getString(title))}</h1>
<p>${escape(context.getString(body, host.ifEmpty { failed }))}</p>
<div class="actions">$action</div>
</main></body></html>"""
        return PREFIX + Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * The colors of an error page: the app's background and text, and the accent of its button
     * and link, the button's text being the background. A dangerous site's page is in the app's
     * error colors instead, as Chrome's and Firefox's are red, so it doesn't pass for a page that
     * only failed to load.
     */
    private data class Look(val background: Color, val text: Color, val muted: Color, val accent: Color, val onAccent: Color)

    private fun colors(context: Context, dark: Boolean, color: ProfileColor?, danger: Boolean): Look {
        val app = appColors(context, dark)
        if (danger) return Look(app.errorContainer, app.onErrorContainer, app.onErrorContainer, app.error, app.onError)
        val accent = color?.let { accentOn(Color(it.argb), dark, app.accentSurfaces()) } ?: app.primary
        return Look(app.surface, app.onSurface, app.onSurfaceVariant, accent, app.surface)
    }

    private fun css(color: Color): String = String.format(java.util.Locale.ROOT, "#%06x", color.toArgb() and 0xFFFFFF)

    /**
     * True for an address [page] made. Its media type carries a token made at each start of the
     * app, so a `data:` page that a site or the person opens can't pass for one.
     */
    fun isErrorPage(address: String?): Boolean = address != null && address.startsWith(PREFIX)

    /**
     * The address of a dangerous site's "Go back". The Tab takes it in place of `history.back()`,
     * which does nothing in a Tab with no page before, such as one a link from another app opened.
     */
    const val GO_BACK = "okapi-error:go-back"

    /** A random word only this process knows, in the addresses below, so no page can name them. */
    private val TOKEN = java.util.UUID.randomUUID().toString().replace("-", "")

    /**
     * The address of "Continue over http" on a page that has no secure connection while "Only
     * secure connections" is on. The Tab takes it, lets the site use http and loads it again.
     */
    val OPEN_INSECURE = "okapi-error:open-insecure-$TOKEN"

    /**
     * The address of "Details" on the error page of a certificate Okapi refused for a device of
     * the person's own. The Tab takes it and shows what is wrong, with "Continue".
     */
    val CERTIFICATE_DETAILS = "okapi-error:certificate-details-$TOKEN"

    /** "Clear cookies and site data" on the page of a site that redirects in a loop, which a cookie often causes. */
    val CLEAR_SITE_DATA = "okapi-error:clear-site-data-$TOKEN"

    /** "Details" on a dangerous site's page: what Safe Browsing reports it for, and a way past for this visit. */
    val DANGER_DETAILS = "okapi-error:danger-details-$TOKEN"

    private val PREFIX = "data:text/html;charset=utf-8;okapi-error=$TOKEN;base64,"

    private fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
