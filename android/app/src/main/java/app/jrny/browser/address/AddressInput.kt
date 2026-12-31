package app.jrny.browser.address

import com.google.common.net.InternetDomainName
import java.net.URLEncoder

/**
 * Turns what a person typed into the address field into the address to load: either the web
 * address they meant, or a search for the text.
 *
 * Two rules keep private text away from the search engine:
 * - Anything that starts with `http://` or `https://` is never searched for. It loads, or,
 *   when it has no host at all, nothing happens.
 * - Anything shaped like credentials (`name:secret@host`) is never searched for either. It loads
 *   over https at that host, unless `name` is a scheme such as `mailto`: then nothing happens,
 *   because it isn't a web address and could still hide a password.
 *
 * Only `http` and `https` addresses are ever produced. An address of another kind
 * ([isOtherAddress]), such as `file:///sdcard/a.pdf`, `content://`, `moz-extension://` or
 * `about:support`, isn't loaded and isn't searched for either: nothing happens, as its path or
 * id would tell the search engine what is on the device. Nor is a `data:` address, which holds
 * its whole page, or a `javascript:` one, which holds a script: `data:text/html,<h1>Note`,
 * `javascript:alert(1)`. Other text with a colon, such as `data: what is it`, is searched for.
 */
object AddressInput {

    /** The default search engine (SPEC, "Browsing features"). `%s` is the encoded query. */
    const val GOOGLE_SEARCH = "https://www.google.com/search?q=%s"

    /**
     * True when [input] would be searched for, not loaded as an address, and typing on can't
     * turn it into credentials. Only such text may be sent to the search engine for
     * suggestions: an address, or anything shaped like credentials, stays on the device while
     * it is typed, as it does when it is submitted.
     *
     * Suggestions are asked for at every pause in typing, so `admin:hunter2` is checked before
     * the `@nas.local` that makes it credentials arrives. Any colon before the first `/`, `?` or
     * `#` (after the scheme, if there is one) keeps the text on the device: an `@` typed later
     * would make what follows the colon a password.
     */
    fun isSearch(input: String): Boolean =
        !couldBecomeCredentials(input.trim()) && searchedSite(input) == null &&
            toAddress(input, SEARCH_MARKER)?.startsWith(SEARCH_MARKER) == true

    /**
     * The address of the site [input] names when Go searches for it instead, because the name
     * ends in no top-level domain that the Public Suffix List or [LOCAL_SUFFIXES] knows, such
     * as `node.js` or `notes.txt`: `http://node.js`. Null for anything else.
     *
     * The address field offers it as a site to open, and loads it on Go once the Profile has
     * visited it, so a top-level domain newer than Guava's copy of the list still opens. Such
     * text is not sent to the search engine for suggestions while it is typed, as an address
     * isn't: it may name a machine on the person's own network.
     */
    fun searchedSite(input: String): String? {
        val text = input.trim()
        if (WebAddress.schemeOf(text) != null || text.any(Char::isWhitespace) || text.contains('@')) return null
        val host = WebAddress.authorityHost(text)
        if (host != text || !DOMAIN.matches(host) || isPublicHost(host)) return null
        return "http://$text"
    }

    /** True when appending `@host` to [text] would make it `name:secret@host`. */
    private fun couldBecomeCredentials(text: String): Boolean {
        val afterScheme = WebAddress.schemeOf(text)?.let { text.substring(it.length + 3) } ?: text
        return afterScheme.substringBefore('/').substringBefore('?').substringBefore('#').contains(':')
    }

    private const val SEARCH_MARKER = "search:"

    /**
     * True when [input] is an address that isn't a web page's, which Okapi neither loads nor
     * searches for: one with another scheme and `//`, such as `file:///sdcard/a.pdf`, a local
     * one with a single slash, such as `file:/sdcard/a.pdf`, an engine page such as `about:support`,
     * or a page or script written out in full ([DATA_OR_SCRIPT]).
     */
    fun isOtherAddress(input: String): Boolean {
        val text = input.trim()
        val scheme = WebAddress.schemeOf(text)
        return if (scheme != null) !WebAddress.isWebScheme(scheme) else ABOUT_PAGE.matches(text) || LOCAL_PATH.containsMatchIn(text) || DATA_OR_SCRIPT.containsMatchIn(text)
    }

    /** Returns the address to load, or null when there is nothing to load. */
    fun toAddress(input: String, searchTemplate: String = GOOGLE_SEARCH): String? {
        val text = input.trim()
        if (text.isEmpty() || isOtherAddress(text)) return null

        val scheme = WebAddress.schemeOf(text)
        if (WebAddress.isWebScheme(scheme)) {
            val afterScheme = text.substring(scheme!!.length + 3)
            return text.takeIf { isAnyHost(WebAddress.authorityHost(afterScheme)) }
        }
        // Checked before anything that could search: text shaped like credentials may hold a
        // password, even with spaces in it ("user:two words@example.com").
        if (WebAddress.hasCredentials(text)) return credentialAddress(text)
        if (text.none(Char::isWhitespace)) {
            webAddressWithoutScheme(text)?.let { return it }
        }
        return searchTemplate.replace("%s", URLEncoder.encode(text, "UTF-8"))
    }

