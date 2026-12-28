package app.jrny.browser.address

/**
 * Query parameters that carry an id for one click or one person, which sites add to links so
 * they can follow the person from site to site (SPEC, "Tracking parameters"). A Tab drops them
 * from a tapped link, a redirect and a load the page starts by itself, and Copy link and Share leave them out.
 *
 * Campaign tags such as `utm_source` say the same for everyone who follows a link, so they stay.
 */
object TrackingParameters {
    /**
     * The parameter names, in lowercase. A name matches whatever its case. The list holds every
     * name of Brave's global list (brave/adblock-lists, `brave-lists/query-filter.json`, commit
     * 585a8837 of 1 November 2026, read 28 December 2026) and of Firefox's (the `query-stripping`
     * collection of Mozilla's Remote Settings, which Firefox strips in strict tracking protection,
     * read 28 December 2026), with a few more click ids of mail and ad services.
     */
    val NAMES: List<String> = listOf(
        // Ad clicks.
        "fbclid", "gclid", "gclsrc", "gbraid", "wbraid", "dclid", "msclkid", "twclid", "ttclid", "igshid", "yclid",
        "ysclid", "ymclid", "syclid", "srsltid", "irclickid", "rb_clickid", "unicorn_click_id", "li_fat_id", "_gl",
        "fb_action_ids", "fb_comment_id", "guce_referrer", "guce_referrer_sig", "wickedid", "_openstat", "s_cid",
        // HubSpot, Branch and analytics campaign ids for one visitor.
        "__hsfp", "__hssc", "__hstc", "_hsenc", "_hsmi", "hsctatracking", "_branch_match_id", "_branch_referrer",
        "mtm_cid", "pk_cid",
        // Mail: the recipient of one message.
        "mc_eid", "mkt_tok", "oly_anon_id", "oly_enc_id", "vero_id", "vero_conv", "ck_subscriber_id", "ml_subscriber",
        "ml_subscriber_hash", "__s", "_bhlid", "at_recipient_id", "at_recipient_list", "bbeml", "bsft_clkid", "bsft_uid",
        "et_rid", "sfmc_id", "sfmc_activityid", "ss_email_id", "vgo_ee", "sc_customer", "sc_eh", "sc_uid",
        "sms_click", "sms_source", "sms_uph",
        "oft_c", "oft_ck", "oft_d", "oft_id", "oft_ids", "oft_k", "oft_lk", "oft_sk",
    )

    private val names = NAMES.toSet()

    /**
     * Parameters that carry an id only on their own sites, where a share button puts them: who
     * shared the link, for the site to link sharer and viewer. Elsewhere the same names can mean
     * something else, so they go only from these sites and their subdomains. The lists are
     * Brave's (the site entries of the same `query-filter.json`), which strips them on every load,
     * and Firefox's for sharing (`StripOnShare.json` in GeckoView 162), read 28 December 2026.
     */
    val SITE_NAMES: Map<String, Set<String>> = mapOf(
        "youtube.com" to setOf("si"),
        "youtu.be" to setOf("si"),
        "spotify.com" to setOf("si"),
        "instagram.com" to setOf("igsh", "ig_rid", "stkn"),
        "twitter.com" to setOf("a", "ref_src", "ref_url", "s", "t"),
        "x.com" to setOf("a", "ref_src", "ref_url", "s", "t"),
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
