package app.jrny.browser.tab

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import org.mozilla.geckoview.GeckoSession

/**
 * An engine session state (`GeckoSession.SessionState.toString()`) cut down to the page it shows,
 * for a Tab whose Back and Forward pages go with the Profile's history (SPEC, "Clear browsing
 * data"). What the person typed into that page and where it was scrolled stay, as the engine
 * keeps them beside the pages, so the page comes back as it was, only without its Back and
 * Forward pages. It stays in memory: [KeptHistory] trims it again before anything reaches disk.
 */
object ShownPageOnly {
    private val json = Json { ignoreUnknownKeys = true }

    /** [state] with only its current page, or null when [state] has no current page. */
    fun of(state: GeckoSession.SessionState): GeckoSession.SessionState? =
        of(state.toString())?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() }

    /** As [of], on the state as the engine writes it. */
    fun of(state: String): String? {
        val whole = runCatching { json.parseToJsonElement(state).jsonObject }.getOrNull() ?: return null
        val history = whole["history"] as? JsonObject ?: return null
        val entries = history["entries"] as? JsonArray ?: return null
        // The engine counts from 1.
        val current = (history["index"] as? JsonPrimitive)?.intOrNull?.minus(1) ?: return null
        val shown = entries.getOrNull(current) as? JsonObject ?: return null
        val kept = history - setOf("entries", "index", "requestedIndex") + mapOf("entries" to JsonArray(listOf(shown)), "index" to JsonPrimitive(1))
        return JsonObject(whole + ("history" to JsonObject(kept))).toString()
    }
}
