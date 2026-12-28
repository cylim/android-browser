package app.jrny.browser.measure

import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.MainActivity
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.data.HistoryPages
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.library.HistoryRepository
import app.jrny.browser.library.SearchText
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/**
 * How fast Okapi answers what is typed with a full history, and how fast its window starts (SPEC,
 * "Performance"). Timings on an emulator vary with the machine, so each budget is several times
 * what the emulator takes, and the result is printed for the log. What doesn't vary is the plan
 * SQLite makes for each query: a history query that reads the whole table, as one would without
 * the (profileId, visitedAt) index, fails here on any machine.
 */
@RunWith(AndroidJUnit4::class)
class TypingAndStartTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** Every statement the database ran, with its arguments, as SQLite got it. */
    private val statements = Collections.synchronizedList(mutableListOf<Pair<String, List<Any?>>>())
    private val database = Room.inMemoryDatabaseBuilder(context, JrnyDatabase::class.java)
        .setQueryCallback({ sql, args -> statements += sql to args.toList() }, Runnable::run)
        .addCallback(HistoryPages)
        .build()
    private val repositories = Repositories(database)
    private val prefs = context.getSharedPreferences("measure-${System.nanoTime()}", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var browser: BrowserState? = null

    @After
    fun cleanUp() {
        browser?.let { onMain { it.destroy() } }
        scope.cancel()
        database.close()
        context.deleteSharedPreferences(prefs.toString())
    }

    /** A Profile with a full history, 50,000 visits over 400 sites, and 300 bookmarks, shown in a BrowserState. */
    private fun fullProfile(): BrowserState {
        runBlocking {
            repositories.profiles.ensureFirstProfile("Personal")
            fillHistory(HistoryRepository.MAX_VISITS)
            val personal = repositories.profiles.activeProfile.first()!!.id
            repeat(300) { repositories.bookmarks.add(personal, "https://${SITES[it]}/", "Bookmark ${SITES[it]}") }
        }
        val services = BrowserServices(
            context, repositories, FakeDownloader(), PrivateTabs(), SettingsRepository(prefs), LinkWrapperRepository(prefs),
            SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(File(context.cacheDir, "measure-icons-${System.nanoTime()}")),
        )
        return onMain { BrowserState(context, services, scope) }.also { browser = it }
    }

    /**
     * Writes [count] visits to Profile 1, each to its own page, in one transaction: writing them one
     * by one, as browsing does, would take minutes. The triggers keep their pages as for any visit.
     */
    private fun fillHistory(count: Int) {
        // One a minute up to now: 35 days, all within the 90 days kept.
        val first = System.currentTimeMillis() - count * 60_000L
        val db = database.openHelper.writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("INSERT INTO history (profileId, url, title, visitedAt, search) VALUES (1, ?, ?, ?, ?)").use { insert ->
                repeat(count) { i ->
                    val site = SITES[i % SITES.size]
                    val url = "https://$site/article/$i"
                    val title = "${site.substringBefore('.')} story $i"
                    insert.bindString(1, url)
                    insert.bindString(2, title)
                    insert.bindLong(3, first + i * 60_000L)
                    insert.bindString(4, SearchText.ofVisit(url, title))
                    insert.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun report(line: String) =
        instrumentation.sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\n$line\n") })

    @Test
    fun eachLetterTypedIsAnsweredQuicklyWithAFullHistory() {
        val browser = fullProfile()
        await("active Profile") { browser.active.value != null }
        val tab = onMain { browser.active.value!!.selected }
        // The first letter warms the statements up, as the first letter typed does.
        runBlocking { browser.suggest(tab, "q") }
        val word = "wikipedia story 4"
        val took = (1..word.length).map { letters ->
            val start = System.nanoTime()
            val offered = runBlocking { browser.suggest(tab, word.take(letters)) }
            assertTrue("something is offered for ${word.take(letters)}", offered.isNotEmpty())
            (System.nanoTime() - start) / 1_000_000
        }
        val median = took.sorted()[took.size / 2]
        report("Suggestions at 50,000 visits, ms per letter: $took, median $median")
        assertTrue("A letter waited $median ms in the middle: $took", median < MAX_MEDIAN_MS)
        assertTrue("A letter waited ${took.max()} ms: $took", took.max() < MAX_LETTER_MS)
    }

    /** A visit at a full history drops the oldest one, without reading the 50,000 it keeps. */
    @Test
    fun aVisitIsWrittenQuicklyWithAFullHistory() {
        val browser = fullProfile()
        await("active Profile") { browser.active.value != null }
        val personal = onMain { browser.active.value!!.profile.id }
        val took = (1..20).map { i ->
            val start = System.nanoTime()
            runBlocking { repositories.history.record(personal, "https://new.example/$i") }
            (System.nanoTime() - start) / 1_000_000
        }
        val median = took.sorted()[took.size / 2]
        report("A visit at 50,000 visits, ms: $took, median $median")
        assertTrue("A visit took $median ms in the middle: $took", median < MAX_VISIT_MS)
        val kept = runBlocking { repositories.history.search(personal, "", HistoryRepository.MAX_VISITS + 1).first() }
        assertEquals(HistoryRepository.MAX_VISITS, kept.size)
        assertEquals("https://new.example/20", kept.first().url)
    }

    @Test
    fun theHistoryQueriesOfTypingAndSearchingReadOnlyTheProfilesRows() {
        val browser = fullProfile()
        await("active Profile") { browser.active.value != null }
        val tab = onMain { browser.active.value!!.selected }
        val personal = onMain { browser.active.value!!.profile.id }
        statements.clear()
        runBlocking {
            browser.suggest(tab, "wiki")
            repositories.history.search(personal, "wiki", limit = 200).first()
            repositories.history.recentPages(personal, 6).first()
        }
        val history = historyPlans()
        assertTrue("the history was asked: ${statements.map { it.first }}", history.isNotEmpty())
        history.forEach { (sql, plan) -> assertTrue("Reads the whole history: $sql\n$plan", plan.none(::readsTheWholeHistory)) }

        // The same check sees the scan once the indexes are gone, as without them in the schema.
        database.openHelper.writableDatabase.execSQL("DROP INDEX index_history_profileId_visitedAt")
        database.openHelper.writableDatabase.execSQL("DROP INDEX index_history_profileId_url_visitedAt")
        assertTrue("without the index a query reads the whole history", historyPlans().any { (_, plan) -> plan.any(::readsTheWholeHistory) })
    }

    /** SQLite's plan for each statement run on the history, as EXPLAIN QUERY PLAN gives it. */
    private fun historyPlans(): List<Pair<String, List<String>>> =
        statements.toList().filter { (sql, _) -> sql.trimStart().startsWith("SELECT", ignoreCase = true) && Regex("""\bhistory(_pages)?\b""").containsMatchIn(sql) }
            .distinctBy { it.first }
            .map { (sql, args) ->
                val plan = database.openHelper.readableDatabase.query(SimpleSQLiteQuery("EXPLAIN QUERY PLAN $sql", args.toTypedArray())).use { rows ->
                    buildList { while (rows.moveToNext()) add(rows.getString(rows.getColumnIndexOrThrow("detail"))) }
                }
                sql to plan
            }

    /** A step that reads every row of the history or its pages: a scan of the table, or of an index, unrestricted. */
    private fun readsTheWholeHistory(step: String): Boolean =
        Regex("""^SCAN (TABLE )?history(_pages)?\b""").containsMatchIn(step) ||
            Regex("""^SCAN (TABLE )?\w+ USING (COVERING )?INDEX (index_history|sqlite_autoindex_history)""").containsMatchIn(step)

    /**
     * The window, from its start to showing the Active Profile's Tabs, in a process where the
     * engine has already started: what Android's own "warm start" measures. A cold start adds
     * the engine's start, measured by hand (docs/SPEC.md, "Performance").
     */
    @Test
    fun theWindowShowsItsTabsSoonAfterItStarts() {
        val took = (1..3).map {
            val start = System.nanoTime()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var shown = false
                val deadline = System.currentTimeMillis() + 30_000
                while (!shown) {
                    check(System.currentTimeMillis() < deadline) { "The window never showed its Tabs" }
                    scenario.onActivity { shown = it.browser?.active?.value != null && it.window.decorView.isLaidOut }
                    if (!shown) Thread.sleep(10)
                }
                (System.nanoTime() - start) / 1_000_000
            }
        }
        val median = took.sorted()[1]
        report("Window start to Tabs, ms: $took, median $median")
        assertTrue("The window took $median ms in the middle: $took", median < MAX_START_MS)
        assertEquals(3, took.size)
    }

    private companion object {
        /** 400 sites, the first 300 of which are bookmarked. */
        val SITES = (0 until 400).map { if (it == 0) "wikipedia.org" else "site$it.example" }

        /** About 30 ms on the emulator. */
        const val MAX_MEDIAN_MS = 200L

        /** A few ms on the emulator. */
        const val MAX_VISIT_MS = 100L
        const val MAX_LETTER_MS = 1_000L

        /** About 500 ms on the emulator. */
        const val MAX_START_MS = 3_000L
    }
}
