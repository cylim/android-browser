package app.jrny.browser.settings

import app.jrny.browser.address.AddressInput
import app.jrny.browser.address.WebAddress

/**
 * Every search engine the address field can search with (SPEC, "Browsing features"): the
 * [chosen] one for what is typed, and any other for one search, by its keyword typed first or by
 * a tap while typing (ADR 0015).
 */
data class Searches(val chosen: SearchChoice = SearchEngine.Google, val own: List<CustomSearch> = emptyList()) {

    /** The built-in engines, then the person's own. */
    val all: List<SearchChoice> get() = SearchEngine.entries + own

    /**
     * The engine whose keyword [typed] starts with, a space after it, and the rest, trimmed: `k cats`
     * is Kagi's "cats" when `k` is Kagi's keyword. Null when [typed] starts with no keyword. The
     * keyword of the [chosen] engine, when it is one of the person's own, is a word of the search:
     * one from before keywords was given its site's name, and `kagi pricing` searched for both words.
     */
    fun keyworded(typed: String): Keyworded? {
        val text = typed.trimStart()
        val space = text.indexOfFirst(Char::isWhitespace)
        if (space <= 0) return null
        val word = text.substring(0, space)
        val engine = all.firstOrNull { it.keyword.equals(word, ignoreCase = true) }?.takeUnless { it is CustomSearch && it == chosen } ?: return null
        return Keyworded(engine, text.substring(space).trim())
    }

    /**
     * The address [typed] loads: a search of the engine its keyword names, else what
     * [AddressInput.toAddress] makes of it with the [chosen] engine. Null when there is nothing to
     * load, as for text shaped like credentials, which no engine is sent.
     */
    fun toAddress(typed: String): String? {
        val keyed = keyworded(typed) ?: return AddressInput.toAddress(typed, chosen.searchTemplate)
        return keyed.engine.searchFor(keyed.query).takeIf { keyed.query.isNotEmpty() && !shapedLikeCredentials(keyed.query) }
    }

    /** The address that searches [engine] for [typed], as a tap on it while typing does, or null for credentials. */
    fun searchWith(engine: SearchChoice, typed: String): String? =
        typed.trim().takeIf { it.isNotEmpty() && !shapedLikeCredentials(it) }?.let(engine::searchFor)

    /** `name:secret@host`, with or without a scheme, which never goes to a search engine. */
    private fun shapedLikeCredentials(text: String): Boolean =
        WebAddress.hasCredentials(WebAddress.schemeOf(text)?.let { text.substring(it.length + 3) } ?: text)

    /** A search for [query] with [engine], named by its keyword. */
    data class Keyworded(val engine: SearchChoice, val query: String)
}

/** The engines in these settings. */
val Settings.searches: Searches get() = Searches(searchEngine, customSearches)
