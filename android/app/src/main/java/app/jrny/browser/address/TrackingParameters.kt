package app.jrny.browser.address

/**
 * Query parameters that carry an id for one click or one person, which sites add to links so
 * they can follow the person from site to site (SPEC, "Tracking parameters"). A Tab drops them
 * from a tapped link, a redirect and a load the page starts by itself, and Copy link and Share leave them out.
 *
 * Campaign tags such as `utm_source` say the same for everyone who follows a link, so they stay.
 */
object TrackingParameters {
    /** The parameter names, in lowercase. A name matches whatever its case. */
    val NAMES: List<String> = listOf(
        "fbclid", "gclid", "gclsrc", "gbraid", "wbraid", "dclid", "msclkid", "twclid", "ttclid", "igshid", "yclid",
        "li_fat_id", "rb_clickid", "mc_eid", "_hsenc", "_hsmi", "mkt_tok", "oly_anon_id", "oly_enc_id", "vero_id",
        "ck_subscriber_id", "ml_subscriber", "ml_subscriber_hash", "s_cid", "__s", "_openstat", "wickedid",
    )

    private val names = NAMES.toSet()

    /**
     * Parameters that carry an id only on their own sites, where a share button puts them: who
     * shared the link, for the site to link sharer and viewer. Elsewhere the same names can mean
     * something else, so they go only from these sites and their subdomains. The lists are
     * Brave's (adblock-lists, `query-filter.json`), which strips them on every load, and
     * Firefox's for sharing (`StripOnShare.json`), as of December 2026.
     */
    val SITE_NAMES: Map<String, Set<String>> = mapOf(
        "youtube.com" to setOf("si"),
        "youtu.be" to setOf("si"),
        "spotify.com" to setOf("si"),
        "instagram.com" to setOf("igsh", "ig_rid", "stkn"),
        "twitter.com" to setOf("ref_src", "ref_url", "s", "t"),
        "x.com" to setOf("ref_src", "ref_url", "s", "t"),
    )

    /** The site-scoped names for [address]'s host, or none. */
    private fun siteNames(address: String): Set<String> {
        val host = WebAddress.hostOf(address).lowercase().trimEnd('.')
        return SITE_NAMES.entries.filter { (site, _) -> host == site || host.endsWith(".$site") }.flatMap { it.value }.toSet()
    }

    /**
     * [address] without the parameters in [NAMES], and those [SITE_NAMES] names for its site. The
     * rest of it stays exactly as written, encoding and fragment included; a query left empty goes
     * with its `?`.
     */
    fun strip(address: String): String {
        val fragmentAt = address.indexOf('#').let { if (it < 0) address.length else it }
        val queryAt = address.indexOf('?')
        if (queryAt < 0 || queryAt > fragmentAt) return address
        val site = siteNames(address)
        val kept = address.substring(queryAt + 1, fragmentAt).split('&')
            .filter { it.substringBefore('=').lowercase().let { name -> name !in names && name !in site } }
            .joinToString("&")
        val query = if (kept.isEmpty()) "" else "?$kept"
        return address.substring(0, queryAt) + query + address.substring(fragmentAt)
    }
}
