package app.jrny.browser.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.jrny.browser.address.WebAddress

/**
 * Inline completion in the address field (SPEC, "Browsing features"): while the person types the
 * start of a site they have been to, the field completes it to that site, the added part selected,
 * so Go opens the site and typing on replaces it. A completion is the selected end of the field's
 * text.
 */
object InlineCompletion {

    /** What the person typed in [value]: its text without the completion, if it has one. */
    fun typed(value: TextFieldValue): String =
        if (hasCompletion(value)) value.text.substring(0, value.selection.start) else value.text

    /**
     * [value] completed to the site of the first of [pages] (best first) that starts with what was
     * typed, when the text [grew] at its end; or without a completion when none starts with it
     * any more. Unchanged when the cursor isn't at the end or the text was cut. Only text that can
     * be the start of a site's name is completed, so text shaped like credentials, a search with
     * a space or an address with a path is left as typed.
     */
    fun complete(value: TextFieldValue, grew: Boolean, pages: List<String>): TextFieldValue {
        val typed = typed(value)
        if (!grew || value.selection.end != value.text.length || !SITE_START.matches(typed)) return value
        val site = pages.asSequence()
            .map { WebAddress.hostOf(it).lowercase() }
            .map { host -> if (typed.startsWith("www.", ignoreCase = true)) host else host.removePrefix("www.") }
            .firstOrNull { it.length > typed.length && it.startsWith(typed, ignoreCase = true) }
            ?: return TextFieldValue(typed, TextRange(typed.length))
        return TextFieldValue(typed + site.substring(typed.length), TextRange(typed.length, site.length))
    }

    /**
     * The field's [next] value after a key while [previous] showed a completion: a letter that is
     * the completion's next keeps the rest of it, so it doesn't flicker away until the next
     * suggestions come. The keyboard marking what was typed as being composed keeps it too: after
     * text that didn't come from the keyboard, such as a paste, the keyboard marks the word at the
     * cursor, and when that lands just after the completion it was made on the text before it.
     * Anything else is [next] as it is.
     */
    fun keep(previous: TextFieldValue, next: TextFieldValue): TextFieldValue {
        if (!hasCompletion(previous) || next.selection != TextRange(next.text.length)) return next
        val typedBefore = typed(previous)
        val composition = next.composition
        if (composition != null && previous.composition == null && next.text == typedBefore) return previous.copy(composition = composition)
        val grewByTyping = next.text.length > typedBefore.length && next.text.startsWith(typedBefore)
        if (!grewByTyping || next.text.length >= previous.text.length || !previous.text.startsWith(next.text, ignoreCase = true)) return next
        return TextFieldValue(next.text + previous.text.substring(next.text.length), TextRange(next.text.length, previous.text.length))
    }

    /** True when [value]'s selection runs from inside its text to its end: a completion, not the whole address selected. */
    private fun hasCompletion(value: TextFieldValue): Boolean =
        value.selection.start in 1 until value.selection.end && value.selection.end == value.text.length

    /** The start of a site's name: letters, digits, dots and hyphens, as typed. */
    private val SITE_START = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}.-]*")
}
