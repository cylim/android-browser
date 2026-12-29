package app.jrny.browser.library

import java.text.Normalizer

/**
 * Text as searches compare it, so that case never matters in any language Okapi ships (SPEC,
 * "Browsing features"). Each letter becomes the lower case of its upper case, which Android
 * gives the same in every locale, as Kotlin's `ignoreCase` compares: "Новости" and "новости",
 * "Über" and "über", and the four Turkish i's, "I", "ı", "İ" and "i", all match. Lower case
 * alone wouldn't do: in Turkish "I" lowers to "ı", and elsewhere "İ" lowers to two letters.
 * Letters written with a separate accent (NFD) are first joined (NFC), as keyboards type them.
 */
object SearchText {

    fun fold(text: String): String {
        val joined = Normalizer.normalize(text, Normalizer.Form.NFC)
        val folded = StringBuilder(joined.length)
        joined.codePoints().forEach { folded.appendCodePoint(Character.toLowerCase(Character.toUpperCase(it))) }
        return folded.toString()
    }

    /**
     * What a visit's history row keeps to be found by ([app.jrny.browser.data.HistoryEntity.search]):
     * its address and title folded, a line apart, so typed text, which has no line break, never
     * spans the two.
     */
    fun ofVisit(url: String, title: String): String = fold(url) + "\n" + fold(title)

    /**
     * The words of a search, folded, each of which a match holds somewhere, in any order:
     * `okapi github` finds a page titled "Okapi" on github.com. Empty for blank text. A word
     * comes once, and only the first [MAX_WORDS] count: each is one argument of a query, and
     * Android's SQLite before Android 11 takes at most 999.
     */
    fun words(query: String): List<String> = fold(query).split(SPACES).filter { it.isNotEmpty() }.distinct().take(MAX_WORDS)

    const val MAX_WORDS = 32

    private val SPACES = Regex("\\s+")
}
