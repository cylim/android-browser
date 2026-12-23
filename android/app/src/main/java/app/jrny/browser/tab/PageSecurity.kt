package app.jrny.browser.tab

import org.mozilla.geckoview.GeckoSession.ProgressDelegate.SecurityInformation
import java.security.cert.X509Certificate

/**
 * How the Tab's page reached the device, as the engine last reported it (SPEC, "Connection
 * security"): over a connection others can read or not, and the certificate the site showed.
 */
class PageSecurity(
    /** The site's host, as the engine names it. */
    val host: String,
    val connection: Connection,
    /** The site's certificate, or null on a connection that has none. */
    val certificate: X509Certificate?,
) {
    enum class Connection {
        /** Over https, and everything the page loaded came that way too. */
        Secure,

        /** Over https, but the page loaded images or other files over plain http. */
        PartlySecure,

        /** Over plain http, or with a certificate the engine doesn't trust. */
        NotSecure,
    }

    companion object {
        fun of(info: SecurityInformation): PageSecurity =
            PageSecurity(info.host.orEmpty(), connectionOf(info.isSecure, info.mixedModePassive, info.mixedModeActive), info.certificate)

        /**
         * The connection from the engine's report. Gecko blocks scripts and frames over http in an
         * https page, so mixed active content rarely loads; when it does, the page isn't secure.
         * The engine calls a page with http images broken (not secure), so those count first.
         */
        fun connectionOf(isSecure: Boolean, mixedPassive: Int, mixedActive: Int): Connection = when {
            mixedActive == SecurityInformation.CONTENT_LOADED -> Connection.NotSecure
            mixedPassive == SecurityInformation.CONTENT_LOADED -> Connection.PartlySecure
            isSecure -> Connection.Secure
            else -> Connection.NotSecure
        }
    }
}
