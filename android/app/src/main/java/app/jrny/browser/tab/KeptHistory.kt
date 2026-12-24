package app.jrny.browser.tab

import app.jrny.browser.address.WebAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * What a normal Tab keeps on disk of its Back and Forward pages, so they come back after Android
 * kills the app (SPEC, "Tabs"): only each page's address, title and the engine's own marks for it.
 *
 * The engine's session state (`GeckoSession.SessionState.toString()`) also holds what the person
 * typed into forms, scroll positions, what a page stored with `history.pushState`, the HTML of
 * `srcdoc` frames and the frames' own pages. All of that is page content and is left out, as are
 * pages that aren't web pages, such as a `data:` page, whose address is its content.
 */
object KeptHistory {

    /** At most this many pages are kept, mostly behind the current one. */
    const val MAX_PAGES = 50

    /** At most this many pages ahead of the current one. */
    private const val MAX_FORWARD = 10

    /** At most this many characters are kept for one Tab, so a Tab of very long addresses keeps fewer pages. */
    const val MAX_CHARS = 32 * 1024

    /** The keys of a page that name it. Anything else the engine writes there is left out. */
    private val PAGE_KEYS = setOf(
        "url", "title", "ID", "docshellUUID", "referrerInfo", "originalURI", "resultPrincipalURI",
        "loadReplace", "loadReplace2", "contentType", "scrollRestorationIsManual", "principalToInherit_base64",
        "hasUserInteraction", "triggeringPrincipal_base64", "policyContainer", "docIdentifier", "transient",
        "navigationKey", "navigationId", "persist",
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The part of [state], an engine session state as a string, that may be kept: null when the
     * current page isn't a web page, when there is nothing to keep, or when [state] isn't one.
     */
    fun of(state: String): String? {
        val history = runCatching { json.parseToJsonElement(state).jsonObject["history"]?.jsonObject }.getOrNull() ?: return null
        val entries = (history["entries"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
        // The engine counts from 1.
        val current = (history["index"] as? JsonPrimitive)?.intOrNull?.minus(1) ?: return null
        if (current !in entries.indices) return null
        val pages = entries.withIndex()
            .filter { (_, page) -> WebAddress.isWebAddress((page["url"] as? JsonPrimitive)?.takeIf { it.isString }?.content) }
            .map { (index, page) -> index to JsonObject(page.filterKeys { it in PAGE_KEYS }) }
        var at = pages.indexOfFirst { it.first == current }
        if (at < 0) return null
        var kept = pages.map { it.second }
        val end = minOf(kept.size, at + 1 + MAX_FORWARD)
        val start = maxOf(0, end - MAX_PAGES)
        kept = kept.subList(start, end)
        at -= start
        while (true) {
            val text = encode(kept, at)
            if (text.length <= MAX_CHARS) return text
            if (kept.size == 1) return null
            // The page farthest from the current one goes first.
            if (at >= kept.lastIndex - at) {
                kept = kept.drop(1)
                at--
            } else {
                kept = kept.dropLast(1)
            }
        }
    }

    private fun encode(pages: List<JsonObject>, at: Int): String = buildJsonObject {
        put("history", buildJsonObject {
            put("entries", JsonArray(pages))
            put("index", JsonPrimitive(at + 1))
        })
    }.toString()
}
