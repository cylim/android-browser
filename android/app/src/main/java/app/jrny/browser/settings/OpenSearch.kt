package app.jrny.browser.settings

import app.jrny.browser.address.WebAddress
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A site's own search engine (OpenSearch), for "Add <name>, the search of [site]" in Settings
 * (SPEC, "Browsing features"). [find] asks only the page whether it names one, and gives the name
 * its link gives it, "" for none, or null when it names none; [load] fetches it, as the page
 * would, once the person asks to add it, and is null when Okapi can't search with it.
 */
class SiteSearch(val site: String, val find: suspend () -> String?, val load: suspend () -> CustomSearch?) {
    /**
     * Whether one of [engines] already searches on this site. A description may search on another
     * host of the site, such as search.example.com for www.example.com, so the registrable
     * domains are compared, as [OpenSearch.parse] compares them.
     */
    fun addedTo(engines: List<CustomSearch>): Boolean = engines.any { OpenSearch.siteOfHost(WebAddress.hostOf(it.searchTemplate.replace("%s", ""))) == OpenSearch.siteOfHost(site) }
}

/**
 * A site's own search engine, from the OpenSearch description its page names with
 * `<link rel="search" type="application/opensearchdescription+xml">` (SPEC, "Browsing features").
 * Okapi reads one only when the person asks to add it, and the person checks it in the same dialog
 * as an engine they type.
 */
object OpenSearch {
    /** A description is a few hundred bytes. Anything over this isn't read. */
    const val MAX_BYTES = 64 * 1024

    /** The longest name of a page's engine that the offer shows; a longer one is cut. */
    const val MAX_NAME = 40

    /**
     * A name a page gave its engine, fit to show beside the site's own name: one line, without
     * the characters that could turn the text around it, at most [MAX_NAME] characters.
     */
    fun cleanName(name: String): String =
        name.filterNot { Character.getType(it) == Character.FORMAT.toInt() }
            .map { if (it.isISOControl()) ' ' else it }.joinToString("")
            .split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            .let { if (it.length > MAX_NAME) it.take(MAX_NAME - 1).trimEnd() + "…" else it }

    /**
     * The keyword the engine's own name gives, `walk` for "Walk Search", when that name is one
     * word, besides a last word "Search": null for any other name, so the site's name is used.
     */
    fun keywordOf(shortName: String): String? {
        val words = cleanName(shortName).lowercase().split(' ').filter { it.isNotEmpty() }
        val word = (if (words.size == 2 && words[1] == "search") words.take(1) else words).singleOrNull() ?: return null
        return word.takeIf { CustomSearch.isKeyword(it) && it.all(Char::isLetterOrDigit) && it.length <= CustomSearch.MAX_KEYWORD }
    }

    private const val HTML = "text/html"
    private const val SUGGESTIONS = "application/x-suggestions+json"
    private const val QUERY = "OKAPIQUERY0SEARCHTERMS"
    private val PARAMETER = Regex("""\{([^{}]+?)(\?)?\}""")

    /**
     * The engine [xml] describes for the page at [page], its addresses resolved against
     * [described], where the description came from. Null when it has no search address that
     * [CustomSearch.of] takes, searches by POST, asks for a value Okapi doesn't know, or searches
     * on another site than the page's: the row that offers it names the page's site.
     */
    fun parse(xml: ByteArray, described: String, page: String): CustomSearch? {
        if (xml.size > MAX_BYTES) return null
        val text = xml.toString(Charsets.UTF_8)
        // No document type, so no entity can reach a file or another address.
        if ("<!DOCTYPE" in text.uppercase() || "<!ENTITY" in text.uppercase()) return null
        val root = runCatching {
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
            }.newDocumentBuilder().parse(ByteArrayInputStream(xml)).documentElement
        }.getOrNull() ?: return null
        if (root.localName != "OpenSearchDescription") return null
        val urls = root.getElementsByTagNameNS("*", "Url").let { list -> (0 until list.length).map { list.item(it) as Element } }
        val search = urls.firstOrNull { it.getAttribute("type").trim().equals(HTML, ignoreCase = true) }
            ?.takeIf { it.getAttribute("method").ifBlank { "GET" }.equals("GET", ignoreCase = true) }
            ?.let { template(it, described) } ?: return null
        if (site(search) != site(page)) return null
        val suggest = urls.firstOrNull { it.getAttribute("type").trim().equals(SUGGESTIONS, ignoreCase = true) }
            ?.takeIf { it.getAttribute("method").ifBlank { "GET" }.equals("GET", ignoreCase = true) }
            ?.let { template(it, described) }
        val keyword = keywordOf(root.getElementsByTagNameNS("*", "ShortName").item(0)?.textContent.orEmpty())
            ?: CustomSearch.parse(search)?.keyword ?: return null
        // Suggestions from another site are left out, as for an engine the person types.
        return suggest?.let { CustomSearch.of(search, keyword, it) } ?: CustomSearch.of(search, keyword)
    }

    /** The `%s` address of a `<Url>`: its template with its `<Param>`s, or null when it needs a value Okapi doesn't have. */
    private fun template(url: Element, described: String): String? {
        var template = url.getAttribute("template").trim().ifEmpty { return null }
        val params = url.getElementsByTagNameNS("*", "Param").let { list -> (0 until list.length).map { list.item(it) as Element } }
        if (params.isNotEmpty()) {
            val query = params.joinToString("&") { "${it.getAttribute("name")}=${it.getAttribute("value")}" }
            template += (if ('?' in template) "&" else "?") + query
        }
        var unknown = false
        val filled = PARAMETER.replace(template) { match ->
            val name = match.groupValues[1].substringAfter(':')
            when {
                name == "searchTerms" -> QUERY
                match.groupValues[2].isNotEmpty() -> ""
                name == "inputEncoding" || name == "outputEncoding" -> "UTF-8"
                name == "startPage" || name == "startIndex" -> "1"
                else -> "".also { unknown = true }
            }
        }
        if (unknown || filled.split(QUERY).size != 2) return null
        val resolved = runCatching { URI(described).resolve(filled).toString() }.getOrNull() ?: return null
        return resolved.replace(QUERY, "%s")
    }

    private fun site(address: String): String = siteOfHost(WebAddress.hostOf(address.replace("%s", "")))

    /** The registrable domain of [host], lowercase: the site that owns it. */
    fun siteOfHost(host: String): String = WebAddress.splitAtRegistrableDomain(host).second.lowercase()
}
