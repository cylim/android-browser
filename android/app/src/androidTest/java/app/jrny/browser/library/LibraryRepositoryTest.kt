package app.jrny.browser.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.data.HistoryBound
import app.jrny.browser.data.HistoryEntity
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** History and bookmarks, each per Profile, against a throwaway database. */
@RunWith(AndroidJUnit4::class)
class LibraryRepositoryTest {

    private val database = JrnyDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    private val profiles = ProfileRepository(database.profiles())
    private var clock = 1_000L
    private val history = HistoryRepository(database.history()) { clock++ }
    private val bookmarks = BookmarkRepository(database.bookmarks()) { clock++ }
    private val personal = ProfileId("1")

    @Before
    fun firstProfile() = runBlocking { profiles.ensureFirstProfile("Personal") }

    @After
    fun close() = database.close()

    private suspend fun visited(profile: ProfileId = personal) = history.visits(profile).first()
    private suspend fun marked(profile: ProfileId = personal) = bookmarks.bookmarks(profile).first()

    @Test
    fun everyKeptVisitCanBeReadNotOnlyTheLatest500() = runBlocking {
        repeat(600) { history.record(personal, "https://example.com/$it") }
        val all = history.search(personal, "", limit = HistoryRepository.MAX_VISITS).first()
        assertEquals(600, all.size)
        assertEquals("https://example.com/599", all.first().url)
        assertEquals("https://example.com/0", all.last().url)
        assertEquals(200, history.search(personal, "", limit = 200).first().size)
    }

    /**
     * The history panel's pages: read on from where the list ends, the newest page kept live,
     * and older pages following a visit that goes, one that a sync brings back among them and
     * the oldest one that a full history drops.
     */
    @Test
    fun theHistoryReadsOnFromWhereItEndsAndFollowsWhatChanges() = runBlocking {
        val dao = database.history()
        (1..1_000).forEach { n -> dao.record(HistoryEntity(profileId = 1, url = "https://example.com/$n", title = if (n % 2 == 0) "Even $n" else "Odd $n", visitedAt = n * 10L), HistoryBound(most = 1_000)) }
        suspend fun all(query: String) = history.search(personal, query, limit = HistoryRepository.MAX_VISITS).first()
        val wanted = MutableStateFlow(HistoryRepository.PAGE)
        val shown = MutableStateFlow<List<Visit>?>(null)
        val reading = launch(kotlinx.coroutines.Dispatchers.Default) { history.browse(personal, "", wanted).collect { shown.value = it } }
        suspend fun until(why: String, ok: (List<Visit>) -> Boolean): List<Visit> =
            kotlinx.coroutines.withTimeoutOrNull(10_000) { shown.first { it != null && ok(it) } } ?: error("$why: ${shown.value?.size} shown")
        assertEquals(all("").take(200), until("first page") { it.size == 200 })
        wanted.value = 1_000
        assertEquals(all(""), until("every page") { it.size == 1_000 })

        // A new visit shows at the top, and nothing between the pages goes missing.
        dao.record(HistoryEntity(profileId = 1, url = "https://example.com/new", visitedAt = 20_000), HistoryBound(most = 1_001))
        assertEquals(all(""), until("the new visit") { it.first().url == "https://example.com/new" })
        // A visit in an older page goes.
        val gone = all("").first { it.url == "https://example.com/300" }
        history.delete(listOf(gone))
        assertEquals(all(""), until("the removed visit") { gone !in it })
        // A sync brings it back among the older pages.
        dao.record(HistoryEntity(profileId = 1, url = gone.url, title = gone.title, visitedAt = gone.visitedAt), HistoryBound(most = 1_001))
        assertEquals(all(""), until("the synced visit") { list -> list.any { it.url == gone.url } })
        // A full history drops its oldest visit when one more is made.
        dao.record(HistoryEntity(profileId = 1, url = "https://example.com/newer", visitedAt = 20_001), HistoryBound(most = 1_001))
        assertEquals(all(""), until("the oldest dropped") { list -> list.none { it.url == "https://example.com/1" } && list.first().url.endsWith("newer") })
        reading.cancel()

        // A search pages the same way.
        val odd = MutableStateFlow(HistoryRepository.PAGE)
        val found = MutableStateFlow<List<Visit>?>(null)
        val searching = launch(kotlinx.coroutines.Dispatchers.Default) { history.browse(personal, "ODD", odd).collect { found.value = it } }
        odd.value = 10_000
        val expected = all("odd")
        assertEquals(expected, kotlinx.coroutines.withTimeoutOrNull(10_000) { found.first { it?.size == expected.size } })
        searching.cancel()
    }

