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

    /**
     * What is typed, trimmed and folded by [SearchText], with its words, worked out once for all
     * the pages it is matched against.
     */
    class Typed(text: String) {
        val folded = SearchText.fold(text.trim())
        val words = words(folded)

        /** The parts between spaces, each of which a page may hold anywhere, in any order. */
        val parts = SearchText.words(folded)
    }

    /**
     * A page's address and title as [matchOf] reads them, folded once. [title] is the title they
     * were folded from, so a fold kept for a bookmark is used only while its title is the same.
     */
    class Folded(url: String, val title: String) {
        val url = SearchText.fold(url)
        val bare = this.url.substringAfter("://").removePrefix("www.")
        val hostParts = SearchText.fold(WebAddress.hostOf(url)).removePrefix("www.").split('.')
        val titleWords = " " + words(title)
        val titleFolded = SearchText.fold(title)
    }

    /**
     * The folds of a list of bookmarks, kept while the list is the same object, so a keystroke
     * folds only the history's few pages and not 10,000 bookmarks again. Safe from any thread.
     */
    class BookmarkFolds {
        @Volatile private var kept: Pair<List<Bookmark>, Map<String, Folded>> = emptyList<Bookmark>() to emptyMap()

        /** How to fold a page, given the Profile's [bookmarks]. */
        fun of(bookmarks: List<Bookmark>): (PageCandidate) -> Folded {
            val folds = kept.takeIf { it.first === bookmarks }?.second
                ?: bookmarks.associate { it.url to Folded(it.url, it.title) }.also { kept = bookmarks to it }
            return { page -> folds[page.url]?.takeIf { it.title == page.title } ?: Folded(page.url, page.title) }
        }
    }

    /** [pages] that match [query], best first, as of [now]. [fold] may give a fold kept from before. */
    fun rank(query: String, pages: List<PageCandidate>, now: Long, fold: (PageCandidate) -> Folded = { Folded(it.url, it.title) }): List<PageCandidate> {
        val typed = Typed(query)
        if (typed.folded.isEmpty()) return emptyList()
        return pages
            .mapNotNull { page -> matchOf(typed, fold(page))?.let { Triple(page, it, frecency(page, now)) } }
            .sortedWith(compareByDescending<Triple<PageCandidate, Match, Double>> { it.second }.thenByDescending { it.third }.thenByDescending { it.first.lastVisited ?: 0 })
            .map { it.first }
    }

    /** How [page] matches [typed], already trimmed and folded by [SearchText], or null. */
    fun matchOf(typed: String, page: PageCandidate): Match? = matchOf(Typed(typed), Folded(page.url, page.title))

    /**
     * How [page] matches [typed], or null. The address is read without its scheme and `www.`,
     * so `https` or `www` alone match no page by those; typed with its scheme, the text is
     * matched against the whole address.
     */
    fun matchOf(typed: Typed, page: Folded): Match? {
        val text = typed.folded
        if ("://" in text) {
            return when {
                page.url.startsWith(text) -> Match.Site
                text in page.url -> Match.Anywhere
                else -> null
            }
        }
        return when {
            page.bare.startsWith(text) -> Match.Site
            page.hostParts.any { it.startsWith(text) } -> Match.Word
            // The typed words at the start of a word of the title: "hack" or "hacker ne" in "Hacker News".
            typed.words.isNotEmpty() && page.titleWords.contains(" ${typed.words}") -> Match.Word
            text in page.bare || text in page.titleFolded -> Match.Anywhere
            // Each part somewhere, in any order: "github pull" in "Pull requests" on github.com.
            typed.parts.size > 1 && typed.parts.all { it in page.bare || it in page.titleFolded } -> Match.Anywhere
            else -> null
        }
    }

    /**
     * [ranked] with a site's own row before its first page, when two or more of its pages are
     * offered, the site itself matches [query] as a site, and none of them is the site's start:
     * typing "you" then offers youtube.com, which the person types, beside the videos they
     * followed links to. The row counts the visits of the pages under it.
     */
    fun withSites(query: String, ranked: List<PageCandidate>): List<PageCandidate> {
        val typed = Typed(query)
        if (typed.folded.isEmpty()) return ranked
        val bySite = ranked.groupBy(::siteOf)
        val added = HashSet<String>()
        return ranked.flatMap { page ->
            val site = siteOf(page)
            val pages = bySite[site].orEmpty()
            val start = "$site/"
            val offer = WebAddress.hostOf(page.url).isNotEmpty() && pages.size >= 2 && added.add(site) && pages.none { it.url == start || it.url == site } &&
                matchOf(typed, Folded(start, ""))?.let { it >= Match.Word } == true
            if (!offer) return@flatMap listOf(page)
            val row = PageCandidate(start, site.substringAfter("://").removePrefix("www."), pages.sumOf { it.visits }, pages.mapNotNull { it.lastVisited }.maxOrNull(), bookmarked = false)
            listOf(row, page)
        }
    }

    /** [page]'s site: its scheme, host and port, as `http://localhost:8080`, without a user. */
    private fun siteOf(page: PageCandidate): String {
        val authority = page.url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        return page.url.substringBefore("://").lowercase() + "://" + authority.lowercase()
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
    internal fun words(text: String): String = SearchText.fold(text).split(NOT_WORD).filter { it.isNotEmpty() }.joinToString(" ")

    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private const val DAY_MS = 24.0 * 60 * 60 * 1000
    private const val HALF_LIFE_DAYS = 30.0
}
