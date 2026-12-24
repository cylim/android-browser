package app.jrny.browser.library

import app.jrny.browser.address.WebAddress
import kotlin.math.ln
import kotlin.math.pow

/**
 * A page that could be offered while the person types in the address field: a page of the
 * Profile's history, one of its bookmarks, or both. [visits] counts every visit on record, and
 * [lastVisited] is null for a bookmark never visited.
 */
data class PageCandidate(
    val url: String,
    val title: String,
    val visits: Int,
    val lastVisited: Long?,
    val bookmarked: Boolean,
)

/**
 * The order in which pages are offered for what is typed (SPEC, "Browsing features"). How a page
 * matches comes first: its site starting with the text, then a word of its site or title, then
 * the text anywhere in its address or title. Among pages that match alike, the one visited more
 * often and more lately comes first, a bookmark counting as a visit more.
 */
object PageRanking {

    /** How a page matches the typed text, the best last. */
    enum class Match { Anywhere, Word, Site }

    /** [pages] that match [query], best first, as of [now]. */
    fun rank(query: String, pages: List<PageCandidate>, now: Long): List<PageCandidate> {
        val typed = SearchText.fold(query.trim())
        if (typed.isEmpty()) return emptyList()
        return pages
            .mapNotNull { page -> matchOf(typed, page)?.let { Triple(page, it, frecency(page, now)) } }
            .sortedWith(compareByDescending<Triple<PageCandidate, Match, Double>> { it.second }.thenByDescending { it.third }.thenByDescending { it.first.lastVisited ?: 0 })
            .map { it.first }
    }

    /**
     * How [page] matches [typed], already trimmed and folded by [SearchText], or null. The address is
     * read without its scheme and `www.`, so `https` or `www` alone match no page by those; typed
     * with its scheme, the text is matched against the whole address.
     */
    fun matchOf(typed: String, page: PageCandidate): Match? {
        val url = SearchText.fold(page.url)
        if ("://" in typed) {
            return when {
                url.startsWith(typed) -> Match.Site
                typed in url -> Match.Anywhere
                else -> null
            }
        }
        val bare = url.substringAfter("://").removePrefix("www.")
        val host = SearchText.fold(WebAddress.hostOf(page.url)).removePrefix("www.")
        // The typed words at the start of a word of the title: "hack" or "hacker ne" in "Hacker News".
        val phrase = words(typed)
        return when {
            bare.startsWith(typed) -> Match.Site
            host.split('.').any { it.startsWith(typed) } -> Match.Word
            phrase.isNotEmpty() && " ${words(page.title)}".contains(" $phrase") -> Match.Word
            typed in bare || typed in SearchText.fold(page.title) -> Match.Anywhere
            else -> null
        }
    }

    /**
     * How much [page] is used: the log of its visits, a bookmark adding one, halved for every
     * [HALF_LIFE_DAYS] since its last visit. A bookmark never visited counts as a month old.
     */
    fun frecency(page: PageCandidate, now: Long): Double {
        val weight = ln(1.0 + page.visits) + if (page.bookmarked) 1.0 else 0.0
        val days = page.lastVisited?.let { (now - it).coerceAtLeast(0) / DAY_MS } ?: HALF_LIFE_DAYS
        return weight * 0.5.pow(days / HALF_LIFE_DAYS)
    }

    /**
     * The history's pages and the bookmarks together, each address once: a bookmarked page keeps
     * its visits and takes the bookmark's name, which the person chose.
     */
    fun candidates(visited: List<PageCandidate>, bookmarks: List<Bookmark>): List<PageCandidate> {
        val marked = bookmarks.associateBy { it.url }
        val fromHistory = visited.map { page ->
            marked[page.url]?.let { page.copy(title = it.title.ifBlank { page.title }, bookmarked = true) } ?: page
        }
        val seen = visited.mapTo(HashSet()) { it.url }
        return fromHistory + bookmarks.filter { it.url !in seen }.map { PageCandidate(it.url, it.title, visits = 0, lastVisited = null, bookmarked = true) }
    }

    /** [text] folded by [SearchText], its words split by anything that isn't a letter or a digit, one space apart. */
    private fun words(text: String): String = SearchText.fold(text).split(NOT_WORD).filter { it.isNotEmpty() }.joinToString(" ")

    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private const val DAY_MS = 24.0 * 60 * 60 * 1000
    private const val HALF_LIFE_DAYS = 30.0
}