    /**
     * Text shaped like `name:secret@host`, which never goes to the search engine. It loads over
     * https when it can be an address. Otherwise nothing happens:
     * - a space before the path means it can't be an address;
     * - "mailto:secret@example.com" is ambiguous (a mail link, or user "mailto" with a password).
     *   Handing mail links to apps comes with Incoming Links (Milestone 4).
     */
    private fun credentialAddress(text: String): String? {
        val authority = text.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.any(Char::isWhitespace)) return null
        if (text.substringBefore(':').lowercase() in NON_WEB_SCHEMES) return null
        return "https://$text"
    }

    /**
     * A host typed without a scheme loads as `http://`. The engine tries https first and falls
     * back to http by itself (HTTPS-First), so a site that only has http still opens, unless
     * "Only secure connections" is on (SPEC, "Secure connections").
     */
    private fun webAddressWithoutScheme(text: String): String? {
        // A bare email address, such as me@example.com, is a search, not an address.
        if (text.substringBefore('/').contains('@')) return null
        val host = WebAddress.authorityHost(text)
        if (isPublicHost(host)) return "http://$text"
        // A single-label host, such as a router or NAS, or a name whose last part is no known
        // top-level domain, counts as an address when a port or a slash makes it clear:
        // "nas:8080", "nas/", "node.js/". A bare word or "node.js" alone is a search.
        if ((SINGLE_LABEL.matches(host) || DOMAIN.matches(host)) && text.length > host.length) return "http://$text"
        return null
    }

    /**
     * A host typed without a scheme: localhost, an IP, or a domain whose top-level domain the
     * Public Suffix List or [LOCAL_SUFFIXES] knows. A name written with a dot at its end, such
     * as `node.js.`, is a full name too, as in Firefox.
     */
    private fun isPublicHost(host: String): Boolean = when {
        host.isEmpty() -> false
        host.equals("localhost", ignoreCase = true) -> true
        host.startsWith("[") -> IPV6.matches(host)
        IPV4.matches(host) -> host.split('.').all { it.toInt() <= 255 }
        else -> DOMAIN.matches(host) && (host.endsWith('.') || hasKnownSuffix(host))
    }

    /** True when [host] ends in a suffix of the Public Suffix List, such as `de` or `co.uk`, or in one of [LOCAL_SUFFIXES]. */
    private fun hasKnownSuffix(host: String): Boolean {
        val name = host.trimEnd('.').lowercase()
        if (name.substringAfterLast('.') in LOCAL_SUFFIXES) return true
        return runCatching { InternetDomainName.from(name).hasPublicSuffix() }.getOrDefault(false)
    }

    /**
     * Top-level names that are on no registry's list but name machines: those Firefox knows
     * (`browser.fixup.domainsuffixwhitelist`: test, example, invalid, localhost, internal, local),
     * and those home routers and company networks give out, which ICANN won't delegate (lan,
     * home, corp, localdomain). The list itself holds `home.arpa` and `onion`.
     */
    private val LOCAL_SUFFIXES = setOf("test", "example", "invalid", "localhost", "internal", "local", "lan", "home", "corp", "localdomain")

    /** With an explicit `http(s)://`, any well-formed host is accepted: intranet names, underscores. */
    private fun isAnyHost(host: String): Boolean = when {
        host.isEmpty() -> false
        host.startsWith("[") -> IPV6.matches(host)
        else -> ANY_HOST.matches(host)
    }

    /** Schemes written without `//`, which are never loaded as `user:password@host`. */
    private val NON_WEB_SCHEMES = setOf(
        "about", "bitcoin", "blob", "chrome", "content", "data", "file", "geo", "intent", "javascript",
        "magnet", "mailto", "market", "mms", "news", "sms", "smsto", "tel", "urn", "webcal",
    )

    /** A file or other local resource written with one slash, such as `file:/sdcard/a.pdf`, which names a path on the device. */
    private val LOCAL_PATH = Regex("^(?:file|content|resource|chrome|jar|moz-extension):/", RegexOption.IGNORE_CASE)

    /**
     * A `data:` address, its media type up to the comma that starts the data, with spaces only
     * after a `;`, or a `javascript:` address, its script right after the colon or after spaces
     * when it doesn't start with a letter (SPEC, "Address field"). A sentence that only starts
     * with the word and a colon, such as `data: what is it`, is neither.
     */
    private val DATA_OR_SCRIPT = Regex("^(?:data:[^\\s,;]*(?:;\\s*[^\\s,;]*)*,|javascript:(?:\\S|\\s+[^\\s\\p{L}]))", RegexOption.IGNORE_CASE)

    /** An engine page as typed: `about:` and its name, perhaps with a query or a fragment. */
    private val ABOUT_PAGE = Regex("^about:[a-zA-Z0-9-]*(?:[?#]\\S*)?$", RegexOption.IGNORE_CASE)

    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val IPV6 = Regex("^\\[[0-9a-fA-F:.]+]$")
    private val SINGLE_LABEL = Regex("^[\\p{L}\\p{N}](?:[\\p{L}\\p{N}_-]{0,61}[\\p{L}\\p{N}])?$")
    private val ANY_HOST = Regex("^[\\p{L}\\p{N}_.~%-]+$")

    /** Labels of letters, digits and hyphens, ending in a top-level domain of letters or punycode. */
    private val DOMAIN = Regex(
        "^(?:[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?\\.)+(?:\\p{L}{2,63}|xn--[a-zA-Z0-9-]{1,59})\\.?$",
    )
}
