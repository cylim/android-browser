package app.jrny.browser.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The order of the pages offered while typing (SPEC, "Browsing features"). */
class PageRankingTest {

    private val now = 1_000L * 24 * 60 * 60 * 1000
    private val day = 24L * 60 * 60 * 1000

    private fun page(url: String, title: String = "", visits: Int = 1, daysAgo: Long? = 0, bookmarked: Boolean = false) =
        PageCandidate(url, title, visits, daysAgo?.let { now - it * day }, bookmarked)

    private fun ranked(query: String, vararg pages: PageCandidate) = PageRanking.rank(query, pages.toList(), now).map { it.url }

    @Test
    fun aSiteStartingWithTheTextComesBeforeANewerPageThatOnlyContainsIt() {
        // The audit's case: github.com, visited 400 times, against a page visited once today.
        val github = page("https://github.com/okapi/browser", "Okapi", visits = 400, daysAgo = 2)
        val digital = page("https://example.com/digital", "Digital things", visits = 1, daysAgo = 0)
        assertEquals(listOf(github.url, digital.url), ranked("git", digital, github))
    }

    @Test
    fun caseNeverMattersInAnyShippedLanguageWhateverTheDevicesLanguage() {
        val pages = arrayOf(
            page("https://haber.example.tr/", "İSTANBUL'DA HAVA"),
            page("https://isik.example.tr/", "Işık ve gölge"),
            page("https://pogoda.example.ru/", "Погода в Москве"),
            page("https://firma.example.de/", "Über uns"),
            page("https://bao.example.vn/", "Thời tiết Hà Nội"),
        )
        val device = java.util.Locale.getDefault()
        try {
            listOf(java.util.Locale.forLanguageTag("tr"), java.util.Locale.ROOT).forEach { language ->
                java.util.Locale.setDefault(language)
                assertEquals(language.toString(), listOf("https://haber.example.tr/"), ranked("istanbul'da", *pages))
                assertEquals(listOf("https://isik.example.tr/"), ranked("IŞIK", *pages))
                assertEquals(listOf("https://isik.example.tr/"), ranked("ışık", *pages))
                assertEquals(listOf("https://pogoda.example.ru/"), ranked("ПОГОДА в моск", *pages))
                assertEquals(listOf("https://firma.example.de/"), ranked("über", *pages))
                // A letter typed with a separate accent (NFD) is the same letter.
                assertEquals(listOf("https://bao.example.vn/"), ranked(java.text.Normalizer.normalize("THỜI TIẾT", java.text.Normalizer.Form.NFD), *pages))
            }
        } finally {
            java.util.Locale.setDefault(device)
        }
    }

    @Test
    fun theSchemeAndWwwAloneMatchNothing() {
        val pages = arrayOf(page("https://www.example.com/"), page("http://news.example.org/"))
        assertEquals(emptyList<String>(), ranked("https", *pages))
        assertEquals(emptyList<String>(), ranked("www", *pages))
        // Typed with its scheme, the whole address counts.
        assertEquals(listOf("https://www.example.com/"), ranked("https://www.ex", *pages))
        // The site after "www." is the site, ahead of a site under it.
        assertEquals(listOf("https://www.example.com/", "http://news.example.org/"), ranked("exa", *pages))
    }

    @Test
    fun aWordOfTheSiteOrTitleComesBeforeTextInsideAWord() {
        val label = page("https://mail.google.com/", "Inbox", visits = 1, daysAgo = 10)
        val title = page("https://news.ycombinator.com/", "Hacker News", visits = 1, daysAgo = 10)
        val inside = page("https://example.com/googled", "Something", visits = 50, daysAgo = 0)
        assertEquals(listOf(label.url, inside.url), ranked("google", inside, label))
        assertEquals(listOf(title.url), ranked("hacker ne", title, inside))
        assertEquals(PageRanking.Match.Word, PageRanking.matchOf("news", title.copy(url = "https://ycombinator.com/")))
        assertEquals(PageRanking.Match.Anywhere, PageRanking.matchOf("acker", title))
        assertNull(PageRanking.matchOf("nothing", title))
    }

    @Test
    fun amongLikeMatchesTheMoreUsedAndTheMoreRecentComeFirst() {
        val often = page("https://docs.example.com/", visits = 30, daysAgo = 3)
        val once = page("https://dogs.example.com/", visits = 1, daysAgo = 3)
        assertEquals(listOf(often.url, once.url), ranked("do", once, often))
        // Long unvisited, many visits weigh less than a few this week.
        val old = page("https://docs.example.com/", visits = 30, daysAgo = 365)
        val recent = page("https://dogs.example.com/", visits = 3, daysAgo = 1)
        assertEquals(listOf(recent.url, old.url), ranked("do", old, recent))
    }

    @Test
    fun aBookmarkCountsAsAVisitMoreAndKeepsItsName() {
        val visited = listOf(page("https://a.example/", "Page A", visits = 2), page("https://b.example/", "Page B", visits = 2))
        val pages = PageRanking.candidates(visited, listOf(Bookmark(1, "https://b.example/", "My B"), Bookmark(2, "https://c.example/", "C")))
        assertEquals(
            listOf(
                PageCandidate("https://a.example/", "Page A", 2, now, bookmarked = false),
                PageCandidate("https://b.example/", "My B", 2, now, bookmarked = true),
                PageCandidate("https://c.example/", "C", 0, null, bookmarked = true),
            ),
            pages,
        )
        // Named alike: the bookmarked page first, and the bookmark never visited last.
        assertEquals(
            listOf("https://b.example/", "https://a.example/", "https://c.example/"),
            PageRanking.rank("page", pages.map { it.copy(title = "Page") }, now).map { it.url },
        )
    }