    /**
     * Scrolled to the end page after page as fast as each page shows, as a fling does: every
     * page read stays. A check of the older pages that started before the last page was read
     * once took that page away again, and the list stopped there.
     */
    @Test
    fun theHistoryKeepsEveryPageWhenScrolledQuickly() = runBlocking {
        val db = database.openHelper.writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("INSERT INTO history (profileId, url, title, visitedAt, search) VALUES (1, ?, '', ?, ?)").use { insert ->
                repeat(20_000) { i ->
                    insert.bindString(1, "https://example.com/$i")
                    insert.bindLong(2, 1_000L + i)
                    insert.bindString(3, SearchText.ofVisit("https://example.com/$i", ""))
                    insert.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val all = history.search(personal, "", limit = HistoryRepository.MAX_VISITS).first()
        repeat(5) { pass ->
            val wanted = MutableStateFlow(HistoryRepository.PAGE)
            val shown = MutableStateFlow(emptyList<Visit>())
            val reading = launch(kotlinx.coroutines.Dispatchers.Default) { history.browse(personal, "", wanted).collect { shown.value = it } }
            try {
                while (shown.value.size < all.size) {
                    wanted.value = shown.value.size + HistoryRepository.PAGE
                    val want = minOf(wanted.value, all.size)
                    kotlinx.coroutines.withTimeoutOrNull(5_000) { shown.first { it.size >= want } }
                        ?: error("pass $pass: wanted $want, ${shown.value.size} shown")
                }
                assertEquals(all, shown.value)
            } finally {
                reading.cancel()
            }
        }
    }

    @Test
    fun searchingFindsAddressesAndTitlesIgnoringCaseAndTakesWildcardsLiterally() = runBlocking {
        history.record(personal, "https://mail.example.com/inbox")
        history.record(personal, "https://news.example.org/")
        history.setTitle(personal, "https://news.example.org/", "Morning News")
        history.record(personal, "https://shop.example/100%_off")
        history.record(personal, "https://shop.example/1000-off")
        history.record(personal, "https://shop.example/a\\b")
        suspend fun found(query: String) = history.search(personal, query, limit = 100).first().map { it.url }

        assertEquals(listOf("https://mail.example.com/inbox"), found("MAIL"))
        assertEquals(listOf("https://news.example.org/"), found("morning"))
        // % and _ are themselves, not "anything".
        assertEquals(listOf("https://shop.example/100%_off"), found("0%_"))
        assertEquals(listOf("https://shop.example/a\\b"), found("a\\b"))
        assertEquals(emptyList<String>(), found("nowhere"))
        // Letters beyond ASCII too.
        history.record(personal, "https://news.example.ru/")
        history.setTitle(personal, "https://news.example.ru/", "Новости дня")
        history.record(personal, "https://firma.example.de/")
        history.setTitle(personal, "https://firma.example.de/", "über uns")
        assertEquals(listOf("https://news.example.ru/"), found("новости"))
        assertEquals(listOf("https://firma.example.de/"), found("ÜBER"))
        // The four Turkish i's are one letter, as a Turkish keyboard may type any of them.
        history.record(personal, "https://haber.example.tr/")
        history.setTitle(personal, "https://haber.example.tr/", "İSTANBUL HABERLERİ")
        history.record(personal, "https://isik.example.tr/")
        history.setTitle(personal, "https://isik.example.tr/", "Işık")
        assertEquals(listOf("https://haber.example.tr/"), found("istanbul haberleri"))
        assertEquals(listOf("https://isik.example.tr/"), found("ışık"))
        assertEquals(listOf("https://isik.example.tr/"), found("IŞIK"))
        // Another Profile's history is never searched.
        assertEquals(emptyList<Visit>(), history.search(ProfileId("2"), "", limit = 100).first())
    }

    @Test
    fun matchingPagesIgnoreCaseInEveryShippedLanguage() = runBlocking {
        history.record(personal, "https://pogoda.example.ru/")
        history.setTitle(personal, "https://pogoda.example.ru/", "Погода в Москве")
        history.record(personal, "https://haber.example.tr/")
        history.setTitle(personal, "https://haber.example.tr/", "İSTANBUL HABERLERİ")
        history.record(personal, "https://sub.example.de/")
        assertEquals(listOf("https://pogoda.example.ru/"), history.matching(personal, "погода").map { it.url })
        assertEquals(listOf("https://haber.example.tr/"), history.matching(personal, "istanbul").map { it.url })
        // The site that starts with the text comes first, whatever the case typed.
        assertEquals("https://sub.example.de/", history.matching(personal, "SUB").first().url)
    }

    /**
     * Among pages that match alike, one visited once today isn't cut before ranking by many
     * visited more often months ago: the prefilter weighs how lately, as the ranking does.
     */
    @Test
    fun aPageVisitedTodayIsKeptAmongManyVisitedMoreOftenMonthsAgo() = runBlocking {
        repeat(HistoryRepository.MAX_MATCHES + 10) { i ->
            repeat(3) { history.record(personal, "https://amazon.example/item$i") }
        }
        clock += 180L * 24 * 60 * 60 * 1000
        history.record(personal, "https://amazon.example/today")
        assertTrue(history.matching(personal, "amazon").any { it.url == "https://amazon.example/today" })
    }

    /** A page whose title or site has a word that starts with the text isn't lost among more visited pages that only contain it. */
    @Test
    fun aWordMatchIsKeptAmongMoreVisitedPagesThatOnlyContainTheText() = runBlocking {
        repeat(HistoryRepository.MAX_MATCHES + 10) { i ->
            repeat(2) { history.record(personal, "https://search.example/?q=thehacker$i") }
        }
        history.record(personal, "https://news.ycombinator.com/")
        history.setTitle(personal, "https://news.ycombinator.com/", "Hacker News")
        assertTrue(history.matching(personal, "hacker").any { it.url == "https://news.ycombinator.com/" })
    }

    @Test
    fun everyWordInAnyOrderFindsTheVisit() = runBlocking {
        history.record(personal, "https://github.com/cylim/android-browser")
        history.setTitle(personal, "https://github.com/cylim/android-browser", "Okapi")
        history.record(personal, "https://github.com/other")
        history.setTitle(personal, "https://github.com/other", "Other")
        suspend fun found(query: String) = history.search(personal, query, limit = 100).first().map { it.url }
        assertEquals(listOf("https://github.com/cylim/android-browser"), found("okapi github"))
        assertEquals(listOf("https://github.com/cylim/android-browser"), found(" GitHub   OKAPI "))
        assertEquals(emptyList<String>(), found("okapi gitlab"))
        assertEquals(listOf("https://github.com/cylim/android-browser"), history.matching(personal, "okapi github").map { it.url })
        val wanted = MutableStateFlow(HistoryRepository.PAGE)
        val shown = kotlinx.coroutines.withTimeout(10_000) { history.browse(personal, "android okapi", wanted).first() }
        assertEquals(listOf("https://github.com/cylim/android-browser"), shown.map { it.url })
    }

    /** The history's largest size: two words are still found as fast as one in the 5,000 below. */
    @Test
    fun searchingFiftyThousandVisitsForTwoWordsTakesLittleTime() = runBlocking {
        val db = database.openHelper.writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("INSERT INTO history (profileId, url, title, visitedAt, search) VALUES (1, ?, ?, ?, ?)").use { insert ->
                repeat(HistoryRepository.MAX_VISITS) { i ->
                    val url = "https://site${i % 700}.example/page/$i"
                    val title = "Страница $i İçerik"
                    insert.bindString(1, url)
                    insert.bindString(2, title)
                    insert.bindLong(3, i.toLong())
                    insert.bindString(4, SearchText.ofVisit(url, title))
                    insert.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        history.matching(personal, "x")
        val took = (1..10).map { i ->
            val start = System.nanoTime()
            history.matching(personal, if (i % 2 == 0) "içerik страница 4" else "site12 içerik")
            history.search(personal, "içerik страница 4", limit = 200).first()
            (System.nanoTime() - start) / 1_000_000
        }.sorted()
        assertEquals(HistoryRepository.MAX_MATCHES, history.matching(personal, "site12 içerik").size)
        assertTrue("Searching 50,000 visits for two words took $took ms", took[took.size / 2] < MAX_SEARCH_MS)
    }

    @Test
    fun searchingFiveThousandVisitsTakesLittleTime() = runBlocking {
        val dao = database.history()
        repeat(5_000) { i ->
            dao.record(HistoryEntity(profileId = 1, url = "https://site${i % 700}.example/page/$i", title = "Страница $i İçerik", visitedAt = i.toLong()), HistoryBound(most = HistoryRepository.MAX_VISITS))
        }
        // The first query warms the statement up, as the person's first letter does.
        history.matching(personal, "x")
        val took = (1..10).map { i ->
            val start = System.nanoTime()
            history.matching(personal, if (i % 2 == 0) "страница 4" else "içerik")
            history.search(personal, "страница 4", limit = 200).first()
            (System.nanoTime() - start) / 1_000_000
        }.sorted()
        assertEquals(HistoryRepository.MAX_MATCHES, history.matching(personal, "içerik").size)
        // A letter typed must not wait on the history. It takes about 50 ms on the emulator.
        assertTrue("Searching 5,000 visits took ${took} ms", took[took.size / 2] < MAX_SEARCH_MS)
    }

    @Test
    fun everyVisitToAPageGoesAtOnceAndClearingCanStopAtATime() = runBlocking {
        listOf("a", "b", "a#top", "c", "a", "d").forEach { history.record(personal, "https://example.com/$it") }
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        history.record(work, "https://example.com/a")
        history.deletePage(personal, visited().first { it.url == "https://example.com/a" }.url)
        assertEquals(listOf("d", "c", "b"), visited().map { it.url.substringAfterLast('/') })
        assertEquals(1, visited(work).size)
        // Clearing from c's visit on keeps the older b.
        val since = visited().first { it.url.endsWith("/c") }.visitedAt
        history.clear(personal, since)
        assertEquals(listOf("b"), visited().map { it.url.substringAfterLast('/') })
    }

    @Test
    fun everyVisitToASiteAndItsSubdomainsGoesAndNoOtherSite() = runBlocking {
        listOf("https://example.com/a", "https://www.example.com/b", "http://mail.example.com:8080/c", "https://user@example.com/d", "https://notexample.com/e", "https://example.org/f")
            .forEach { history.record(personal, it) }
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        history.record(work, "https://example.com/a")
        history.deleteSite(personal, "example.com")
        assertEquals(listOf("f", "e"), visited().map { it.url.substringAfterLast('/') })
        assertEquals(1, visited(work).size)
    }

    @Test
    fun theStartPageReadsOnlyItsLatestPages() = runBlocking {
        listOf("a", "b", "a#top", "c", "d", "e", "f", "g").forEach { history.record(personal, "https://example.com/$it") }
        val read = history.recentPages(personal, pages = 6).first()
        // a's two visits, one under another fragment, are one page; b is older than the 6 newest.
        assertEquals(listOf("g", "f", "e", "d", "c", "a#top", "a"), read.map { it.url.substringAfterLast('/') })
    }

    @Test
    fun visitsAreListedNewestFirstAndOnlyWebPagesAreKept() = runBlocking {
        history.record(personal, "https://example.com/one")
        history.record(personal, "about:blank")
        history.record(personal, "data:text/html,<p>hi</p>")
        history.record(personal, "javascript:alert(1)")
        history.record(personal, "http://example.org/two")
        assertEquals(listOf("http://example.org/two", "https://example.com/one"), visited().map { it.url })
    }

    @Test
    fun matchingPagesComeFromTheWholeHistoryWithEveryVisitCounted() = runBlocking {
        // The oldest visit, beyond the latest 500 the history list shows.
        history.record(personal, "https://rare.example/")
        history.setTitle(personal, "https://rare.example/", "Rare find")
        repeat(600) { i ->
            history.record(personal, "https://often.example/")
            history.record(personal, "https://page$i.example/rare")
        }
        val rare = history.matching(personal, "rare").associateBy { it.url }
        // The site that starts with the text comes first, though visited once.
        assertEquals("https://rare.example/", history.matching(personal, "rare").first().url)
        assertEquals(PageCandidate("https://rare.example/", "Rare find", 1, 1_000L, bookmarked = false), rare["https://rare.example/"])
        assertEquals(HistoryRepository.MAX_MATCHES, rare.size)
        // Every visit of a page counts, also those whose title was never set, and only its latest title is kept.
        history.setTitle(personal, "https://often.example/", "Often")
        assertEquals(600, history.matching(personal, "often").single().visits)
        assertEquals(600, history.matching(personal, "Ofte").single().visits)
        // The text is taken as it is, not as a pattern.
        assertEquals(emptyList<PageCandidate>(), history.matching(personal, "%"))
        assertEquals(emptyList<PageCandidate>(), history.matching(personal, "rare_"))
        // Only the Profile's own.
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        assertEquals(emptyList<PageCandidate>(), history.matching(work, "rare"))
    }

    @Test
    fun aTitleGoesToTheLatestVisitOfThatAddress() = runBlocking {
        history.record(personal, "https://example.com/")
        history.record(personal, "https://example.org/")
        history.record(personal, "https://example.com/")
        history.setTitle(personal, "https://example.com/", "Example")
        history.setTitle(personal, "https://example.org/", "   ")
        assertEquals(listOf("Example", "", ""), visited().map { it.title })
    }

    @Test
    fun visitingTheLatestAddressAgainKeepsOneVisitWithTheNewTime() = runBlocking {
        val first = history.record(personal, "https://example.com/")!!
        history.setTitle(personal, "https://example.com/", "Example")
        val again = history.record(personal, "https://example.com/")!!
        val only = visited().single()
        assertEquals(first.id, only.id)
        assertEquals(first.id, again.id)
        assertEquals("Example", only.title)
        assertEquals(1_001L, only.visitedAt)

        // Not the latest any more: a later return to it is a visit of its own.
        history.record(personal, "https://example.org/")
        history.record(personal, "https://example.com/")
        assertEquals(3, visited().size)
    }

    @Test
    fun aVisitThatWasOnlyARedirectsStopIsTakenBack() = runBlocking {
        // A new row goes.
        history.record(personal, "https://example.com/")
        val hop = history.record(personal, "https://example.com/hop")!!
        history.takeBack(hop)
        assertEquals(listOf("https://example.com/"), visited().map { it.url })

        // A repeat of the latest visit keeps its row and gets its earlier time back.
        val earlier = visited().single().visitedAt
        val repeat = history.record(personal, "https://example.com/")!!
        assertEquals(earlier, repeat.previousVisitedAt)
        history.takeBack(repeat)
        assertEquals(earlier, visited().single().visitedAt)
    }

    @Test
    fun theOldestVisitsGoOnceThereAreTooMany() = runBlocking {
        val dao = database.history()
        (1..5).forEach { n -> dao.record(HistoryEntity(profileId = 1, url = "https://example.com/$n", visitedAt = n.toLong()), HistoryBound(most = 3)) }
        assertEquals(listOf("https://example.com/5", "https://example.com/4", "https://example.com/3"), visited().map { it.url })
    }

    /** Visits of the last 90 days all stay; older ones go only past the latest 5,000, as Chrome keeps 90 days. */
    @Test
    fun visitsOfTheLast90DaysStayAndOlderOnesGoOnlyPastTheLatest5000() = runBlocking {
        val day = 24L * 60 * 60 * 1000
        val now = 1_000 * day
        val dao = database.history()
        val bound = HistoryRepository.bound(now)
        // Two old visits, then 5,000 recent ones: both old ones are past the latest 5,000.
        listOf(now - 200 * day, now - 100 * day).forEachIndexed { i, at -> dao.record(HistoryEntity(profileId = 1, url = "https://old.example/$i", visitedAt = at), bound) }
        assertEquals(2, history.search(personal, "old.example", limit = 10).first().size)
        repeat(HistoryRepository.MIN_VISITS) { i -> dao.record(HistoryEntity(profileId = 1, url = "https://new.example/$i", visitedAt = now - 80 * day + i), bound) }
        assertEquals(emptyList<Visit>(), history.search(personal, "old.example", limit = 10).first())
        // Visits within 90 days stay past 5,000.
        repeat(10) { i -> dao.record(HistoryEntity(profileId = 1, url = "https://more.example/$i", visitedAt = now - day + i), bound) }
        assertEquals(HistoryRepository.MIN_VISITS + 10, history.search(personal, "", limit = HistoryRepository.MAX_VISITS).first().size)
        // The most it keeps still holds within 90 days.
        dao.record(HistoryEntity(profileId = 1, url = "https://last.example/", visitedAt = now), HistoryBound(most = 100, least = 5, since = now - 90 * day))
        assertEquals(100, history.search(personal, "", limit = HistoryRepository.MAX_VISITS).first().size)
    }

    /**
     * The suggestions read one row per page, kept by the database from the visits: every way a
     * visit is written or goes, here or from a backup, sync or a Profile's deletion, keeps it true.
     */
    @Test
    fun eachPageOfTheHistoryIsKeptInStepWithItsVisits() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        suspend fun pages(profile: ProfileId = personal) =
            database.openHelper.readableDatabase.query("SELECT url, title, visits, lastVisited FROM history_pages WHERE profileId = ${profile.value} ORDER BY url").use { rows ->
                buildList { while (rows.moveToNext()) add(listOf(rows.getString(0), rows.getString(1), rows.getInt(2).toString(), rows.getLong(3).toString())) }
            }
        suspend fun fromVisits(profile: ProfileId = personal) =
            database.openHelper.readableDatabase.query(
                "SELECT url, COALESCE((SELECT title FROM history AS n WHERE n.profileId = h.profileId AND n.url = h.url AND title != '' ORDER BY visitedAt DESC LIMIT 1), ''), " +
                    "COUNT(*), MAX(visitedAt) FROM history AS h WHERE profileId = ${profile.value} GROUP BY url ORDER BY url",
            ).use { rows -> buildList { while (rows.moveToNext()) add(listOf(rows.getString(0), rows.getString(1), rows.getInt(2).toString(), rows.getLong(3).toString())) } }

        listOf("a", "b", "a", "c#top", "c", "a").forEach { history.record(personal, "https://example.com/$it") }
        history.setTitle(personal, "https://example.com/a", "Page A")
        history.record(personal, "https://example.com/b")
        history.record(work, "https://example.com/a")
        assertEquals(fromVisits(), pages())
        assertEquals(listOf("https://example.com/a", "Page A", "3"), pages().first().take(3))
        // A later visit without a title keeps the page's latest title.
        history.record(personal, "https://example.com/a")
        assertEquals("Page A", pages().first()[1])
        assertEquals(fromVisits(), pages())

        history.delete(visited().filter { it.url.endsWith("/b") }.take(1))
        assertEquals(fromVisits(), pages())
        history.deletePage(personal, "https://example.com/c")
        assertEquals(fromVisits(), pages())
        history.deleteSite(personal, "example.org")
        history.record(personal, "https://example.org/x")
        history.deleteSite(personal, "example.org")
        assertEquals(fromVisits(), pages())
        history.clear(personal, since = visited()[1].visitedAt)
        assertEquals(fromVisits(), pages())
        assertEquals(fromVisits(work), pages(work))
        history.clear(personal)
        assertEquals(emptyList<List<String>>(), pages())

        // A Profile's deletion takes its pages.
        profiles.delete(work)
        assertEquals(emptyList<List<String>>(), pages(work))
    }

    @Test
    fun eachProfileHasItsOwnHistoryAndClearingOneLeavesTheOther() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        history.record(personal, "https://example.com/personal")
        history.record(work, "https://example.com/work")
        assertEquals(listOf("https://example.com/personal"), visited(personal).map { it.url })

        history.clear(personal)
        assertEquals(emptyList<Visit>(), visited(personal))
        assertEquals(listOf("https://example.com/work"), visited(work).map { it.url })

        // Several visits picked together go in one step, and only those.
        history.record(work, "https://example.com/work/2")
        history.record(work, "https://example.com/work/3")
        history.delete(visited(work).filter { !it.url.endsWith("/3") })
        assertEquals(listOf("https://example.com/work/3"), visited(work).map { it.url })
    }

    @Test
    fun anAddressIsBookmarkedOnceInAProfileAndSeparatelyInAnother() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        bookmarks.add(personal, "https://example.com/", "Example")
        bookmarks.add(personal, "https://example.com/", "Example again")
        bookmarks.add(personal, "data:text/html,<p>no</p>", "Not a web page")
        bookmarks.add(work, "https://example.com/", "Example at work")
        assertEquals(listOf("Example"), marked(personal).map { it.title })
        assertEquals(listOf("Example at work"), marked(work).map { it.title })

        bookmarks.remove(personal, "https://example.com/")
        assertEquals(emptyList<Bookmark>(), marked(personal))
        assertEquals(1, marked(work).size)
        bookmarks.delete(marked(work).single())
        assertEquals(emptyList<Bookmark>(), marked(work))
    }

    @Test
    fun aBookmarkTakesANewAddressButNotOneItsProfileHasAlready() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        bookmarks.add(personal, "https://old.example/page", "Page")
        bookmarks.add(personal, "https://taken.example/", "Taken")
        bookmarks.add(work, "https://new.example/page", "At work")
        val page = marked().first { it.title == "Page" }

        assertEquals(AddressChange.NotAnAddress, bookmarks.setAddress(page, "two words"))
        assertEquals(AddressChange.NotAnAddress, bookmarks.setAddress(page, "https://user:secret@new.example/"))
        assertEquals(AddressChange.AlreadyBookmarked, bookmarks.setAddress(page, "https://taken.example/"))
        // Another Profile's bookmark of it doesn't count. Typed as in the address field.
        assertEquals(AddressChange.Done, bookmarks.setAddress(page, " new.example/page "))
        val moved = marked().first { it.id == page.id }
        assertEquals("http://new.example/page" to "Page", moved.url to moved.title)
        assertEquals(page.folderId, moved.folderId)
        assertEquals(listOf("https://new.example/page"), marked(work).map { it.url })
    }

