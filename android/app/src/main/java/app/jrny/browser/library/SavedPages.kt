package app.jrny.browser.library

import app.jrny.browser.tab.ReaderPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * A page as it was shown when the person chose "Save page" (SPEC, "Saved pages"): what `save.js`
 * made of it, its style and pictures written in and its scripts, frames and links to other files
 * left out. It is still the site's markup, so it is untrusted: [html] wraps it in a policy that
 * lets it load nothing and run nothing.
 */
@Serializable
data class SavedPage(
    val title: String = "",
    /** The attributes of its `html` and `body` elements, as name and value. */
    val html: List<List<String>> = emptyList(),
    val body: List<List<String>> = emptyList(),
    val viewport: String = "",
    val head: String = "",
    val content: String = "",
) {
    /**
     * The document Okapi shows: its policy first, before anything of the page, then the page,
     * with [note] above it, which says what it is.
     */
    fun html(note: String): String = buildString {
        append("<!DOCTYPE html><html").append(attributes(html)).append("><head>")
        append("<meta http-equiv=\"Content-Security-Policy\" content=\"").append(POLICY).append("\">")
        append("<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\">")
        append("<meta charset=\"utf-8\"><meta name=\"referrer\" content=\"no-referrer\">")
        append("<meta name=\"viewport\" content=\"").append(ReaderPage.escape(viewport.ifBlank { "width=device-width, initial-scale=1" })).append("\">")
        append(head).append("</head><body").append(attributes(body)).append(">")
        append("<p id=\"okapi-note\" style=\"margin:0;padding:12px 16px;font:14px/1.4 sans-serif;background:#fff3c4;color:#000\">")
        append(ReaderPage.escape(note)).append("</p>")
        append(content).append("</body></html>")
    }

    companion object {
        /**
         * The policy the copy holds to: nothing from the network, only what is written into it;
         * no scripts, frames, forms or `base`.
         */
        const val POLICY = "default-src 'none'; img-src data:; style-src 'unsafe-inline' data:; font-src data:; media-src data:; " +
            "base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): SavedPage? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()

        private val NAME = Regex("[A-Za-z_:][A-Za-z0-9_:.-]*")

        /** [pairs] as HTML attributes, each escaped, without event handlers or names that aren't names. */
        private fun attributes(pairs: List<List<String>>): String = buildString {
            for (pair in pairs) {
                val name = pair.getOrNull(0) ?: continue
                if (!NAME.matches(name) || name.startsWith("on", ignoreCase = true)) continue
                append(' ').append(name).append("=\"").append(ReaderPage.escape(pair.getOrNull(1).orEmpty())).append('"')
            }
        }
    }
}

/**
 * The saved pages of every Profile, one file each in the app's own storage, named by its page's
 * row on the reading list (SPEC, "Saved pages"). A saved page goes with its row, so with its
 * Profile: [keepOnly] deletes every file whose row has gone, however it went. A Private Tab never
 * saves one.
 */
class SavedPages(private val dir: File) {
    private val lock = Mutex()
    private val state = MutableStateFlow(emptySet<Long>())

    /** The reading list rows that have a saved page. */
    val saved: StateFlow<Set<Long>> = state.asStateFlow()

    private fun file(id: Long) = File(dir, "$id.json")

    private fun ids(): Set<Long> = dir.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".json").takeIf { name -> it.name.endsWith(".json") }?.toLongOrNull() }.toSet()

    /**
     * Keeps [page], as `save.js` gave it, for the row [id], once [rowIds] says it is there, and
     * of [profileRows], the Profile's rows, only the [MAX_PER_PROFILE] saved last.
     */
    suspend fun write(id: Long, page: String, rowIds: suspend () -> Set<Long>, profileRows: Set<Long>) = io {
        val kept = File(dir, "$id.tmp")
        dir.mkdirs()
        kept.writeText(page)
        // A row taken off the list meanwhile keeps nothing.
        if (id !in rowIds()) return@io kept.delete().let { }
        kept.renameTo(file(id))
        val mine = ids().filter { it in profileRows || it == id }.sortedByDescending { file(it).lastModified() }
        mine.drop(MAX_PER_PROFILE).forEach { file(it).delete() }
        state.value = ids()
    }

    /** The page kept for the row [id], or null. */
    suspend fun read(id: Long): SavedPage? = io { file(id).takeIf { it.isFile }?.readText()?.let(SavedPage::parse) }

    /** Deletes the pages of [ids], as Clear browsing data does for a Profile's rows. */
    suspend fun delete(ids: Set<Long>) = io {
        ids.forEach { file(it).delete() }
        state.value = ids()
    }

    /** Deletes every page whose row isn't among [rowIds], read now, and every page half written. */
    suspend fun keepOnly(rowIds: suspend () -> Set<Long>) = io {
        val live = rowIds()
        dir.listFiles().orEmpty().forEach { file ->
            val id = file.name.removeSuffix(".json").toLongOrNull()
            if (!file.name.endsWith(".json") || id == null || id !in live) file.delete()
        }
        state.value = ids()
    }

    /** One at a time, off the main thread, so a page written and a page deleted never cross. */
    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }

    companion object {
        /** The largest saved page, in characters, with its style and pictures. */
        const val MAX_CHARS = 8 * 1024 * 1024

        /** How many saved pages a Profile keeps: those saved last. */
        const val MAX_PER_PROFILE = 25
    }
}
