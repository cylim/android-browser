package app.jrny.browser.engine

import app.jrny.browser.address.WebAddress

/**
 * What an extension asks for, as Okapi tells the person: whether it reads every site or which
 * sites, its other permissions, and what it says it sends to its developer.
 */
data class ExtensionPermissions(
    /** True when it can read and change every site, or every site under a name such as `com`. */
    val allSites: Boolean,
    /** The sites it can read and change, when not every site. */
    val sites: List<ExtensionSite>,
    /** Its other permissions, by their names in the manifest, such as `tabs` or `history`. */
    val permissions: List<String>,
    /** What it says it sends its developer, by Firefox's names, such as `browsingActivity`. */
    val dataCollection: List<String>,
) {
    companion object {
        fun of(permissions: Array<out String>, origins: Array<out String>, dataCollection: Array<out String>): ExtensionPermissions {
            val sites = origins.mapNotNull(::siteOf).distinct()
            // `*.com` reads every site that ends in .com: most of the web, never one site.
            val all = origins.any { it in ALL_SITES || isEveryHost(it) } || sites.any { it.subdomains && WebAddress.isPublicSuffix(it.host) }
            return ExtensionPermissions(
                allSites = all,
                // A site named both alone and with its subdomains is listed once, with them.
                sites = if (all) emptyList() else sites.filter { it.subdomains || ExtensionSite(it.host, subdomains = true) !in sites },
                permissions = permissions.distinct(),
                dataCollection = dataCollection.filter { it != NO_DATA }.distinct(),
            )
        }

        /** The site a web match pattern names, without scheme, port or path; null for a pattern that names no one web site. */
        internal fun siteOf(pattern: String): ExtensionSite? {
            val scheme = pattern.substringBefore("://", missingDelimiterValue = "")
            if (scheme !in WEB_SCHEMES) return null
            val host = pattern.substringAfter("://").substringBefore('/').substringBefore(':')
            val site = host.removePrefix("*.")
            return ExtensionSite(site, subdomains = site != host).takeIf { site.isNotEmpty() && site != "*" }
        }

        /** A web pattern whose host is `*`, such as one for a path on every site. */
        private fun isEveryHost(pattern: String): Boolean {
            val scheme = pattern.substringBefore("://", missingDelimiterValue = "")
            return scheme in WEB_SCHEMES && pattern.substringAfter("://").substringBefore('/') == "*"
        }

        /** Patterns for every web page. */
        private val ALL_SITES = setOf("<all_urls>", "*://*/*", "http://*/*", "https://*/*", "ws://*/*", "wss://*/*")

        /**
         * The schemes of a pattern that names web sites. A WebSocket pattern reaches the site's
         * connections, which with `webRequest` the extension can read and change, cookies
         * included, so Okapi names that site as Firefox's own prompt does.
         */
        private val WEB_SCHEMES = setOf("*", "http", "https", "ws", "wss")

        /** Firefox's word for an extension that sends nothing. */
        private const val NO_DATA = "none"
    }
}

/** A site an extension can read and change: [host], and every site under it when [subdomains]. */
data class ExtensionSite(val host: String, val subdomains: Boolean)
