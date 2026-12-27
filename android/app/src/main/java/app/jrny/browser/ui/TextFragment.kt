package app.jrny.browser.ui

import app.jrny.browser.address.TrackingParameters
import app.jrny.browser.address.WebAddress

/**
 * "Copy link to highlight" (SPEC, "Share, Copy link and Print"): the page's address with a text
 * fragment, `#:~:text=`, that makes a browser scroll to the selected text and mark it, as Chrome's
 * and Firefox's do.
 */
object TextFragment {
    /** Up to this many characters, the whole text goes in the link; a longer one by its first and last words. */
    private const val WHOLE = 80

    /** How many words start and end a long text. */
    private const val ENDS = 3

    /**
     * [address] without its tracking parameters and its own fragment, pointing at [selected], or
     * null when [address] isn't a web page or nothing but space is selected.
     */
    fun link(address: String, selected: String): String? {
        if (!WebAddress.isWebAddress(address)) return null
        val words = selected.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val text = words.joinToString(" ")
        val directive = if (text.length <= WHOLE || words.size < 2 * ENDS) {
            encode(text)
        } else {
            encode(words.take(ENDS).joinToString(" ")) + "," + encode(words.takeLast(ENDS).joinToString(" "))
        }
        return TrackingParameters.strip(address).substringBefore('#') + "#:~:text=" + directive
    }

    /**
     * [text] percent-encoded as a text directive needs: only letters, digits and `.`, `_`, `~` stay,
     * so a `-`, `,` or `&` in it can't be read as the directive's own.
     */
    private fun encode(text: String): String = buildString {
        text.toByteArray(Charsets.UTF_8).forEach { byte ->
            val c = byte.toInt().toChar()
            if (byte >= 0 && (c.isLetterOrDigit() || c in "._~")) append(c) else append("%%%02X".format(byte.toInt() and 0xFF))
        }
    }
}
