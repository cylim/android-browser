package app.jrny.browser.address

/**
 * Text another app hands Okapi: shared to it, a web search, or a selection's "Search in Okapi"
 * (SPEC, "Incoming Links"). Text that holds one web address opens that address as an Incoming
 * Link; any other text is searched for.
 */
sealed interface SharedText {
    data class Link(val url: String) : SharedText
    data class Search(val text: String) : SharedText

    companion object {
        /** The most text searched for; a longer selection is cut. */
        const val MAX_SEARCH = 1_000

        /** The longest text read at all, so a huge share is never scanned whole. */
        private const val MAX_TEXT = 16_384

        private val LINK = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

        /** Punctuation a sentence puts after a link, which isn't part of it. */
        private const val TRAILING = ".,;:!?)]}'\u2019\u201D"

        /** What [text] asks for, or null when it holds nothing. */
        fun of(text: String?): SharedText? {
            val shared = text?.take(MAX_TEXT)?.trim()?.ifEmpty { null } ?: return null
            // An address that isn't a web page's, such as a file's or a script written out in full,
            // opens nothing and is searched for neither, also when links stand inside it.
            if (AddressInput.isOtherAddress(shared)) return null
            // "Look at this: https://example.com/a." The one address in a message opens.
            val links = LINK.findAll(shared).map { it.value.trimEnd { c -> c in TRAILING } }.distinct().toList()
            links.singleOrNull()?.let { link ->
                return AddressInput.toAddress(link)?.let(::Link) ?: Search(searchable(shared))
            }
            // A bare address, such as "example.com", opens as it would typed.
            if (links.isEmpty()) {
                val address = AddressInput.toAddress(shared, SEARCH_MARKER)
                if (address != null && !address.startsWith(SEARCH_MARKER)) return Link(address)
            }
            return Search(searchable(shared))
        }

        /** The text as one line, as short as a search may be. */
        private fun searchable(text: String): String = text.replace(Regex("\\s+"), " ").take(MAX_SEARCH).trim()

        private const val SEARCH_MARKER = "search:"
    }
}
