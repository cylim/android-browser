package app.jrny.browser.address

/**
 * Query parameters that carry an id for one click or one person, which sites add to links so
 * they can follow the person from site to site (SPEC, "Tracking parameters"). A Tab drops them
 * from a tapped link and a redirect, and Copy link and Share leave them out.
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
     * [address] without the parameters in [NAMES]. The rest of it stays exactly as written,
     * encoding and fragment included; a query left empty goes with its `?`.
     */
    fun strip(address: String): String {
        val fragmentAt = address.indexOf('#').let { if (it < 0) address.length else it }
        val queryAt = address.indexOf('?')
        if (queryAt < 0 || queryAt > fragmentAt) return address
        val kept = address.substring(queryAt + 1, fragmentAt).split('&')
            .filter { it.substringBefore('=').lowercase() !in names }
            .joinToString("&")
        val query = if (kept.isEmpty()) "" else "?$kept"
        return address.substring(0, queryAt) + query + address.substring(fragmentAt)
    }
}
