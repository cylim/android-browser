package app.jrny.browser.ui

import java.net.URLDecoder

/** An email address or a phone number that a `mailto:` or `tel:` link names, for "Copy email address" and "Copy phone number". */
sealed interface ContactLink {
    val text: String

    data class Email(override val text: String) : ContactLink

    data class Phone(override val text: String) : ContactLink

    companion object {
        /** The address or number in [link], without its scheme, subject or other fields, or null for any other link. */
        fun of(link: String): ContactLink? {
            val scheme = link.substringBefore(':', "").lowercase()
            if (scheme != "mailto" && scheme != "tel") return null
            val raw = link.substringAfter(':').substringBefore('?').substringBefore('#')
            // A plus is a plus here, as in a phone number, not a space.
            val text = runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw).trim()
            if (text.isEmpty()) return null
            return if (scheme == "mailto") Email(text) else Phone(text.substringBefore(';'))
        }
    }
}