    @Test
    fun aSiteWithSeveralPagesOfferedIsOfferedItselfBeforeThem() {
        // The scorer's case: three videos from followed links, and the site the person types.
        val videos = (1..3).map { page("https://www.youtube.com/watch?v=$it", "Video $it", visits = 5 - it) }
        val ranked = PageRanking.rank("you", videos, now)
        val offered = PageRanking.withSites("you", ranked)
        assertEquals("https://www.youtube.com/", offered.first().url)
        assertEquals("youtube.com", offered.first().title)
        assertEquals(9, offered.first().visits)
        assertEquals(ranked, offered.drop(1))
        // Not for one page, nor when the site's start is among them, nor when the site isn't what is typed.
        assertEquals(ranked.take(1), PageRanking.withSites("you", ranked.take(1)))
        val withStart = listOf(page("https://www.youtube.com/", "YouTube")) + ranked
        assertEquals(withStart, PageRanking.withSites("you", withStart))
        assertEquals(ranked, PageRanking.withSites("video", ranked))
    }

    @Test
    fun aSiteRowKeepsThePortItsPagesCameFrom() {
        val pages = listOf(page("http://localhost:8080/a", "A"), page("http://localhost:8080/b", "B"), page("https://localhost/c", "C"))
        val offered = PageRanking.withSites("loc", PageRanking.rank("loc", pages, now))
        // One row for the two pages on port 8080, none for the one page on the other port.
        assertEquals(listOf("http://localhost:8080/"), offered.map { it.url }.filter { it.endsWith(":8080/") || it == "https://localhost/" })
        assertEquals("localhost:8080", offered.single { it.url == "http://localhost:8080/" }.title)
        // A visited start on that port is the site's own row already.
        val withStart = pages + page("http://localhost:8080/", "Home")
        val ranked = PageRanking.rank("loc", withStart, now)
        assertEquals(ranked, PageRanking.withSites("loc", ranked))
    }

    @Test
    fun everyTypedWordMatchesInAnyOrderAfterWholeTextMatches() {
        val pulls = page("https://github.com/cylim/android-browser/pulls", "Pull requests · cylim/android-browser", visits = 5)
        val okapi = page("https://github.com/okapi/browser", "Okapi", visits = 1)
        val other = page("https://example.com/pull", "Pull", visits = 50)
        assertEquals(listOf(pulls.url), ranked("github pull", pulls, okapi, other))
        assertEquals(listOf(okapi.url), ranked("okapi github", pulls, okapi, other))
        assertEquals(listOf(okapi.url), ranked("GITHUB  okapi", pulls, okapi, other))
        // A word in no page finds nothing, and the scheme alone is no word of a page.
        assertEquals(emptyList<String>(), ranked("github nowhere", pulls, okapi, other))
        assertEquals(emptyList<String>(), ranked("https okapi", other))
        // The whole text side by side ranks before the words apart, however often those were visited.
        val phrase = page("https://example.org/", "Pull requests explained", visits = 1)
        val apart = page("https://example.net/requests", "Pull", visits = 50)
        assertEquals(listOf(phrase.url, apart.url), ranked("pull requests", apart, phrase))
    }

    @Test
    fun tenThousandBookmarksRankForTwoWordsInLittleTime() {
        val bookmarks = (0 until 10_000).map { Bookmark(it.toLong(), "https://site$it.example/page", "Bookmark number $it") }
        val folds = PageRanking.BookmarkFolds()
        val pages = PageRanking.candidates(emptyList(), bookmarks)
        PageRanking.rank("number 12", pages, now, folds.of(bookmarks))
        val took = (1..10).map {
            val start = System.nanoTime()
            PageRanking.rank("page number 12", pages, now, folds.of(bookmarks))
            (System.nanoTime() - start) / 1_000_000
        }.sorted()
        assertEquals(299, PageRanking.rank("12 number", pages, now, folds.of(bookmarks)).size)
        // Done beside the main thread; still, a keystroke must not wait on it.
        assert(took[took.size / 2] < 100) { "Ranking 10,000 bookmarks took $took ms" }
    }

    @Test
    fun keptFoldsOfBookmarksRankAsFreshOnesAndFollowARename() {
        val bookmarks = (0 until 10_000).map { Bookmark(it.toLong(), "https://site$it.example/", "Bookmark $it") }
        val folds = PageRanking.BookmarkFolds()
        val pages = PageRanking.candidates(emptyList(), bookmarks)
        val fresh = PageRanking.rank("site12", pages, now)
        assertEquals(fresh, PageRanking.rank("site12", pages, now, folds.of(bookmarks)))
        assertEquals(fresh, PageRanking.rank("site12", pages, now, folds.of(bookmarks)))
        // The same address under a new name is found by the new name, not the old.
        val renamed = bookmarks.map { if (it.id == 7L) it.copy(title = "Okapi news") else it }
        val after = PageRanking.candidates(emptyList(), renamed)
        assertEquals(listOf("https://site7.example/"), PageRanking.rank("okapi", after, now, folds.of(renamed)).map { it.url })
        assertEquals(emptyList<String>(), PageRanking.rank("okapi", pages, now, folds.of(bookmarks)).map { it.url })
    }
}
