package app.jrny.browser.settings

import android.annotation.SuppressLint
import android.content.Context
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.await
import app.jrny.browser.readAtMost
import app.jrny.browser.tab.TabId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.net.URLEncoder

/** Something offered while the person types in the address field. */
data class Suggestion(
    /** What the row says: a search to run, or a page's title. */
    val text: String,
    /** The page to open, or null for a search for [text]. */
    val url: String?,
    val kind: Kind,
    /** For [Kind.OpenTab], the open Tab to show instead of loading [url] again. */
    val tab: TabId? = null,
    /** For a search the person named an engine for with its keyword, that engine. */
    val engine: SearchChoice? = null,
) {
    /** [Site]: a name Go searches for, such as `node.js`, offered as the site it may also be. */
    enum class Kind { Search, History, Bookmark, OpenTab, Site }
}

/** Where search suggestions come from. In the app, the chosen search engine; in tests, a fake. */
fun interface SearchSuggestions {
    /** Searches the engine suggests for [query]. Empty when it can't be reached. */
    suspend fun fetch(engine: SearchChoice, query: String): List<String>
}

/**
 * Asks the search engine itself, through the engine's own network stack, as Firefox for Android
 * does: Secure DNS looks up the search engine's host as it does every site's (SPEC, "Secure DNS"),
 * and certificates are checked against Mozilla's list. The request carries only the typed text: no
 * cookies, so it isn't tied to any Account or Profile, nothing of it is cached, it follows no
 * redirect, and its user agent names a browser but no device.
 */
class HttpSearchSuggestions(private val context: Context) : SearchSuggestions {
    override suspend fun fetch(engine: SearchChoice, query: String): List<String> = engine.suggestTemplate?.let { fetch(it, query) } ?: emptyList()

    /** Asks the address made from [template], with `%s` replaced by the encoded [query]. */
    internal suspend fun fetch(template: String, query: String): List<String> {
        val address = template.replace("%s", URLEncoder.encode(query, "UTF-8"))
        if (!allowed(address)) return emptyList()
        return runCatching {
            withTimeoutOrNull(TIMEOUT_MS) {
                val request = WebRequest.Builder(address)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .cacheMode(WebRequest.CACHE_MODE_NO_STORE)
                    .build()
                // The flags are bits to combine, as GeckoView's documentation says, though its IntDef doesn't mark them so.
                @SuppressLint("WrongConstant")
                val flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_PRIVATE or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
                val response = withContext(Dispatchers.Main) { GeckoWebExecutor(Engine.runtime(context)).fetch(request, flags).await() }
                    ?: return@withTimeoutOrNull emptyList()
                withContext(Dispatchers.IO) {
                    response.body?.use { body ->
                        if (response.statusCode != 200) return@use emptyList()
                        SuggestionParser.parse(body.readAtMost(MAX_BYTES).toString(Charsets.UTF_8))
                    }.orEmpty()
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private companion object {
        /**
         * Bing answers nothing to a client that doesn't look like a browser. This is the generic
         * form browsers send now: it names no device model and no real Android version.
         */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
        const val TIMEOUT_MS = 3_000L
        const val MAX_BYTES = 64 * 1024

        /** Only `https`, and `http` to this device itself, as tests use (SPEC, "Data protection"). */
        fun allowed(address: String): Boolean {
            val uri = runCatching { java.net.URI(address) }.getOrNull() ?: return false
            return uri.scheme == "https" || (uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost", "[::1]"))
        }
    }
}

/**
 * Reads the OpenSearch suggestions format, `["query", ["first", "second", …], …]`, which every
 * [SearchEngine] here answers with. Anything else gives no suggestions.
 */
object SuggestionParser {
    private const val MAX_SUGGESTIONS = 8
    private const val MAX_LENGTH = 200

    fun parse(json: String): List<String> {
        // The suggestions are the first array inside the outer one.
        val outer = json.indexOf('[')
        if (outer < 0) return emptyList()
        var i = skipString(json, json.indexOfFirstFrom(outer + 1) { !it.isWhitespace() }) ?: return emptyList()
        i = json.indexOf('[', i)
        if (i < 0) return emptyList()
        i++
        val found = mutableListOf<String>()
        while (i < json.length && found.size < MAX_SUGGESTIONS) {
            when (json[i]) {
                ']' -> break
                '"' -> {
                    val (text, next) = readString(json, i) ?: return found
                    if (text.isNotBlank() && text.length <= MAX_LENGTH) found += text
                    i = next
                }
                // An engine may send objects or nested arrays here. Those aren't plain suggestions.
                '[', '{' -> return found
                else -> i++
            }
        }
        return found
    }

    /** The index after the string that starts at [start], or null when there is none. */
    private fun skipString(json: String, start: Int): Int? {
        if (start < 0 || start >= json.length || json[start] != '"') return null
        return readString(json, start)?.second
    }

    /** The string that starts at the quote at [start], and the index after its closing quote. */
    private fun readString(json: String, start: Int): Pair<String, Int>? {
        val text = StringBuilder()
        var i = start + 1
        while (i < json.length) {
            when (val c = json[i]) {
                '"' -> return text.toString() to i + 1
                '\\' -> {
                    if (i + 1 >= json.length) return null
                    when (val escaped = json[i + 1]) {
                        'n', 'r', 't', 'b', 'f' -> text.append(' ')
                        'u' -> {
                            val code = json.substring(i + 2, minOf(i + 6, json.length)).toIntOrNull(16) ?: return null
                            text.append(code.toChar())
                            i += 4
                        }
                        else -> text.append(escaped)
                    }
                    i += 2
                }
                else -> {
                    text.append(c)
                    i++
                }
            }
        }
        return null
    }

    private inline fun String.indexOfFirstFrom(start: Int, predicate: (Char) -> Boolean): Int {
        for (i in start until length) if (predicate(this[i])) return i
        return -1
    }
}