    @Test
    fun aBookmarkIsToggledByWhatThatProfileHasNotByWhatAnotherHas() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        bookmarks.add(personal, "https://example.com/", "Example")

        // Work has no bookmark of it, so toggling there adds one and leaves Personal's alone.
        assertEquals(true, bookmarks.toggle(work, "https://example.com/", "Example"))
        assertEquals(1, marked(work).size)
        assertEquals(1, marked(personal).size)

        assertEquals(false, bookmarks.toggle(work, "https://example.com/", "Example"))
        assertEquals(emptyList<Bookmark>(), marked(work))
        assertEquals(1, marked(personal).size)
        assertEquals(false, bookmarks.toggle(work, "data:text/html,<p>no</p>", "Not a web page"))
    }

    @Test
    fun deletingAProfileRemovesItsHistoryAndBookmarksAtOnceAndNothingIsAddedAfter() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        history.record(work, "https://example.com/private-to-work")
        bookmarks.add(work, "https://example.com/private-to-work", "Work")
        history.record(personal, "https://example.com/personal")

        profiles.delete(work)

        assertEquals(emptyList<Visit>(), visited(work))
        assertEquals(emptyList<Bookmark>(), marked(work))
        // A page of the deleted Profile that is still closing must not write after the delete.
        history.record(work, "https://example.com/late")
        bookmarks.add(work, "https://example.com/late", "Late")
        assertEquals(emptyList<Visit>(), visited(work))
        assertEquals(emptyList<Bookmark>(), marked(work))
        assertEquals(1, visited(personal).size)
    }

    private companion object {
        /** The median time of one search and one matching, both over 5,000 visits. */
        const val MAX_SEARCH_MS = 250L
    }

    /** Whether a Profile went to a site over https before (SPEC, "Secure connections"): its scheme, host and port, nothing like it. */
    @Test
    fun aVisitOverHttpsIsFoundByItsOriginOnly() = runBlocking {
        history.record(personal, "https://bank.example/login?next=1")
        history.record(personal, "http://news.example/")
        val dao = database.history()
        assertTrue(dao.visited(1, "https://bank.example"))
        assertEquals(false, dao.visited(1, "https://news.example"))
        assertEquals(false, dao.visited(1, "https://bank.example:8443"))
        assertEquals(false, dao.visited(1, "https://bank.ex"))
        assertEquals(false, dao.visited(1, "https://bank.example.evil"))
        assertEquals(false, dao.visited(2, "https://bank.example"))
    }
}
