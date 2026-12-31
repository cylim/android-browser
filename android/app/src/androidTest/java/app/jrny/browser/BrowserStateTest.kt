package app.jrny.browser

import app.jrny.browser.tab.WindowSlot

import app.jrny.browser.tab.firstWindow

import app.jrny.browser.engine.UpdateNotice
import android.content.ComponentCallbacks2
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestPages.titled
import app.jrny.browser.backup.BackupFailure
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.backup.BackupSummary
import app.jrny.browser.backup.ImportMode
import app.jrny.browser.data.HistoryBound
import app.jrny.browser.data.HistoryEntity
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.download.Download
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadWaits
import app.jrny.browser.download.DownloadSource
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.download.Failure
import app.jrny.browser.download.FileNotice
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.rules.LinkWrapper
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.rules.SiteRule
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.HistoryRange
import app.jrny.browser.library.HistoryRepository
import app.jrny.browser.library.Visit
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.SearchChoice
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.tab.ClientCertificates
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BrowserState with real GeckoView sessions and a throwaway database: at most 5 Tabs are live across all
 * Profiles, unloaded Tabs load again when shown, and Tabs come back after the app is killed.
 */
@RunWith(AndroidJUnit4::class)
class BrowserStateTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val profiles = repositories.profiles
    private val tabs = repositories.tabs
    private val downloader = FakeDownloader()
    private var privateTabs = PrivateTabs()
    private val settingsFile = "test-settings-${System.nanoTime()}"
    // As an install from before "Hide cookie notices": it is off and offered (SPEC, "Cookie notices").
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE), existingInstall = true)
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))

    /** Suggests "<query> one" and "<query> two", and records what it was asked. */
    private val asked = java.util.Collections.synchronizedList(mutableListOf<Pair<SearchChoice, String>>())
    /** When set, the engine answers only once the test completes it. */
    @Volatile private var engineAnswers: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private val suggestions = SearchSuggestions { engine, query ->
        asked += engine to query
        engineAnswers?.await()
        listOf("$query one", "$query two")
    }
    private val iconFolder = java.io.File(context.cacheDir, "test-site-icons-${System.nanoTime()}")
    private val siteIcons = app.jrny.browser.icons.SiteIconStore(iconFolder)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private val scopes = mutableListOf<CoroutineScope>()
    private val browsers = mutableListOf<BrowserState>()

    @Before
    fun firstProfile() {
        runBlocking { profiles.ensureFirstProfile("Personal") }
    }

    @After
    fun close() {
        onMain { browsers.forEach(BrowserState::destroy) }
        // Wait for the state flows' queries to finish: closing the database under a running one
        // crashes the test process.
        runBlocking { (scopes + servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
    }

    /** A BrowserState, as the activity makes one, on the shared database. */
    private fun newBrowser(
        liveTabLimit: Int = LiveTabLimit.MOST,
        releaseList: String = app.jrny.browser.engine.ReleaseList.ADDRESS,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main.immediate,
    ): BrowserState {
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        scopes += scope
        val services = BrowserServices(context, repositories, downloader, privateTabs, settings, linkWrappers, suggestions, siteIcons, liveTabLimit, releaseList, scope = servicesScope)
        return onMain { BrowserState(context, services, scope) }.also { browsers += it }
    }

    /** The Active Profile and its Tabs, once the database has given them. */
    private fun active(browser: BrowserState): ActiveProfileTabs {
        await("active Profile") { browser.active.value != null }
        return onMain { browser.active.value!! }
    }

    /**
     * Personal, active, and a new Work Profile, made before any BrowserState. Creating a Profile
     * makes it active, and a BrowserState made earlier gives that change some milliseconds later:
     * a test that then read "the Active Profile's selected Tab" got Personal's or Work's Tab by timing.
     */
    private fun personalAndWork(): Pair<Profile, Profile> = runBlocking {
        val personal = profiles.activeProfile.first()!!
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build)
        profiles.activate(personal.id)
        personal to work
    }

    /** Waits for the Active Profile's selected Tab to be [id], then shows it, as BrowserScreen does. */
    private fun show(browser: BrowserState, id: TabId): Tab {
        await("tab $id selected") { browser.active.value?.selected?.id == id }
        return onMain {
            browser.tabFor(browser.active.value!!.selected).also { browser.shown(id) }
        }
    }

    private fun load(tab: Tab, url: String, title: String) {
        onMain { tab.load(url) }
        await("$title loaded") { !tab.isLoading && tab.title == title }
    }

    /** Opens a Private Tab in the Active Profile and returns it, shown. */
    private fun openPrivate(browser: BrowserState): Pair<TabId, Tab> {
        val profile = active(browser).profile
        onMain { browser.openPrivateTab(profile) }
        await("private tab selected") { browser.active.value?.selected?.isPrivate == true }
        val id = active(browser).selected.id
        return id to show(browser, id)
    }

    /** Loads [url] and waits for the page's title to satisfy [title]. */
    private fun loadUntil(tab: Tab, url: String, title: (String) -> Boolean) {
        onMain { tab.load(url) }
        await("loaded $url") { !tab.isLoading && tab.url == url && title(tab.title) }
    }

    /** Waits until [condition], checked on the test thread, holds: it may wait on the main thread itself. */
    private fun awaitTrue(what: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for: $what")
            Thread.sleep(100)
        }
    }

    /** Waits until [id]'s saved address and title are [url] and [title]. */
    private fun awaitSaved(browser: BrowserState, id: TabId, url: String, title: String) {
        await("tab $id saved") {
            browser.active.value?.tabs?.any { it.id == id && it.url == url && it.title == title } == true
        }
    }

    @Test
    fun anEncryptedBackupOpensOnlyWithItsPasswordAndReplacingDeletesTheProfilesHere() {
        val browser = newBrowser()
        val first = active(browser).profile
        runBlocking { repositories.bookmarks.add(first.id, "https://kept.example/", "Kept") }
        val file = java.io.File(context.cacheDir, "test-backup-${System.nanoTime()}.json")
        val uri = android.net.Uri.fromFile(file)
        try {
            onMain { browser.exportBackup(uri, "correct horse".toCharArray(), history = true) }
            await("exported", BACKUP_WAIT_MS) { browser.backupStep == BackupStep.Exported() }
            assertFalse(file.readText().contains("kept.example"))

            onMain {
                browser.dismissBackup()
                browser.openBackup(uri)
            }
            await("asked for the password", BACKUP_WAIT_MS) { browser.backupStep == BackupStep.NeedsPassword() }
            onMain { browser.unlockBackup("wrong horse".toCharArray()) }
            await("told it's wrong", BACKUP_WAIT_MS) { browser.backupStep == BackupStep.NeedsPassword(wrong = true) }
            onMain { browser.unlockBackup("correct horse".toCharArray()) }
            await("opened", BACKUP_WAIT_MS) { browser.backupStep is BackupStep.Ready }
            assertEquals(BackupSummary(listOf("Personal"), bookmarks = 1, visits = 0, tabs = 0), (onMain { browser.backupStep } as BackupStep.Ready).summary.copy(settings = app.jrny.browser.settings.Settings()))

            onMain { browser.importBackup(ImportMode.Replace, allows = false) }
            await("imported", BACKUP_WAIT_MS) { browser.backupStep == BackupStep.Imported(ImportMode.Replace) }
            // The same Profile again, under a new id; the one that was here waits for its web data to go.
            await("replaced") { browser.active.value?.profile?.let { it.name == "Personal" && it.id != first.id } == true }
            assertEquals(listOf(first.id), runBlocking { profiles.pendingDeletion() })
            val restored = active(browser).profile
            assertEquals(listOf("https://kept.example/"), runBlocking { repositories.bookmarks.bookmarks(restored.id).first().map { it.url } })
        } finally {
            file.delete()
        }
    }

    @Test
    fun desktopSiteEverywhereAsksEverySiteButOneSetOtherwise() {
        TestServer(mapOf("/agent" to "echo-agent")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            onMain { browser.openLinkInProfile(profile, server.url("/agent")) }
            await("the page") { browser.active.value?.selected?.url == server.url("/agent") }
            val saved = onMain { browser.active.value!!.selected }
            val tab = onMain { browser.tabFor(saved) }
            await("mobile agent") { !tab.isLoading && "Android" in tab.title }

            // On: the open page loads again as the desktop version, as will every other site.
            settings.update { it.copy(desktopEverywhere = true) }
            await("desktop agent") { !tab.isLoading && "X11" in tab.title && "Android" !in tab.title }

            // Set otherwise for the site from the page menu: the Profile keeps it.
            onMain { browser.setDesktopSite(saved, tab, false) }
            await("mobile agent again") { !tab.isLoading && "Android" in tab.title }
            val site = SiteOrigin.of(server.url("/agent"))!!
            await("kept") { runBlocking { repositories.siteSettings.get(saved.profileId, site, SiteSetting.DesktopSite) } == false }

            // Back to the setting's choice: nothing is kept for the site.
            onMain { browser.setDesktopSite(saved, tab, true) }
            await("desktop agent again") { !tab.isLoading && "X11" in tab.title }
            await("forgotten") { runBlocking { repositories.siteSettings.get(saved.profileId, site, SiteSetting.DesktopSite) } == null }
        }
    }

    @Test
    fun aFileThatIsNotABackupIsTold() {
        val browser = newBrowser()
        val file = java.io.File(context.cacheDir, "test-not-backup-${System.nanoTime()}.json").apply { writeText("{\"hello\":1}") }
        try {
            onMain { browser.openBackup(android.net.Uri.fromFile(file)) }
            await("told") { browser.backupStep == BackupStep.Failed(BackupFailure.NotABackup) }
            onMain { browser.importBackup(ImportMode.Replace, allows = false) }
            assertEquals(BackupStep.Failed(BackupFailure.NotABackup), onMain { browser.backupStep })
        } finally {
            file.delete()
        }
    }

    @Test
    fun atMostFiveTabsAreLiveAndAnUnloadedTabLoadsAgain() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        val opened = (1..7).map { n ->
            val id = runBlocking { tabs.open(firstWindow(personal)) }
            val tab = show(browser, id)
            load(tab, titled("page$n"), "page$n navigate")
            awaitSaved(browser, id, titled("page$n"), "page$n navigate")
            id
        }
        assertEquals(onMain { browser.liveTabLimit }, onMain { browser.liveTabCount })
        assertFalse(onMain { browser.isLive(opened[0]) })
        assertFalse(onMain { browser.isLive(opened[1]) })
        (2..6).forEach { assertTrue(onMain { browser.isLive(opened[it]) }) }

        // Showing the first Tab again loads its saved address, and the least recently shown goes.
        runBlocking { tabs.select(opened[0], WindowSlot.First) }
        val reloaded = show(browser, opened[0])
        await("first page back") { !reloaded.isLoading && reloaded.url == titled("page1") && reloaded.title == "page1 navigate" }
        assertEquals(onMain { browser.liveTabLimit }, onMain { browser.liveTabCount })
        assertFalse(onMain { browser.isLive(opened[2]) })
    }

    @Test
    fun aTabTheTabListReadsIsNotShownMoreRecentlyForIt() {
        val browser = newBrowser(liveTabLimit = 3)
        val personal = active(browser).profile.id
        val opened = (1..3).map { show(browser, runBlocking { tabs.open(firstWindow(personal)) }); active(browser).selected }
        // The first Tab again: the second is now the least recently shown.
        runBlocking { tabs.select(opened[0].id, WindowSlot.First) }
        show(browser, opened[0].id)
        // A list of Tabs, as the Sidebar shows, reads each Tab's page in the list's order.
        onMain { opened.forEach { browser.currentUrl(it); browser.tabFor(it) } }
        show(browser, runBlocking { tabs.open(firstWindow(personal)) })
        assertFalse(onMain { browser.isLive(opened[1].id) })
        assertTrue(onMain { browser.isLive(opened[0].id) })
        assertTrue(onMain { browser.isLive(opened[2].id) })
    }

    /** A site's ask for a client certificate, as the engine sends it. */
    private class CertificateAsk(host: String) :
        org.mozilla.geckoview.GeckoSession.PromptDelegate.CertificateRequest("certificate-ask", object : Observer {}, host, null)

    /**
     * The engine takes any answer to a site's ask for a client certificate as the site's until the
     * app ends, so an ask over another question, or in a Tab past the limit, waits for the person
     * (SPEC, "Client certificates").
     */
    @Test
    fun aClientCertificateAskWaitsBehindAnotherQuestionAndKeepsItsTabLive() =
        TestServer(mapOf("/alert" to "<title>alerting</title><script>setTimeout(() => alert('hello'), 0)</script>")).use { server ->
            val browser = newBrowser(liveTabLimit = 2)
            val personal = active(browser).profile.id
            val first = active(browser).selected.id
            val tab = show(browser, first)
            loadUntil(tab, server.url("/alert")) { it == "alerting" }
            await("the page's alert") { tab.prompt != null }

            val answered = java.util.concurrent.atomic.AtomicInteger()
            fun ask(host: String) = onMain {
                tab.session.promptDelegate!!.onRequestCertificate(tab.session, CertificateAsk(host))!!.accept { answered.incrementAndGet() }
            }
            ask("corp.example")
            ask("api.corp.example")
            ask("corp.example")
            ask("files.corp.example")
            Thread.sleep(500)
            assertEquals(0, answered.get())
            assertTrue(onMain { tab.otherAsk })
            assertEquals("corp.example", onMain { tab.clientCertificate?.host })

            // Other Tabs push it past the limit, and memory runs short: it stays live.
            repeat(3) { show(browser, runBlocking { tabs.open(firstWindow(personal)) }) }
            onMain { browser.memoryWarning(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) }
            assertTrue(onMain { browser.isLive(first) })
            assertEquals(0, answered.get())

            // The person picks one: both asks of that site get it, then the next site's ask comes.
            onMain { tab.clientCertificate!!.choose("test-alias"); tab.closeClientCertificate() }
            await("both asks of corp.example answered") { answered.get() == 2 }
            assertEquals("api.corp.example", onMain { tab.clientCertificate?.host })

            // The person refuses: the asks still waiting are refused with it, so no chooser follows.
            onMain { tab.clientCertificate!!.choose(null); tab.closeClientCertificate() }
            await("every ask answered") { answered.get() == 4 }
            assertNull(onMain { tab.clientCertificate })
            onMain { ClientCertificates.forget(tab.profile.name) }
        }

    /**
     * A page asked for as an unloaded Tab's kept page comes back is the page it shows: the kept
     * page, which arrives a moment later, doesn't replace it (SPEC, "Tabs"). On Android 12 the
     * engine dropped such a load now and then, so each round asks again, a little later.
     */
    @Test
    fun aPageAskedForAsAnUnloadedTabComesBackIsTheOneItShows() =
        TestServer((1..ROUNDS).flatMap { round -> listOf("a", "b", "c").map { "/$it$round" to "<title>$it</title>" } }.toMap()).use { server ->
            val browser = newBrowser(liveTabLimit = 2)
            val personal = active(browser).profile.id
            val first = runBlocking { tabs.open(firstWindow(personal)) }
            val lost = mutableListOf<String>()
            for (round in 1..ROUNDS) {
                val tab = show(browser, first)
                loadUntil(tab, server.url("/a$round")) { it == "a" }
                loadUntil(tab, server.url("/b$round")) { it == "b" }
                await("the pages kept") { tab.sessionState != null }
                repeat(2) { show(browser, runBlocking { tabs.open(firstWindow(personal)) }) }
                assertFalse(onMain { browser.isLive(first) })
                runBlocking { tabs.select(first, WindowSlot.First) }
                await("tab $first selected") { browser.active.value?.selected?.id == first }
                val asked = server.url("/c$round")
                val back = onMain {
                    val back = browser.tabFor(browser.active.value!!.tabs.single { it.id == first })
                    // Asked for 0 to 40 ms after the Tab comes back: on Android 12 at 20 ms, the
                    // kept page, which had not arrived yet, took its place.
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ back.load(asked) }, (round - 1) * 10L)
                    back
                }
                runCatching { await("the page asked for", 10_000) { !back.isLoading && back.title == "c" } }
                Thread.sleep(1_000)
                val at = runInPage(back, "location.href")
                if (at != "\"$asked\"") lost += "round $round: the Tab shows $at"
            }
            assertEquals(emptyList<String>(), lost)
        }

    @Test
    fun aDeviceWithLessMemoryKeepsFewerTabsLive() {
        val browser = newBrowser(liveTabLimit = 2)
        val personal = active(browser).profile.id
        val opened = (1..3).map { show(browser, runBlocking { tabs.open(firstWindow(personal)) }); active(browser).selected.id }
        assertEquals(2, onMain { browser.liveTabCount })
        assertFalse(onMain { browser.isLive(opened[0]) })
    }

    /**
     * The engine empties the private stores once no private session is open. A Private Tab that
     * the limit and a memory warning unload keeps its sign-ins until the last Private Tab closes
     * (SPEC, "Private Tabs").
     */
    @Test
    fun aPrivateTabKeepsItsCookiesWhileOtherTabsPushItPastTheLimit() =
        TestServer(mapOf("/set" to "set-cookie:jrny_private=a", "/echo" to "echo-cookies")).use { server ->
            val browser = newBrowser(liveTabLimit = 2)
            val personal = active(browser).profile.id
            val (privateId, private) = openPrivate(browser)
            loadUntil(private, server.url("/set")) { it == "cookie set" }
            val profile = active(browser).profile
            repeat(3) {
                val id = runBlocking { tabs.open(firstWindow(personal)) }
                onMain { browser.selectTab(profile, id) }
                show(browser, id)
            }
            onMain { browser.memoryWarning(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) }
            assertFalse(onMain { browser.isLive(privateId) })

            // A new Private Tab, still without a page, doesn't hold the store yet.
            onMain { browser.openPrivateTab(profile) }
            await("new private tab selected") { browser.active.value?.selected?.let { it.isPrivate && it.id != privateId } == true }
            val second = show(browser, active(browser).selected.id)
            loadUntil(second, server.url("/echo")) { it.startsWith("cookies:") }
            assertEquals("cookies: jrny_private=a", onMain { second.title.trim() })
        }

    /**
     * A closed lock unloads the Private Tabs behind it, so that no extension lists them, and they
     * stay signed in for the unlock: the engine empties the private stores once no private session
     * is open, so one without a page holds the store (SPEC, "Locks").
     */
    @Test
    fun privateTabsUnloadedByTheLockKeepTheirCookies() =
        TestServer(mapOf("/set" to "set-cookie:jrny_private=c", "/echo" to "echo-cookies")).use { server ->
            val browser = newBrowser()
            val normal = active(browser).selected.id
            show(browser, normal)
            val (privateId, private) = openPrivate(browser)
            loadUntil(private, server.url("/set")) { it == "cookie set" }
            val profile = active(browser).profile
            onMain { browser.setLockPrivateTabs(true) }
            onMain { browser.leavePrivateTabs(profile) }
            show(browser, normal)

            onMain { browser.lockAll() }
            assertFalse(onMain { browser.isLive(privateId) })
            // Long enough for the engine to empty a private store that nothing holds.
            Thread.sleep(2_000)

            onMain { browser.unlock(setOf(Lock.PrivateTabs)) }
            onMain { browser.selectTab(profile, privateId) }
            val back = show(browser, privateId)
            loadUntil(back, server.url("/echo")) { it.startsWith("cookies:") }
            assertEquals("cookies: jrny_private=c", onMain { back.title.trim() })
        }

    /**
     * Android can end the engine's page process to free memory, as on a phone with 2 GB. A normal
     * Tab and a Private Tab keep their sign-ins: cookies live in the app's own process (SPEC, "Tabs").
     */
    @Test
    fun signInsOutliveThePageProcessThatAndroidEnds() =
        TestServer(mapOf("/set-normal" to "set-cookie:jrny_normal=d", "/set-private" to "set-cookie:jrny_private=d", "/echo" to "echo-cookies")).use { server ->
            val browser = newBrowser()
            val normalId = active(browser).selected.id
            val normal = show(browser, normalId)
            loadUntil(normal, server.url("/set-normal")) { it == "cookie set" }
            val (_, private) = openPrivate(browser)
            loadUntil(private, server.url("/set-private")) { it == "cookie set" }
            for ((tab, cookie) in listOf(private to "jrny_private=d", normal to "jrny_normal=d")) {
                if (tab === normal) {
                    val profile = active(browser).profile
                    onMain { browser.leavePrivateTabs(profile) }
                    show(browser, normalId)
                }
                val ended = onMain { tab.session }
                // Without a crash report the engine takes this for Android ending the process (TabTest).
                onMain { ended.load(org.mozilla.geckoview.GeckoSession.Loader().uri("about:crashcontent").flags(org.mozilla.geckoview.GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE)) }
                await("a new session", 15_000) { tab.session !== ended }
                loadUntil(tab, server.url("/echo")) { it.startsWith("cookies:") }
                assertEquals("cookies: $cookie", onMain { tab.title.trim() })
            }
        }

    /** A Profile's Private Tabs share one store (SPEC, "Private Tabs"). */
    @Test
    fun aProfilesPrivateTabsShareTheirCookies() =
        TestServer(mapOf("/set" to "set-cookie:jrny_private=b", "/echo" to "echo-cookies")).use { server ->
            val browser = newBrowser()
            val (firstId, first) = openPrivate(browser)
            loadUntil(first, server.url("/set")) { it == "cookie set" }
            val profile = active(browser).profile
            onMain { browser.openPrivateTab(profile) }
            await("second private tab selected") { browser.active.value?.selected?.let { it.isPrivate && it.id != firstId } == true }
            val second = show(browser, active(browser).selected.id)
            loadUntil(second, server.url("/echo")) { it.startsWith("cookies:") }
            assertEquals("cookies: jrny_private=b", onMain { second.title.trim() })
        }

    @Test
    fun androidsMemoryWarningsUnloadTheTabsNotOnScreenAndTheyComeBackWithTheirPages() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        val first = runBlocking { tabs.open(firstWindow(personal)) }
        val firstTab = show(browser, first)
        load(firstTab, titled("one"), "one navigate")
        load(firstTab, titled("two"), "two navigate")
        await("both pages described") { firstTab.sessionState?.size == 2 }
        val opened = listOf(first) + (2..4).map { n ->
            val id = runBlocking { tabs.open(firstWindow(personal)) }
            load(show(browser, id), titled("page$n"), "page$n navigate")
            id
        }
        assertEquals(4, onMain { browser.liveTabCount })

        // Memory runs low: half of the 5 stay, the least recently shown go.
        onMain { browser.memoryWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) }
        assertEquals(3, onMain { browser.liveTabCount })
        assertFalse(onMain { browser.isLive(first) })
        // The app went to the background: only the Tab on screen stays.
        onMain { browser.memoryWarning(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) }
        assertEquals(listOf(false, false, false, true), opened.map { onMain { browser.isLive(it) } })

        runBlocking { tabs.select(first, WindowSlot.First) }
        val back = show(browser, first)
        await("page two back") { !back.isLoading && back.url == titled("two") && back.title.startsWith("two") }
        await("Back works") { back.canGoBack }
    }

    @Test
    fun aTabPlayingSoundStaysWhenOtherTabsOpenAndThroughAMemoryWarning() = TestServer(mapOf("/page" to app.jrny.browser.media.tonePage("<audio id=a loop autoplay></audio>", onTap = "a.play()"))).use { server ->
        val browser = newBrowser()
        val profile = active(browser).profile
        val site = app.jrny.browser.site.SiteOrigin.of(server.url("/"))!!
        onMain { browser.setSiteSetting(profile, site, app.jrny.browser.site.SiteSetting.Autoplay, true) }
        await("autoplay allowed") { runBlocking { repositories.siteSettings.sitesOn(app.jrny.browser.site.SiteSetting.Autoplay).first() }[profile.id].orEmpty().contains(site) }
        val song = active(browser).selected.id
        val playing = show(browser, song)
        onMain { playing.load(server.url("/page")) }
        await("playing") { playing.media?.playing == true }
        // More Tabs shown than the limit keeps live: the one playing is never the one to go.
        val others = (0..onMain { browser.liveTabLimit }).map { runBlocking { tabs.open(firstWindow(profile.id)) }.also { show(browser, it) } }
        assertTrue(onMain { browser.isLive(song) })
        assertTrue(onMain { playing.media?.playing == true })
        assertFalse(onMain { browser.isLive(others.first()) })
        val other = others.last()

        onMain { browser.memoryWarning(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
        assertTrue(onMain { browser.isLive(song) })
        assertTrue(onMain { browser.isLive(other) })
    }

    @Test
    fun anUnloadedTabKeepsItsBackPagesUntilTheAppEnds() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        val first = runBlocking { tabs.open(firstWindow(personal)) }
        val tab = show(browser, first)
        load(tab, titled("one"), "one navigate")
        load(tab, titled("two"), "two navigate")
        awaitSaved(browser, first, titled("two"), "two navigate")
        // The engine describes the Tab's pages a moment after they load.
        await("both pages described") { tab.sessionState?.size == 2 }
        // Five other Tabs shown: the first one unloads.
        repeat(onMain { browser.liveTabLimit }) { show(browser, runBlocking { tabs.open(firstWindow(personal)) }) }
        assertFalse(onMain { browser.isLive(first) })

        runBlocking { tabs.select(first, WindowSlot.First) }
        val back = show(browser, first)
        await("page two back") { !back.isLoading && back.url == titled("two") && back.title.startsWith("two") }
        await("Back works") { back.canGoBack }
        onMain { back.goBack() }
        await("page one") { !back.isLoading && back.url == titled("one") && back.title.startsWith("one") }

        // A new run of the app has only the saved address: page content never reaches the disk.
        val restarted = newBrowser()
        repeat(onMain { restarted.liveTabLimit }) { show(restarted, runBlocking { tabs.open(firstWindow(personal)) }) }
        runBlocking { tabs.select(first, WindowSlot.First) }
        val fresh = show(restarted, first)
        await("restored") { !fresh.isLoading && fresh.url == titled("one") }
        assertFalse(onMain { fresh.canGoBack })
    }

    @Test
    fun aTabKeepsItsBackPagesAfterAKillButNotWhatWasTypedInThem() = TestServer(
        mapOf(
            "/one" to "<title>one</title><p>one",
            "/two" to "<title>two</title><input id=q>",
        ),
    ).use { server ->
        val browser = newBrowser()
        val personal = active(browser).profile
        val first = runBlocking { tabs.open(firstWindow(personal.id)) }
        val tab = show(browser, first)
        load(tab, server.url("/one"), "one")
        load(tab, server.url("/two"), "two")
        runInPage(tab, "document.getElementById('q').value = 'typed-secret-42'; document.getElementById('q').dispatchEvent(new Event('input', {bubbles: true})); true")
        // The engine's own state holds what was typed: only Okapi's trimming keeps it off the disk.
        await("the engine holds what was typed") { tab.sessionState.toString().contains("typed-secret-42") }
        awaitTrue("both pages kept") { runBlocking { repositories.tabPages.pages(first.value) }?.contains(server.url("/one")) == true }
        // The person leaves the app; Android then kills it.
        onMain { browser.flush() }
        Thread.sleep(1_500)
        val kept = runBlocking { repositories.tabPages.pages(first.value) }!!
        assertFalse(kept, kept.contains("typed-secret-42"))
        assertFalse(kept, kept.contains("formdata"))

        val restarted = newBrowser()
        repeat(onMain { restarted.liveTabLimit }) { show(restarted, runBlocking { tabs.open(firstWindow(personal.id)) }) }
        runBlocking { tabs.select(first, WindowSlot.First) }
        val fresh = show(restarted, first)
        await("restored") { !fresh.isLoading && fresh.url == server.url("/two") }
        await("Back works after the kill") { fresh.canGoBack }
        onMain { fresh.goBack() }
        await("page one") { !fresh.isLoading && fresh.url == server.url("/one") && fresh.title == "one" }
        onMain { fresh.goForward() }
        await("page two again") { !fresh.isLoading && fresh.url == server.url("/two") }
        // The engine's JSON writes each "/" in an address as "\/".
        fun stateHas(path: String) = fresh.sessionState.toString().replace("\\/", "/").contains(server.url(path))
        await("the engine describes both") { stateHas("/one") && stateHas("/two") }

        // Clearing the history takes them, from the disk and from the open Tab. The Tab forgets
        // its own description of them at once: the engine sends the next one on a timer of up
        // to 10 seconds, and leaving the app or unloading the Tab before must not keep the old.
        val stateKeptThePurge = onMain { stateHas("/one").also { fresh.purgeHistory() } && stateHas("/one") }
        assertFalse(stateKeptThePurge)
        onMain { restarted.clearHistory(personal) }
        await("Back gone") { !fresh.canGoBack }
        onMain { restarted.flush() }
        // The page on screen stays.
        assertEquals(server.url("/two"), onMain { fresh.url })
        awaitTrue("pages forgotten") { runBlocking { repositories.tabPages.pages(first.value) }?.contains(server.url("/one")) != true }
        Thread.sleep(1_500)
        val afterClear = runBlocking { repositories.tabPages.pages(first.value) }
        assertFalse(afterClear.orEmpty(), afterClear.orEmpty().contains(server.url("/one")))
        // Closing the Tab takes its row with it.
        onMain { restarted.closeTab(first) }
        await("tab closed") { restarted.active.value?.tabs?.none { it.id == first } == true }
        Thread.sleep(1_500)
        assertNull(runBlocking { repositories.tabPages.pages(first.value) })
    }

    @Test
    fun aPrivateTabKeepsNoBackPagesOnDisk() = TestServer(mapOf("/one" to "<title>one</title>", "/two" to "<title>two</title>")).use { server ->
        val browser = newBrowser()
        val (id, tab) = openPrivate(browser)
        load(tab, server.url("/one"), "one")
        load(tab, server.url("/two"), "two")
        await("both pages described") { tab.sessionState?.size == 2 }
        onMain { browser.flush() }
        Thread.sleep(1_500)
        assertNull(runBlocking { repositories.tabPages.pages(id.value) })
        assertEquals(0, runBlocking { database.query("SELECT COUNT(*) FROM tab_pages", null).use { it.moveToFirst(); it.getInt(0) } })
    }

    @Test
    fun aFormThatPostsToItsOwnAddressKeepsOneRowWithTheLatestTitle() {
        // A sign-in page whose form posts back to its own address, as many sites' /login does.
        val form = "<title>Sign in</title><form method=post action=/login><input name=user value=okapi></form><script>setTimeout(() => document.forms[0].submit(), 300)</script>"
        TestServer(mapOf("/login" to form, "POST /login" to "<title>Signed in</title><p>Welcome")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            onMain { tab.load(server.url("/login")) }
            await("posted") { server.bodies.any { it.second == "POST" } }
            await("signed in") { !tab.isLoading && tab.title == "Signed in" }
            Thread.sleep(1_500)
            val rows = onMain { browser.visits.value.map { it.url to it.title } }
            // The engine reports no visit for a page a POST answered, so the address keeps one row,
            // and its title is the latest the page at that address showed.
            assertEquals(listOf(server.url("/login") to "Signed in"), rows)
        }
    }

    @Test
    fun anIncomingLinkThroughARedirectLeavesOnlyThePageItLeadsToInTheHistory() {
        // As a newsletter's click tracking or t.co sends the person on to the article.
        TestServer(mapOf("/click" to "redirect:/hop", "/hop" to "<script>location.replace('/article')</script>", "/article" to "<title>The article</title>")).use { server ->
            val browser = newBrowser()
            show(browser, active(browser).selected.id)
            onMain { browser.openIncomingLink(server.url("/click")) }
            await("link opened") { browser.incomingLinkTab != null }
            val tab = show(browser, onMain { browser.incomingLinkTab!! })
            await("article loaded") { !tab.isLoading && tab.title == "The article" }
            await("article in the history, titled") { browser.visits.value.map { it.url to it.title } == listOf(server.url("/article") to "The article") }
            Thread.sleep(1_000)
            assertEquals(listOf(server.url("/article")), onMain { browser.visits.value.map { it.url } })
        }
    }

    @Test
    fun theLimitCountsTabsInEveryProfile() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        val ids = mutableListOf<TabId>()
        repeat(3) {
            val id = runBlocking { tabs.open(firstWindow(personal)) }
            show(browser, id)
            ids += id
        }
        val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build) }
        repeat(3) {
            val id = runBlocking { tabs.open(firstWindow(work.id)) }
            await("work active") { browser.active.value?.profile?.id == work.id }
            show(browser, id)
            ids += id
        }
        assertEquals(onMain { browser.liveTabLimit }, onMain { browser.liveTabCount })
        assertFalse(onMain { browser.isLive(ids.first()) })
    }

    @Test
    fun tabsComeBackWithTheirAddressesAndSelectionAfterAKill() {
        val first = newBrowser()
        val personal = active(first).profile.id
        val a = runBlocking { tabs.open(firstWindow(personal)) }
        load(show(first, a), titled("a"), "a navigate")
        val b = runBlocking { tabs.open(firstWindow(personal)) }
        load(show(first, b), titled("b"), "b navigate")
        awaitSaved(first, b, titled("b"), "b navigate")
        runBlocking { tabs.select(a, WindowSlot.First) }
        await("a selected") { first.active.value?.selected?.id == a }

        // A fresh BrowserState on the same database is what the app starts with after a kill.
        val second = newBrowser()
        await("tabs restored") { second.active.value?.tabs?.map(SavedTab::id)?.containsAll(listOf(a, b)) == true }
        assertEquals(a, active(second).selected.id)
        val restored = show(second, a)
        val firstSelected = active(first).selected
        assertNotSame(onMain { first.tabFor(firstSelected) }, restored)
        await("a reloaded") { !restored.isLoading && restored.url == titled("a") && restored.title == "a navigate" }
    }

    @Test
    fun aRestoredTabKeepsItsSavedTitleWhenThePageDoesNotLoad() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        // Nothing listens on this port, so the page fails to load and reports no title.
        val unreachable = "http://127.0.0.1:9/"
        val id = runBlocking { tabs.open(firstWindow(personal), unreachable) }
        runBlocking { tabs.savePage(id, unreachable, "Saved title") }
        // The Tab must be created from the row that already has the title.
        awaitSaved(browser, id, unreachable, "Saved title")

        // WebView reports the failure, then its error page's own title. Neither may replace the
        // saved title, on the Tab or in its saved row.
        val tab = show(browser, id)
        assertEquals("Saved title", onMain { tab.title })
        await("load failed") { !tab.isLoading }
        Thread.sleep(500)
        assertEquals("Saved title", onMain { tab.title })
        assertEquals("Saved title", runBlocking { tabs.tabs(firstWindow(personal)).first() }.single { it.id == id }.title)
    }

    @Test
    fun anIncomingLinkOpensInTheActiveProfileAndOffersAMoveUntilAnotherTabShows() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        val before = runBlocking { tabs.open(firstWindow(personal)) }
        show(browser, before)

        onMain { browser.openIncomingLink(titled("link")) }
        await("link opened") { browser.incomingLinkTab != null }
        val link = onMain { browser.incomingLinkTab!! }
        await("link selected") { browser.active.value?.selected?.id == link }
        assertEquals(personal, active(browser).profile.id)
        assertEquals(titled("link"), active(browser).selected.url)

        // The Tab shown before can still report itself shown after the link arrived, as it does
        // when the link starts the app. That must not end the offer.
        onMain { browser.shown(before) }
        assertEquals(link, onMain { browser.incomingLinkTab })
        show(browser, link)
        assertEquals(link, onMain { browser.incomingLinkTab })

        // Going on to another Tab does.
        runBlocking { tabs.select(before, WindowSlot.First) }
        show(browser, before)
        assertEquals(null, onMain { browser.incomingLinkTab })
    }

    @Test
    fun anIncomingLinkLoadsWithoutItsTrackingParameters() {
        TestServer(mapOf("/post?id=7" to "<title>post</title>")).use { server ->
            val browser = newBrowser()
            // As a messenger hands over a link a friend shared from Facebook.
            onMain { browser.openIncomingLink(server.url("/post?fbclid=IwAR0abc&id=7&gclid=x#top")) }
            await("link opened") { browser.incomingLinkTab != null }
            assertEquals(server.url("/post?id=7#top"), active(browser).selected.url)
            show(browser, active(browser).selected.id)
            await("page asked for") { server.requests.any { it.first.startsWith("/post") } }
            assertEquals(listOf("/post?id=7"), server.requests.map { it.first }.filter { it.startsWith("/post") })
        }
    }

    @Test
    fun aSiteRuleSendsAnIncomingLinkToItsProfileWhichBecomesTheActiveProfile() {
        TestServer(mapOf("/work/board" to "<title>board</title>", "/news" to "<title>news</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val site = SitePattern.forSiteOf(server.url("/"))!!.text
            onMain { browser.saveSiteRule(null, SitePattern.parse("$site/work")!!, work) }
            await("rule saved") { browser.siteRules.value.size == 1 }
            // A Private Tab is what the person left the app from, in the Profile the rule names.
            onMain { browser.openPrivateTab(work) }

            // No rule covers this one: it opens in the Active Profile.
            onMain { browser.openIncomingLink(server.url("/news")) }
            await("news opened") { browser.active.value?.selected?.url == server.url("/news") }
            // The page it leads to is the visit, once it loads.
            show(browser, active(browser).selected.id)
            assertEquals(personal.id, active(browser).profile.id)
            assertEquals(null, (onMain { browser.linkOffer } as LinkOffer.Opened).rule)

            // The rule covers this one: it opens in Work, which becomes the Active Profile, in a
            // saved Tab and not the Private Tab.
            onMain { browser.openIncomingLink(server.url("/work/board?card=7")) }
            await("board opened in Work") {
                browser.active.value?.let { it.profile.id == work.id && it.selected.url == server.url("/work/board?card=7") } == true
            }
            assertFalse(active(browser).selected.isPrivate)
            val offer = onMain { browser.linkOffer } as LinkOffer.Opened
            assertEquals(active(browser).selected.id, offer.tab)
            assertEquals("$site/work", offer.rule?.pattern?.text)
            show(browser, offer.tab)
            // The visit is in Work's history, and Personal has only its own link.
            await("visit recorded") { browser.visits.value.any { it.url == server.url("/work/board?card=7") } }
            // The news page counts as seen a moment after it loads, which may be after Work opened.
            await("news visit recorded") { runBlocking { repositories.history.visits(personal.id).first() }.isNotEmpty() }
            assertEquals(listOf(server.url("/news")), runBlocking { repositories.history.visits(personal.id).first() }.map { it.url })
        }
    }

    @Test
    fun anAddressTypedForASiteARuleSendsElsewhereOffersAMoveButStays() {
        TestServer(mapOf("/work/board" to "<title>board</title>", "/news" to "<title>news</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val site = SitePattern.forSiteOf(server.url("/"))!!.text
            onMain { browser.saveSiteRule(null, SitePattern.parse("$site/work")!!, work) }
            await("rule saved") { browser.siteRules.value.size == 1 }
            // An empty Personal gets a blank Tab of its own first; the opened Tab is the one after it.
            val first = active(browser).selected.id
            onMain { browser.openTab(personal) }
            await("a new Tab in Personal") { browser.active.value?.let { it.profile.id == personal.id && it.selected.id != first && it.selected.url == null } == true }
            val typedIn = active(browser).selected
            show(browser, typedIn.id)

            // No rule covers it: nothing is said.
            onMain { browser.addressLoaded(typedIn, server.url("/news")) }
            Thread.sleep(500)
            assertEquals(null, onMain { browser.linkOffer })

            // The rule sends it to Work: the window says so and offers a Move, and the Tab stays.
            onMain { browser.addressLoaded(typedIn, server.url("/work/board")) }
            await("move offered") { browser.linkOffer is LinkOffer.Covered }
            val covered = onMain { browser.linkOffer } as LinkOffer.Covered
            assertEquals(typedIn.id to work.id, covered.tab to covered.profile.id)
            assertEquals(personal.id, active(browser).profile.id)
            assertTrue(active(browser).tabs.any { it.id == typedIn.id })
            onMain { browser.dismissIncomingLink() }

            // A Private Tab's address is never judged.
            onMain { browser.openPrivateTab(personal) }
            await("a Private Tab") { browser.active.value?.selected?.isPrivate == true }
            val private = active(browser).selected
            onMain { browser.addressLoaded(private, server.url("/work/board")) }
            Thread.sleep(500)
            assertEquals(null, onMain { browser.linkOffer })
        }
    }

    @Test
    fun aWrappedIncomingLinkOpensWhereTheAddressItCarriesWouldAndAMoveOffersThatSite() {
        val board = "/wrap?to=" + java.net.URLEncoder.encode("http://127.0.0.1:1/work/board", "UTF-8")
        val elsewhere = "/wrap?to=" + java.net.URLEncoder.encode("https://elsewhere.example/page", "UTF-8")
        TestServer(mapOf(board to "<title>wrapped board</title>", elsewhere to "<title>wrapped elsewhere</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val site = SitePattern.forSiteOf(server.url("/"))!!.text
            // The test server's /wrap is a wrapper, like Safe Links: its link says where it goes in "to".
            onMain {
                browser.saveLinkWrapper(null, LinkWrapper.parse("$site/wrap", "to")!!)
                browser.saveSiteRule(null, SitePattern.parse("127.0.0.1/work")!!, work)
            }
            await("rule saved") { browser.siteRules.value.size == 1 }

            // The wrapper's own address has no rule; the one it carries does. The Tab still loads
            // the wrapper's address, as it would pass the person on.
            onMain { browser.openIncomingLink(server.url(board)) }
            await("board opened in Work") { browser.active.value?.let { it.profile.id == work.id && it.selected.url == server.url(board) } == true }
            assertEquals("127.0.0.1/work", (onMain { browser.linkOffer } as LinkOffer.Opened).rule?.pattern?.text)

            // Moved while still on the wrapper, the link offers a rule for the site it carries, not the wrapper's.
            runBlocking { profiles.activate(personal.id) }
            await("personal active") { browser.active.value?.profile?.id == personal.id }
            onMain { browser.openIncomingLink(server.url(elsewhere)) }
            await("elsewhere opened") { browser.incomingLinkTab != null && browser.active.value?.selected?.url == server.url(elsewhere) }
            show(browser, onMain { browser.incomingLinkTab!! })
            val moving = active(browser).selected
            onMain { browser.moveTab(moving, work) }
            await("rule offered") { browser.linkOffer is LinkOffer.Always }
            assertEquals("elsewhere.example", (onMain { browser.linkOffer } as LinkOffer.Always).pattern.text)
        }
    }

    @Test
    fun aMovedWrappedLinkThatOnlyTheWrappersRuleSentOffersANewRuleForTheSiteItCarries() {
        val wrapped = "/wrap?to=" + java.net.URLEncoder.encode("https://elsewhere.example/page", "UTF-8")
        TestServer(mapOf(wrapped to "<title>wrapped elsewhere</title>")).use { server ->
            val (personal, work) = personalAndWork()
            runBlocking { profiles.activate(work.id) }
            val browser = newBrowser()
            await("work active") { browser.active.value?.profile?.id == work.id }
            val site = SitePattern.forSiteOf(server.url("/"))!!.text
            onMain {
                browser.saveLinkWrapper(null, LinkWrapper.parse("$site/wrap", "to")!!)
                browser.saveSiteRule(null, SitePattern.parse(site)!!, personal)
            }
            await("rule saved") { browser.siteRules.value.size == 1 }
            val wrapperRule = onMain { browser.siteRules.value.single() }

            // No rule covers the carried address, so the wrapper's site decides.
            onMain { browser.openIncomingLink(server.url(wrapped)) }
            await("opened in Personal") { browser.incomingLinkTab != null && browser.active.value?.profile?.id == personal.id }
            show(browser, onMain { browser.incomingLinkTab!! })
            val moving = active(browser).selected
            onMain { browser.moveTab(moving, work) }

            // "Always" is about the carried site. Changing the wrapper's rule would send every
            // link through that wrapper to Work.
            await("rule offered") { browser.linkOffer is LinkOffer.Always }
            val offer = onMain { browser.linkOffer } as LinkOffer.Always
            assertEquals("elsewhere.example" to null, offer.pattern.text to offer.rule)
            onMain { browser.acceptRuleOffer() }
            await("rule saved") { browser.linkOffer is LinkOffer.RuleSaved }
            // The list comes from the database, which tells of the new rule a moment after the save.
            val expected = setOf(wrapperRule.pattern.text to personal.id, "elsewhere.example" to work.id)
            fun rules() = browser.siteRules.value.map { it.pattern.text to it.profileId }.toSet()
            try {
                await("both rules listed") { rules() == expected }
            } catch (e: AssertionError) {
                throw AssertionError("rules: " + onMain { rules() }, e)
            }
        }
    }

    @Test
    fun movingAnIncomingLinkOffersARuleForItsSiteAndTakingItSendsTheNextLinkThere() {
        TestServer(mapOf("/a" to "<title>a</title>", "/b" to "<title>b</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val site = SitePattern.forSiteOf(server.url("/"))!!

            onMain { browser.openIncomingLink(server.url("/a")) }
            await("link opened") { browser.incomingLinkTab != null }
            val link = onMain { browser.incomingLinkTab!! }
            show(browser, link)
            val moving1 = active(browser).selected
            onMain { browser.moveTab(moving1, work) }

            await("rule offered") { browser.linkOffer is LinkOffer.Always }
            val offer = onMain { browser.linkOffer } as LinkOffer.Always
            assertEquals(site to work.id, offer.pattern to offer.profile.id)
            await("moved Tab selected") { browser.active.value?.selected?.id == offer.tab }
            assertEquals(work.id, active(browser).profile.id)
            show(browser, offer.tab)
            // Nothing is saved before the person agrees.
            assertEquals(emptyList<SiteRule>(), onMain { browser.siteRules.value })

            onMain { browser.acceptRuleOffer() }
            await("rule saved") { browser.linkOffer is LinkOffer.RuleSaved }
            await("rule listed") { browser.siteRules.value.map { it.pattern to it.profileId } == listOf(site to work.id) }

            // From Personal, the next link to that site opens in Work, and moving isn't offered a rule again.
            runBlocking { profiles.activate(personal.id) }
            await("personal active") { browser.active.value?.profile?.id == personal.id }
            show(browser, active(browser).selected.id)
            assertEquals(null, onMain { browser.linkOffer })
            onMain { browser.openIncomingLink(server.url("/b")) }
            await("b opened in Work") { browser.active.value?.let { it.profile.id == work.id && it.selected.url == server.url("/b") } == true }

            // Moved to Personal by hand, against the rule: a rule for Personal is offered, and
            // taking it replaces the one for Work.
            show(browser, active(browser).selected.id)
            val moving2 = active(browser).selected
            onMain { browser.moveTab(moving2, personal) }
            await("rule for Personal offered") { (browser.linkOffer as? LinkOffer.Always)?.profile?.id == personal.id }
            onMain { browser.acceptRuleOffer() }
            await("rule replaced") { browser.siteRules.value.map { it.pattern to it.profileId } == listOf(site to personal.id) }
        }
    }

    @Test
    fun movingALinkThatANarrowRuleSentOffersToChangeThatRule() {
        TestServer(mapOf("/work/board" to "<title>board</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val site = SitePattern.forSiteOf(server.url("/"))!!
            val narrow = SitePattern.parse("${site.text}/work")!!
            onMain { browser.saveSiteRule(null, narrow, work) }
            await("rule saved") { browser.siteRules.value.size == 1 }

            onMain { browser.openIncomingLink(server.url("/work/board")) }
            await("opened in Work") { browser.active.value?.let { it.profile.id == work.id && it.selected.url == server.url("/work/board") } == true }
            show(browser, active(browser).selected.id)
            val moving = active(browser).selected
            onMain { browser.moveTab(moving, personal) }

            // A rule for the whole site would lose to the narrow one. The narrow one is offered.
            await("rule offered") { browser.linkOffer is LinkOffer.Always }
            val offer = onMain { browser.linkOffer } as LinkOffer.Always
            assertEquals(narrow to personal.id, offer.pattern to offer.profile.id)
            onMain { browser.acceptRuleOffer() }
            await("rule changed") { browser.siteRules.value.map { it.pattern to it.profileId } == listOf(narrow to personal.id) }

            // The same link again, from Work: it opens in Personal now.
            runBlocking { profiles.activate(work.id) }
            await("work active") { browser.active.value?.profile?.id == work.id }
            show(browser, active(browser).selected.id)
            onMain { browser.openIncomingLink(server.url("/work/board")) }
            await("opened in Personal") {
                browser.active.value?.let { it.profile.id == personal.id && it.selected.url == server.url("/work/board") } == true
            }
        }
    }

    @Test
    fun takingTheOfferChangesTheDecidingRuleAndKeepsItTheOlderOfTwoEquallyNarrowOnes() {
        TestServer(mapOf("/a" to "<title>a</title>")).use { server ->
            val (personal, work) = personalAndWork()
            runBlocking { profiles.activate(work.id) }
            val browser = newBrowser()
            await("work active") { browser.active.value?.profile?.id == work.id }
            // Two rules that cover the link and name as much of it: the older decides.
            val host = SitePattern.forSiteOf(server.url("/"))!!.text
            val older = SitePattern.parse(host.dropLast(1) + "*")!!
            val younger = SitePattern.parse("*" + host.drop(1))!!
            assertEquals(older.weight, younger.weight)
            onMain { browser.saveSiteRule(null, older, personal) }
            await("first rule saved") { browser.siteRules.value.size == 1 }
            onMain { browser.saveSiteRule(null, younger, personal) }
            await("second rule saved") { browser.siteRules.value.size == 2 }
            val deciding = onMain { browser.siteRules.value.first() }

            onMain { browser.openIncomingLink(server.url("/a")) }
            await("opened in Personal") { browser.active.value?.let { it.profile.id == personal.id && it.selected.url == server.url("/a") } == true }
            show(browser, active(browser).selected.id)
            val moving = active(browser).selected
            onMain { browser.moveTab(moving, work) }
            await("rule offered") { browser.linkOffer is LinkOffer.Always }
            assertEquals(deciding, (onMain { browser.linkOffer } as LinkOffer.Always).rule)
            onMain { browser.acceptRuleOffer() }

            // The same rule, with its place among the rules, now names Work.
            await("rule changed") {
                browser.siteRules.value.map { Triple(it.id, it.pattern, it.profileId) } ==
                    listOf(Triple(deciding.id, older, work.id), Triple(deciding.id + 1, younger, personal.id))
            }
            runBlocking { profiles.activate(personal.id) }
            await("personal active") { browser.active.value?.profile?.id == personal.id }
            show(browser, active(browser).selected.id)
            onMain { browser.openIncomingLink(server.url("/a")) }
            await("opened in Work") { browser.active.value?.let { it.profile.id == work.id && it.selected.url == server.url("/a") } == true }
        }
    }

    @Test
    fun aMoveFromTheMenuOrToTheRulesOwnProfileOffersNoRule() {
        TestServer(mapOf("/a" to "<title>a</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()

            // An ordinary Tab, moved from the page menu.
            val id = runBlocking { tabs.open(firstWindow(personal.id), server.url("/a")) }
            show(browser, id)
            val moving3 = active(browser).selected
            onMain { browser.moveTab(moving3, work) }
            await("moved to Work") { browser.active.value?.profile?.id == work.id }
            Thread.sleep(300)
            assertEquals(null, onMain { browser.linkOffer })

            // An Incoming Link, moved to the Profile that a rule made meanwhile already names.
            runBlocking { profiles.activate(personal.id) }
            await("personal active") { browser.active.value?.profile?.id == personal.id }
            show(browser, active(browser).selected.id)
            onMain { browser.openIncomingLink(server.url("/a")) }
            await("link opened") { browser.incomingLinkTab != null }
            show(browser, onMain { browser.incomingLinkTab!! })
            onMain { browser.saveSiteRule(null, SitePattern.forSiteOf(server.url("/"))!!, work) }
            await("rule saved") { browser.siteRules.value.size == 1 }
            val moving4 = active(browser).selected
            onMain { browser.moveTab(moving4, work) }
            await("moved to Work") { browser.active.value?.profile?.id == work.id }
            Thread.sleep(300)
            assertEquals(null, onMain { browser.linkOffer })
        }
    }

    @Test
    fun aRuleForADeletedProfileIsGoneAndTheLinkOpensInTheActiveProfile() {
        TestServer(mapOf("/a" to "<title>a</title>")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            onMain { browser.saveSiteRule(null, SitePattern.forSiteOf(server.url("/"))!!, work) }
            await("rule saved") { browser.siteRules.value.size == 1 }

            onMain { browser.delete(work) }
            await("personal active") { browser.active.value?.profile?.id == personal.id }
            await("rule gone") { browser.siteRules.value.isEmpty() }

            onMain { browser.openIncomingLink(server.url("/a")) }
            await("opened in Personal") { browser.active.value?.selected?.url == server.url("/a") }
            assertEquals(personal.id, active(browser).profile.id)
            assertEquals(null, (onMain { browser.linkOffer } as LinkOffer.Opened).rule)
        }
    }

    @Test
    fun undoAfterAMoveOfSeveralTabsBringsThemBackWhereTheyWereAndShowsTheSourceProfile() {
        // Web pages: a data: page is never remembered as closed, so a Move of one offers no Undo.
        TestServer(mapOf("/a" to "<title>a</title>", "/b" to "<title>b</title>", "/keep" to "<title>keep</title>")).use { server ->
            val (personalProfile, work) = personalAndWork()
            val personal = personalProfile.id
            val browser = newBrowser()
            val a = runBlocking { tabs.open(firstWindow(personal), server.url("/a")) }
            val b = runBlocking { tabs.open(firstWindow(personal), server.url("/b")) }
            val keep = runBlocking { tabs.open(firstWindow(personal), server.url("/keep")) }
            onMain { browser.selectTab(personalProfile, b) }
            load(show(browser, b), server.url("/b"), "b")
            awaitSaved(browser, b, server.url("/b"), "b")
            val moving = active(browser).tabs.filter { it.id == a || it.id == b }

            onMain { browser.moveTabs(moving, work) }

            await("work active") { browser.active.value?.profile?.id == work.id }
            await("undo offered") { browser.justMoved != null }
            val moved = onMain { browser.justMoved!! }
            assertEquals(2, moved.count)
            assertEquals(work.id, moved.to.id)
            await("both arrived") { browser.active.value!!.tabs.map { it.url }.containsAll(listOf(server.url("/a"), server.url("/b"))) }
            assertEquals(listOf(keep), runBlocking { tabs.tabs(firstWindow(personal)).first() }.map { it.id })

            // Android rebuilds the window: its "Undo" comes back from row ids alone, no address or title.
            val saved = android.os.Bundle().also { onMain { browser.saveUndo(it) } }
            assertTrue(saved.keySet().none { key -> saved.get(key).toString().let { it.contains("127.0.0.1") || it.contains("Work") } })
            onMain { browser.destroy() }
            browsers -= browser
            val rebuilt = newBrowser()
            onMain { rebuilt.restoreUndo(saved) }
            await("undo offered again") { rebuilt.justMoved != null }
            assertEquals(2, onMain { rebuilt.justMoved!!.count })
            assertEquals(work.id, onMain { rebuilt.justMoved!!.to.id })

            onMain { rebuilt.undoMove() }

            await("personal active again") { rebuilt.active.value?.profile?.id == personal }
            await("both back") { rebuilt.active.value!!.tabs.size == 3 }
            assertEquals(listOf(server.url("/a"), server.url("/b"), server.url("/keep")), active(rebuilt).tabs.map { it.url })
            // The one that was on screen shows again, and nothing of the Move is left in Work.
            assertEquals(server.url("/b"), active(rebuilt).selected.url)
            assertTrue(runBlocking { tabs.tabs(firstWindow(work.id)).first() }.none { it.url == server.url("/a") || it.url == server.url("/b") })
            assertEquals(null, onMain { rebuilt.justMoved })
            await("off Recently closed") { rebuilt.recentlyClosed.value?.let { it.first == personal && it.second.isEmpty() } == true }
        }
    }

    @Test
    fun aMovesUndoGetsItsWholeTimeFromWhenTheWindowShowsIt() {
        TestServer(mapOf("/a" to "<title>a</title>")).use { server ->
            val (personalProfile, work) = personalAndWork()
            val browser = newBrowser()
            val a = runBlocking { tabs.open(firstWindow(personalProfile.id), server.url("/a")) }
            onMain { browser.selectTab(personalProfile, a) }
            load(show(browser, a), server.url("/a"), "a")
            awaitSaved(browser, a, server.url("/a"), "a")

            val moving = active(browser).tabs.filter { it.id == a }
            onMain { browser.moveTabs(moving, work) }
            await("undo offered") { browser.justMoved != null }
            // The window into Work takes a while to show the bar.
            Thread.sleep(4_000)
            onMain { browser.undoShown() }
            Thread.sleep(4_000)
            // Eight seconds after the offer, four after it showed: still there for its six.
            assertTrue(onMain { browser.justMoved != null })
            // Showing it again changes nothing, and it ends after its time.
            onMain { browser.undoShown() }
            awaitTrue("undo ended", timeoutMs = 4_000) { onMain { browser.justMoved == null } }
        }
    }

    @Test
    fun aMoveTakesTheLivePagesAddressToTheOtherProfile(): Unit = TestServer(mapOf("/moved" to "<title>moved</title><script>document.title='moved '+performance.getEntriesByType('navigation')[0].type</script>")).use { server ->
        val (personalProfile, work) = personalAndWork()
        val personal = personalProfile.id
        val browser = newBrowser()
        val id = runBlocking { tabs.open(firstWindow(personal)) }
        val tab = show(browser, id)
        // A page that isn't a web page, which Recently closed and so "Undo" don't keep, stays.
        load(tab, titled("not moved"), "not moved navigate")
        awaitSaved(browser, id, titled("not moved"), "not moved navigate")
        val notWeb = active(browser).selected
        onMain { browser.moveTab(notWeb, work) }
        Thread.sleep(400)
        assertEquals(personal, active(browser).profile.id)
        assertTrue(onMain { browser.isLive(id) })

        val page = server.url("/moved")
        load(tab, page, "moved navigate")
        awaitSaved(browser, id, page, "moved navigate")
        val saved = active(browser).selected

        onMain { browser.moveTab(saved, work) }

        await("work active") { browser.active.value?.profile?.id == work.id }
        val arrived = active(browser).selected
        assertEquals(page, arrived.url)
        assertEquals("", arrived.title)
        val shown = show(browser, arrived.id)
        await("reloaded there") { !shown.isLoading && shown.title == "moved navigate" }
        assertNotSame(tab, shown)
        assertFalse(onMain { browser.isLive(id) })
        assertTrue(runBlocking { tabs.tabs(firstWindow(personal)).first() }.none { it.id == id })
    }

    @Test
    fun clearingTheLastHourKeepsOlderVisitsAndTabsClosedBefore() {
        val (personal, work) = personalAndWork()
        val now = System.currentTimeMillis()
        val earlier = now - 2 * 60 * 60 * 1000
        runBlocking {
            listOf(personal, work).forEach { profile ->
                val id = profile.id.value.toLong()
                database.history().record(HistoryEntity(profileId = id, url = "https://old.example/", visitedAt = earlier), HistoryBound(most = HistoryRepository.MAX_VISITS))
                database.history().record(HistoryEntity(profileId = id, url = "https://new.example/", visitedAt = now - 60_000), HistoryBound(most = HistoryRepository.MAX_VISITS))
                tabs.closeRemembering(tabs.open(firstWindow(profile.id)), "https://old-tab.example/", "Old", earlier)
                tabs.closeRemembering(tabs.open(firstWindow(profile.id)), "https://new-tab.example/", "New", now - 60_000)
            }
        }
        val browser = newBrowser()
        fun visited(profile: Profile) = runBlocking { repositories.history.visits(profile.id).first() }.map { it.url }
        fun closed(profile: Profile) = runBlocking { repositories.closedTabs.closed(profile.id).first() }.map { it.url }
        onMain { browser.clearHistory(personal, HistoryRange.LastHour) }
        await("the last hour cleared") { visited(personal) == listOf("https://old.example/") }
        await("its closed Tabs too") { closed(personal) == listOf("https://old-tab.example/") }
        // Only that Profile's.
        assertEquals(listOf("https://new.example/", "https://old.example/"), visited(work))
        assertEquals(2, closed(work).size)

        onMain { browser.clearBrowsingData(work, setOf(BrowsingData.History), HistoryRange.LastHour) }
        await("Clear browsing data clears the last hour") { visited(work) == listOf("https://old.example/") && closed(work) == listOf("https://old-tab.example/") }
        onMain { browser.clearHistory(personal, HistoryRange.Everything) }
        await("everything cleared") { visited(personal).isEmpty() && closed(personal).isEmpty() }
    }

    @Test
    fun closeTabsAfter30DaysClosesEveryProfilesOldTabsOntoItsRecentlyClosedList() {
        val (personal, work) = personalAndWork()
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        fun openTab(profile: Profile, url: String, shownDaysAgo: Long) = runBlocking {
            tabs.open(firstWindow(profile.id), url).also { tabs.markShown(it, now - shownDaysAgo * day) }
        }
        openTab(personal, "https://old.example/", shownDaysAgo = 31)
        openTab(personal, "https://recent.example/", shownDaysAgo = 20)
        openTab(work, "https://work-old.example/", shownDaysAgo = 40)
        // Opened last, so each Profile shows it: a shown Tab never closes, however old.
        openTab(personal, "https://shown.example/", shownDaysAgo = 90)
        openTab(work, "https://work-shown.example/", shownDaysAgo = 90)
        fun urls(profile: Profile) = runBlocking { tabs.tabs(firstWindow(profile.id)).first() }.map { it.url }
        fun closed(profile: Profile) = runBlocking { repositories.closedTabs.closed(profile.id).first() }.map { it.url }
        val browser = newBrowser()
        active(browser)
        val before = urls(personal) to urls(work)

        // Off at first: coming back to the app closes nothing.
        onMain { browser.foreground() }
        Thread.sleep(1_000)
        assertEquals(before, urls(personal) to urls(work))

        // Settings asks first, naming how many would close: one in each Profile.
        assertEquals(2, runBlocking { browser.oldTabCount() })
        // Turned on, it closes the old Tabs of every Profile at once.
        settings.update { it.copy(closeOldTabs = true) }
        await("old Tabs closed") { "https://old.example/" !in urls(personal) && "https://work-old.example/" !in urls(work) }
        assertEquals(before.first - "https://old.example/", urls(personal))
        assertEquals(before.second - "https://work-old.example/", urls(work))
        assertEquals(listOf("https://old.example/"), closed(personal))
        assertEquals(listOf("https://work-old.example/"), closed(work))

        // Run again, as at each start, it closes nothing twice.
        onMain { browser.foreground() }
        Thread.sleep(1_000)
        assertEquals(listOf("https://old.example/"), closed(personal))
    }

    /** A Tab counts as shown until another Tab takes its place, not from when it was first shown. */
    @Test
    fun aTabShownForALongStretchCountsFromWhenItLeftTheScreen() {
        settings.update { it.copy(closeOldTabs = true) }
        val browser = newBrowser()
        val profile = active(browser).profile
        val first = active(browser).selected.id
        val start = System.currentTimeMillis()
        show(browser, first)
        // The person kept this Tab on screen for 40 days: it was first shown then.
        await("first shown") { runBlocking { tabs.tabs(firstWindow(profile.id)).first() }.single { it.id == first }.shownAt >= start }
        runBlocking { tabs.markShown(first, System.currentTimeMillis() - 40L * 24 * 60 * 60 * 1000) }
        val next = runBlocking { tabs.open(firstWindow(profile.id), "https://next.example/") }
        onMain { browser.selectTab(profile, next) }
        show(browser, next)
        onMain { browser.foreground() }
        Thread.sleep(1_000)
        val left = runBlocking { tabs.tabs(firstWindow(profile.id)).first() }.singleOrNull { it.id == first }
        assertTrue("the Tab closed as not shown for 30 days", left != null)
        assertFalse("the Tab counts as Inactive", left!!.isInactive(System.currentTimeMillis()))
    }

    @Test
    fun visitsGoIntoTheHistoryOfTheirOwnProfileButRestoredPagesAndReloadsDoNot() {
        // /hop sends the page on from a script, before it has a title: a redirect's stop on the way.
        val pages = mapOf(
            "/a" to "<title>Page A</title>",
            "/b" to "<title>Page B</title>",
            "/hop" to "<script>location.replace('/b')</script>",
            "/untitled" to "<p>A page that never gives itself a title.</p>",
        )
        TestServer(pages).use { server ->
            val (personalProfile, work) = personalAndWork()
            val personal = personalProfile.id
            val browser = newBrowser()

            val id = runBlocking { tabs.open(firstWindow(personal)) }
            val tab = show(browser, id)
            // A page without a title is still a page the person saw: it stays when the next one loads.
            onMain { tab.load(server.url("/untitled")) }
            await("untitled visited") { browser.visits.value.any { it.url == server.url("/untitled") } }
            await("untitled loaded") { !tab.isLoading && tab.url == server.url("/untitled") }
            load(tab, server.url("/a"), "Page A")
            await("untitled stays") { browser.visits.value.map { it.url } == listOf(server.url("/a"), server.url("/untitled")) }
            onMain { browser.deleteVisits(listOf(browser.visits.value.last())) }
            await("removed for the checks below") { browser.visits.value.size == 1 }
            load(tab, server.url("/hop"), "Page B")
            onMain { tab.reload() }
            await("reloaded") { !tab.isLoading }
            try {
                await("history has both, titled") { browser.visits.value.map { it.title } == listOf("Page B", "Page A") }
            } catch (e: AssertionError) {
                throw AssertionError("history: " + onMain { browser.visits.value.map { it.url.substringAfterLast('/') + "=" + it.title } })
            }
            assertEquals(listOf(server.url("/b"), server.url("/a")), onMain { browser.visits.value.map { it.url } })

            // A fresh BrowserState restores the Tab: the page loads again, and that is no new visit.
            val restarted = newBrowser()
            val restored = show(restarted, id)
            await("restored") { !restored.isLoading && restored.title == "Page B" }
            Thread.sleep(500)
            assertEquals(2, onMain { restarted.visits.value.size })

            // The other Profile has its own history: empty until the page is opened there.
            val saved = active(restarted).selected
            onMain { restarted.openInProfile(saved, work) }
            await("work active") { restarted.active.value?.profile?.id == work.id }
            show(restarted, active(restarted).selected.id)
            await("work history") { restarted.visits.value.map { it.url } == listOf(server.url("/b")) }
            assertEquals(2, runBlocking { repositories.history.visits(personal).first() }.size)
        }
    }

    /**
     * A page opened behind from a link loads only once its Tab is selected, and that first load
     * is a visit, as in Chrome and Firefox: opening the page again that way moves its visit to now.
     */
    @Test
    fun aPageOpenedBehindIsAVisitWhenItsTabFirstShowsIt() {
        TestServer(mapOf("/index" to "<title>Index</title>", "/long" to "<title>Long read</title>")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val first = active(browser).selected
            load(show(browser, first.id), server.url("/index"), "Index")
            await("index visited") { browser.visits.value.map { it.url } == listOf(server.url("/index")) }

            onMain { browser.openInNewTab(first, server.url("/long")) }
            await("opened behind") { browser.active.value?.tabs?.size == 2 }
            val behind = active(browser).tabs.single { it.id != first.id }
            onMain { browser.selectTab(profile, behind.id) }
            val long = show(browser, behind.id)
            await("long loaded") { !long.isLoading && long.title == "Long read" }
            await("long visited") { browser.visits.value.map { it.url } == listOf(server.url("/long"), server.url("/index")) }

            // The index again, from a link opened behind: its visit is now the latest.
            val longTab = active(browser).selected
            onMain { browser.openInNewTab(longTab, server.url("/index")) }
            await("opened behind again") { browser.active.value?.tabs?.size == 3 }
            val again = active(browser).tabs.single { it.id != first.id && it.id != behind.id }
            onMain { browser.selectTab(profile, again.id) }
            show(browser, again.id)
            await("index visited again") { browser.visits.value.firstOrNull()?.url == server.url("/index") }
        }
    }

    @Test
    fun aBookmarkIsToggledInTheActiveProfileOnly() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val shown = active(browser).selected
        onMain { browser.toggleBookmark(shown, "https://example.com/", "Example") }
        await("bookmarked") { browser.bookmarks.value.map { it.url } == listOf("https://example.com/") }
        // The Tab that showed the page is the bookmark's Pinned Tab now.
        await("pinned") { browser.active.value?.selected?.bookmarkId == browser.bookmarks.value.single().id }

        val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build) }
        await("work active") { browser.active.value?.profile?.id == work.id }
        await("work has none") { browser.bookmarks.value.isEmpty() }

        runBlocking { profiles.activate(personal.id) }
        await("personal's bookmark is back") { browser.bookmarks.value.size == 1 }
        onMain { browser.toggleBookmark(shown, "https://example.com/", "Example") }
        await("removed") { browser.bookmarks.value.isEmpty() }
        // Its Tab stays open, as an ordinary Tab.
        await("unpinned") { browser.active.value?.tabs?.single { it.id == shown.id }?.isPinned == false }
    }

    @Test
    fun aPinnedTabIsClosedAndOpenedAgainWhileItsBookmarkStays() {
        TestServer(mapOf("/pin" to "<title>Pinned page</title>", "/other" to "<title>Other page</title>")).use { server ->
            val browser = newBrowser()
            val personal = active(browser).profile
            val id = runBlocking { tabs.open(firstWindow(personal.id)) }
            val tab = show(browser, id)
            load(tab, server.url("/pin"), "Pinned page")

            // Pinned from the page the Tab shows now, which can be newer than its saved row.
            val unsaved = active(browser).tabs.single { it.id == id }.copy(url = null, title = "")
            onMain { browser.pinTab(unsaved) }
            await("pinned") { browser.bookmarks.value.map { it.url to it.title } == listOf(server.url("/pin") to "Pinned page") }
            val bookmark = onMain { browser.bookmarks.value.single() }
            await("the Tab is its Pinned Tab") { browser.active.value?.tabs?.single { it.id == id }?.bookmarkId == bookmark.id }
            await("listed under Pinned") { browser.pinned.value?.second.orEmpty() == listOf(PinnedItem.Page(bookmark)) }

            // Closing the Pinned Tab closes its Tab. The bookmark stays, closed.
            onMain { browser.closeTab(id) }
            await("closed") { browser.active.value?.tabs?.none { it.id == id } == true }
            assertEquals(listOf(bookmark), onMain { browser.bookmarks.value })
            assertTrue(active(browser).tabs.none { it.isPinned })

            // Opening it gives it a new Tab, which loads the bookmark's address.
            onMain { browser.openPinned(personal, bookmark) }
            await("opened again") { browser.active.value?.selected?.bookmarkId == bookmark.id }
            val reopened = active(browser).selected
            assertEquals(server.url("/pin"), reopened.url)
            val page = show(browser, reopened.id)
            await("loaded") { !page.isLoading && page.title == "Pinned page" }

            // Opening it again only shows that Tab.
            val other = runBlocking { tabs.open(firstWindow(personal.id)) }
            show(browser, other)
            onMain { browser.openPinned(personal, bookmark) }
            await("shown again") { browser.active.value?.selected?.id == reopened.id }
            assertEquals(1, active(browser).tabs.count { it.bookmarkId == bookmark.id })

            // Unpinned, its Tab stays open as an ordinary Tab.
            onMain { browser.deleteBookmark(bookmark) }
            await("unpinned") { browser.bookmarks.value.isEmpty() && browser.active.value?.tabs?.none { it.isPinned } == true }
            assertTrue(active(browser).tabs.any { it.id == reopened.id })
        }
    }

    /** Bookmarks deleted together get one "Undo", which a rebuilt window offers again from row ids alone. */
    @Test
    fun bookmarksDeletedTogetherHaveOneUndoThatOutlivesARebuiltWindow() {
        val (personal, _) = personalAndWork()
        runBlocking {
            repositories.bookmarks.add(personal.id, "https://a.example/", "Alpha")
            repositories.bookmarks.add(personal.id, "https://b.example/", "Beta")
            repositories.bookmarks.add(personal.id, "https://c.example/", "Gamma")
        }
        val browser = newBrowser()
        await("bookmarks") { browser.bookmarks.value.size == 3 }
        val two = onMain { browser.bookmarks.value.filter { it.title != "Gamma" } }

        onMain { browser.deleteBookmarks(two) }

        await("undo offered") { browser.justDeletedBookmarks.size == 2 }
        await("both gone") { browser.bookmarks.value.map { it.title } == listOf("Gamma") }
        val saved = android.os.Bundle().also { onMain { browser.saveUndo(it) } }
        assertTrue(saved.keySet().none { key -> saved.get(key).toString().let { it.contains("example") || it.contains("Alpha") } })
        onMain { browser.destroy() }
        browsers -= browser
        val rebuilt = newBrowser()
        onMain { rebuilt.restoreUndo(saved) }
        await("undo offered again") { rebuilt.justDeletedBookmarks.size == 2 }

        onMain { rebuilt.undoDeleteBookmarks() }

        await("both back") { rebuilt.bookmarks.value.map { it.title }.sorted() == listOf("Alpha", "Beta", "Gamma") }
        assertEquals(emptyList<Any>(), onMain { rebuilt.justDeletedBookmarks })
    }

    @Test
    fun aSitesIconIsKeptForItsProfileAndGoesWithTheHistoryUnlessItIsBookmarked() {
        // A page that names its own icon, a red square, so nothing is fetched from the network.
        val redSquare = "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAF0lEQVR4nGP4z8BAEiJN9aiGUQ1DSgMAkPn/Afnh+ngAAAAASUVORK5CYII="
        val page = "<title>Icon page</title><link rel=\"icon\" type=\"image/png\" href=\"data:image/png;base64,$redSquare\"><p>hi</p>"
        TestServer(mapOf("/icon" to page)).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val id = runBlocking { tabs.open(firstWindow(personal.id)) }
            val tab = show(browser, id)
            // WebView reports a page's icon some time after the page, and on a slow device not
            // on every load of a page nobody is looking at. Loading it again asks again.
            var kept = false
            repeat(4) {
                if (!kept) {
                    load(tab, server.url("/icon"), "Icon page")
                    kept = runCatching { await("icon kept", timeoutMs = 8_000) { browser.siteIcons.cached(personal.id, server.url("/")) != null } }.isSuccess
                }
            }
            assertTrue("the page's icon was never reported", kept)
            // Only in the Profile that showed the page.
            assertEquals(null, runBlocking { siteIcons.load(work.id, server.url("/")) })
            val before = onMain { browser.siteIcons.version.value }

            // Clearing the history takes the icon along, unless a bookmark or an open Tab still names the site.
            // The page the Tab shows now is what counts, even while its saved row still says another.
            runBlocking { tabs.savePage(id, "https://stale.example/", "Stale") }
            onMain { browser.clearHistory(personal) }
            await("history cleared") { browser.siteIcons.version.value > before }
            assertTrue(runBlocking { siteIcons.load(personal.id, server.url("/")) } != null)
            onMain { browser.closeTab(id) }
            await("tab closed") { browser.active.value?.tabs?.none { it.id == id } == true }
            val again = onMain { browser.siteIcons.version.value }
            onMain { browser.clearHistory(personal) }
            await("history cleared again") { browser.siteIcons.version.value > again }
            assertEquals(null, runBlocking { siteIcons.load(personal.id, server.url("/")) })
        }
    }

    @Test
    fun aSiteWhoseOnlyIconIsAnSvgGetsItDrawn() {
        val redSvg = "%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 10 10'%3E%3Crect width='10' height='10' fill='red'/%3E%3C/svg%3E"
        val page = "<title>Svg page</title><link rel=\"icon\" type=\"image/svg+xml\" href=\"data:image/svg+xml,$redSvg\"><p>hi</p>"
        TestServer(mapOf("/svg" to page)).use { server ->
            val browser = newBrowser()
            val personal = active(browser).profile
            val tab = show(browser, runBlocking { tabs.open(firstWindow(personal.id)) })
            var icon: android.graphics.Bitmap? = null
            repeat(4) {
                if (icon == null) {
                    load(tab, server.url("/svg"), "Svg page")
                    runCatching { await("icon kept", timeoutMs = 8_000) { browser.siteIcons.cached(personal.id, server.url("/")) != null } }
                    icon = onMain { browser.siteIcons.cached(personal.id, server.url("/")) }
                }
            }
            val kept = icon ?: error("the SVG icon was never drawn")
            assertEquals(app.jrny.browser.icons.SiteIconStore.MAX_SIZE, kept.width)
            assertEquals(android.graphics.Color.RED, kept.getPixel(kept.width / 2, kept.height / 2))
        }
    }

    @Test
    fun aPrivateTabIsNeverPinnedAndFoldersBelongToTheirProfile() {
        val browser = newBrowser()
        val personal = active(browser).profile
        onMain { browser.openPrivateTab(personal) }
        await("private tab shown") { browser.active.value?.selected?.isPrivate == true }
        val private = active(browser).selected.copy(url = "https://example.com/secret", title = "Secret")
        onMain { browser.pinTab(private) }
        // Bookmarking its page is the person's own choice, and leaves the Tab private.
        onMain { browser.toggleBookmark(private, "https://example.com/kept", "Kept") }
        await("bookmarked") { browser.bookmarks.value.map { it.url } == listOf("https://example.com/kept") }
        assertTrue(active(browser).tabs.none { it.isPinned })

        val kept = onMain { browser.bookmarks.value.single() }
        onMain { browser.addFolder(personal, "  Reading  ", first = kept) }
        await("in its Folder") { (browser.pinned.value?.second.orEmpty().singleOrNull() as? PinnedItem.Group)?.folder?.bookmarks?.map { it.id } == listOf(kept.id) }
        assertEquals("Reading", (onMain { browser.pinned.value?.second.orEmpty() }.single() as PinnedItem.Group).folder.name)

        val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build) }
        await("work active") { browser.active.value?.profile?.id == work.id }
        await("work has nothing pinned") { browser.pinned.value == (work.id to emptyList<PinnedItem>()) }
    }

    @Test
    fun aTabIsGroupedInANewFolderAndAPrivateTabNeverIs() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val saved = active(browser).selected
        onMain { browser.addFolderWithTabs(personal, "Trip", listOf(saved)) }
        await("grouped") { browser.active.value!!.tabs.single { it.id == saved.id }.folderId != null }
        val trip = (onMain { browser.pinned.value?.second.orEmpty() }.single() as PinnedItem.Group).folder
        assertEquals("Trip" to trip.id, trip.name to active(browser).tabs.single { it.id == saved.id }.folderId)
        val grouped = active(browser).tabs.single { it.id == saved.id }
        onMain { browser.moveTabToFolder(grouped, null) }
        await("out of it") { browser.active.value!!.tabs.single { it.id == saved.id }.folderId == null }

        openPrivate(browser)
        val private = active(browser).selected
        onMain {
            browser.addFolderWithTabs(personal, "Secret", listOf(private))
            browser.moveTabToFolder(private, trip)
        }
        // Both are refused. A Folder made for them would show by the time this later change does.
        val out = active(browser).tabs.single { it.id == saved.id }
        onMain { browser.moveTabToFolder(out, trip) }
        await("grouped again") { browser.active.value!!.tabs.single { it.id == saved.id }.folderId == trip.id }
        assertEquals(listOf("Trip"), onMain { browser.pinned.value?.second.orEmpty() }.map { (it as PinnedItem.Group).folder.name })
        assertTrue(active(browser).tabs.filter { it.isPrivate }.all { it.folderId == null })
    }

    @Test
    fun aTabOpenedFromATabInAFolderJoinsTheFolder() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val saved = active(browser).selected
        onMain { browser.addFolderWithTabs(personal, "Trip", listOf(saved)) }
        await("grouped") { browser.active.value!!.tabs.single { it.id == saved.id }.folderId != null }
        val grouped = active(browser).tabs.single { it.id == saved.id }
        val trip = grouped.folderId

        // A link opened in a new Tab, behind the page.
        onMain { browser.openInNewTab(grouped, "https://example.com/hotel") }
        await("opened behind") { browser.active.value!!.tabs.any { it.url == "https://example.com/hotel" } }
        assertEquals(trip, active(browser).tabs.single { it.url == "https://example.com/hotel" }.folderId)
        // The page that opened it stays shown.
        assertEquals(grouped.id, active(browser).selected.id)

        // A row held in History or Bookmarks isn't opened by the shown Tab: its new Tab joins no Folder.
        onMain { browser.pageActions(grouped, personal).openInNewTab("https://example.com/recipe") }
        await("opened from a row") { browser.active.value!!.tabs.any { it.url == "https://example.com/recipe" } }
        assertNull(active(browser).tabs.single { it.url == "https://example.com/recipe" }.folderId)
        assertNotNull(onMain { browser.pageActions(grouped, personal).openInPrivateTab })
        // From a Private Tab, as from a link there, a new Tab is private and no other Private Tab is offered.
        openPrivate(browser)
        assertNull(onMain { browser.pageActions(browser.active.value!!.selected, personal).openInPrivateTab })

        // A window the page opens, right after its opener.
        val window = runBlocking { tabs.openNextTo(grouped.id, "https://example.com/map") }!!
        await("window") { browser.active.value!!.tabs.any { it.id == window } }
        assertEquals(trip, active(browser).tabs.single { it.id == window }.folderId)

        // A Tab outside every Folder opens its links outside them too.
        onMain { browser.moveTabToFolder(grouped, null) }
        await("out of it") { browser.active.value!!.tabs.single { it.id == saved.id }.folderId == null }
        val out = active(browser).tabs.single { it.id == saved.id }
        onMain { browser.openInNewTab(out, "https://example.com/train") }
        await("opened outside") { browser.active.value!!.tabs.any { it.url == "https://example.com/train" } }
        assertNull(active(browser).tabs.single { it.url == "https://example.com/train" }.folderId)

        // A Pinned Tab's links join its bookmark's Folder.
        val train = active(browser).tabs.single { it.url == "https://example.com/train" }
        runBlocking { repositories.bookmarks.pin(train.id, "https://example.com/train", "Train") }
        await("bookmarked") { browser.bookmarks.value.any { it.url == "https://example.com/train" } }
        val bookmark = browser.bookmarks.value.single { it.url == "https://example.com/train" }
        onMain { browser.addFolder(personal, "Work", first = bookmark) }
        await("pinned in Work") { browser.active.value!!.tabs.single { it.id == train.id }.isPinned && browser.bookmarks.value.single { it.id == bookmark.id }.folderId != null }
        val work = browser.bookmarks.value.single { it.id == bookmark.id }.folderId
        val pinned = active(browser).tabs.single { it.id == train.id }
        onMain { browser.openInNewTab(pinned, "https://example.com/ticket") }
        await("opened from the Pinned Tab") { browser.active.value!!.tabs.any { it.url == "https://example.com/ticket" } }
        assertEquals(work, active(browser).tabs.single { it.url == "https://example.com/ticket" }.folderId)
    }

    /** A file the page offered, as GeckoView hands it over: [content] is its response's body. */
    private fun offered(url: String, name: String, content: String = "content") =
        DownloadRequest(url, name, "application/octet-stream", content.length.toLong(), source = DownloadSource.Response(content.byteInputStream()))

    @Test
    fun aDownloadIsFetchedWithItsProfilesCookiesAndListedInThatProfileOnly() {
        val cookie = "jrny_download=${System.nanoTime()}"
        TestServer(mapOf("/login" to "set-cookie:$cookie", "/report.pdf" to "download:report.pdf:the report")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            load(tab, server.url("/login"), "cookie set")
            onMain { tab.load(server.url("/report.pdf")) }
            await("offered") { tab.download != null }
            // GeckoView asked for the file with the Profile's cookie, as the page would.
            assertTrue(server.requests.last { it.first == "/report.pdf" }.second.contains(cookie))
            val request = onMain { tab.download!! }
            assertEquals("report.pdf", request.fileName)
            val shown = active(browser).selected
            onMain {
                browser.saveDownload(shown, tab, request)
                tab.dismissDownload(kept = true)
            }
            await("listed") { browser.downloads.value.map { it.fileName } == listOf("report.pdf") }
            assertEquals("the report", String(downloader.received.single().bytes))
            val listed = onMain { browser.downloads.value.single() }
            assertEquals(server.url("/report.pdf"), listed.url)
            assertEquals(mapOf(listed.id to DownloadStatus.Done(10)), runBlocking { browser.downloadStatuses(listOf(listed)) })

            // Another Profile has its own list.
            val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build) }
            await("work active") { browser.active.value?.profile?.id == work.id }
            await("work has none") { browser.downloads.value.isEmpty() }
            val workTab = show(browser, active(browser).selected.id)
            onMain { workTab.load(server.url("/report.pdf")) }
            await("offered in work") { workTab.download != null }
            // Its request carried none of the first Profile's cookies.
            assertFalse(server.requests.last { it.first == "/report.pdf" }.second.contains(cookie))
            onMain { workTab.dismissDownload() }
        }
    }

    @Test
    fun closingTheWindowClearsAProfileThatClearsWhenOkapiClosesAndNoOther() {
        TestServer(mapOf("/a" to "set-cookie:a=1", "/echo" to "echo-cookies")).use { server ->
            val (personal, work) = personalAndWork()
            runBlocking {
                profiles.update(personal.copy(clearOnClose = true))
                repositories.history.record(personal.id, server.url("/a"))
                repositories.history.record(work.id, server.url("/a"))
            }
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            load(mine, server.url("/a"), "cookie set")
            val theirs = onMain { Tab(context, WebProfile.of(work.id)) }
            val again = onMain { Tab(context, WebProfile.of(personal.id)) }
            try {
                load(theirs, server.url("/a"), "cookie set")
                await("clear on close known") { browser.profiles.value.any { it.id == personal.id && it.clearOnClose } }

                // As MainActivity does when its window is closed.
                onMain { browser.clearProfilesOnClose() }
                awaitTrue("Tabs closed") { runBlocking { repositories.tabs.tabs(firstWindow(personal.id)).first() }.single().url == null }
                awaitTrue("history cleared") { runBlocking { repositories.history.visits(personal.id).first() }.isEmpty() }
                load(again, server.url("/echo"), "cookies:")
                load(theirs, server.url("/echo"), "cookies: a=1")
                assertEquals(1, runBlocking { repositories.history.visits(work.id).first() }.size)
            } finally {
                onMain {
                    theirs.destroy()
                    again.destroy()
                }
            }
        }
    }

    @Test
    fun checkForNewVersionsAsksOnlyOnceTurnedOnAndTellsOfTheNewerVersion() {
        TestServer(mapOf("/latest" to """{"tag_name":"v99.0.0","body":"GeckoView 999.0.29991231235959"}"""), loopback = true).use { github ->
            val browser = newBrowser(releaseList = github.url("/latest"))
            active(browser)
            // Off at first: the app's start asks nothing.
            onMain { browser.foreground() }
            Thread.sleep(1_000)
            assertEquals(emptyList<Pair<String, String>>(), github.requests.toList())
            assertEquals(UpdateNotice.None, browser.updateNotice.value)

            onMain { browser.updateSettings { it.copy(checkForUpdates = true) } }
            awaitTrue("newer version told") { browser.updateNotice.value is UpdateNotice.Newer }
            assertEquals(UpdateNotice.Newer("99.0.0", newerEngine = true), browser.updateNotice.value)
            awaitTrue("bar shown") { browser.updateBar.value == UpdateNotice.Newer("99.0.0", newerEngine = true) }

            // Dismissed, the bar stays away for that version; About still says it.
            onMain { browser.dismissUpdateBar() }
            awaitTrue("bar dismissed") { browser.updateBar.value == UpdateNotice.None }
            assertEquals(UpdateNotice.Newer("99.0.0", newerEngine = true), browser.updateNotice.value)

            // Another start the same day asks nothing more.
            onMain { browser.foreground() }
            Thread.sleep(1_000)
            assertEquals(1, github.requests.size)
            // Turned off, About no longer names it.
            onMain { browser.updateSettings { it.copy(checkForUpdates = false) } }
            awaitTrue("notice gone") { browser.updateNotice.value !is UpdateNotice.Newer }
        }
    }

    @Test
    fun atTheStartAPageOfAProfileToClearWaitsUntilItIsCleared() {
        TestServer(mapOf("/a" to "set-cookie:a=1", "/echo" to "echo-cookies")).use { server ->
            val (personal, _) = personalAndWork()
            runBlocking { profiles.update(personal.copy(clearOnClose = true)) }
            val first = onMain { Tab(context, WebProfile.of(personal.id)) }
            val next = onMain { Tab(context, WebProfile.of(personal.id)) }
            try {
                load(first, server.url("/a"), "cookie set")
                val services = BrowserServices(context, repositories, downloader, privateTabs, settings, linkWrappers, suggestions, siteIcons, scope = servicesScope)
                // As the app does at its start, then a page loads at once: it must not see the cookie.
                onMain {
                    services.clearOnClose.atStart()
                    next.load(server.url("/echo"))
                }
                await("echo loaded") { !next.isLoading && next.title.startsWith("cookies:") }
                assertEquals("cookies:", onMain { next.title.trim() })
            } finally {
                onMain {
                    first.destroy()
                    next.destroy()
                }
            }
        }
    }

    @Test
    fun clearingDownloadsEmptiesTheListButKeepsTheFilesAndARunningOne() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/a.zip", "a.zip")) }
        await("a listed") { browser.downloads.value.size == 1 }
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/b.zip", "b.zip")) }
        await("b listed") { browser.downloads.value.size == 2 }
        val (b, a) = onMain { browser.downloads.value }
        downloader.status[b.fileUri!!] = DownloadStatus.Running(50, 100)

        val profile = active(browser).profile
        onMain { browser.clearBrowsingData(profile, setOf(BrowsingData.Downloads)) }
        await("a unlisted") { browser.downloads.value.map { it.fileName } == listOf("b.zip") }
        // The finished file stays on the device, and the running one goes on.
        assertTrue(downloader.deleted.isEmpty())
        assertTrue(downloader.cancelled.isEmpty())
        assertTrue(downloader.received.any { it.address == a.fileUri })
    }

    /** Two files of one name are listed under the names they have in Downloads (SPEC, "Downloads"). */
    @Test
    fun aFileIsListedUnderTheNameItWasSavedUnder() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/a.zip", "report.zip")) }
        await("first listed") { browser.downloads.value.size == 1 }
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/b.zip", "report.zip")) }
        await("both listed") { browser.downloads.value.map { it.fileName } == listOf("report (1).zip", "report.zip") }
    }

    @Test
    fun clearingCookiesLoadsTheProfilesOpenPagesAgainSignedOut() {
        TestServer(mapOf("/a" to "set-cookie:a=1", "/echo" to "echo-cookies")).use { server ->
            val (personal, _) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            load(mine, server.url("/a"), "cookie set")
            load(mine, server.url("/echo"), "cookies: a=1")
            onMain { browser.clearBrowsingData(personal, setOf(BrowsingData.Cookies)) }
            // Nothing loads it but the clear: a page left running would keep what it knew.
            await("reloaded signed out") { mine.title.trim() == "cookies:" }
        }
    }

    /**
     * A page that writes a cookie and a site database entry every few milliseconds, and once more as
     * it unloads, can't write them back over the wipe: the Profile's pages end before it and load
     * again only once it is done (SPEC, "Clear browsing data"). Each load says what it found before
     * it writes.
     */
    @Test
    fun aPageThatKeepsWritingFindsNothingOnceTheProfileIsCleared() {
        val writer = "<title>loading</title><script>" +
            "var cookie = document.cookie.indexOf('back=') >= 0;" +
            "var open = indexedDB.open('okapi-wipe', 1);" +
            "open.onupgradeneeded = function () { open.result.createObjectStore('s') };" +
            "open.onsuccess = function () {" +
            "  var db = open.result;" +
            "  var count = db.transaction('s', 'readonly').objectStore('s').count();" +
            "  count.onsuccess = function () {" +
            "    document.title = 'found cookie ' + cookie + ' idb ' + count.result + ' at ' + Date.now();" +
            "    function write() { document.cookie = 'back=' + Date.now() + '; max-age=600'; db.transaction('s', 'readwrite').objectStore('s').put(Date.now(), 'k') }" +
            "    setInterval(write, 2);" +
            "    addEventListener('pagehide', write);" +
            "  };" +
            "};" +
            "</script>"
        // On 127.0.0.1, a host of its own: other tests' pages on the network address get none of its cookies.
        TestServer(mapOf("/writer" to writer), loopback = true).use { server ->
            val (personal, _) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            onMain { mine.load(server.url("/writer")) }
            await("first load") { mine.title.startsWith("found cookie false idb 0") }
            Thread.sleep(300)
            onMain { mine.reload() }
            await("it wrote both") { mine.title.startsWith("found cookie true idb 1") }
            repeat(5) { n ->
                Thread.sleep(300)
                val before = onMain { mine.title }
                onMain { browser.clearBrowsingData(personal, setOf(BrowsingData.Cookies)) }
                await("load ${n + 1} after the clear") { mine.title != before && mine.title.startsWith("found") }
                val found = onMain { mine.title }
                assertTrue("clear ${n + 1}: $found", found.startsWith("found cookie false idb 0"))
            }
            // Leaves nothing behind for the tests after it.
            load(mine, TestPages.page("<title>done</title>"), "done")
            val cleared = java.util.concurrent.CountDownLatch(1)
            onMain { WebProfile.of(personal.id).clear(context) { cleared.countDown() } }
            assertTrue(cleared.await(10, java.util.concurrent.TimeUnit.SECONDS))
        }
    }

    /**
     * A service worker keeps writing a cookie, through its site's answers, after its page has
     * gone: clearing the Profile's cookies and site data ends it, and nothing it wrote stays.
     */
    @Test
    fun aServiceWorkerThatKeepsWritingLeavesNothingOnceTheProfileIsCleared() =
        aServiceWorkerThatKeepsWritingLeavesNothing { browser, profile, _ -> browser.clearBrowsingData(profile, setOf(BrowsingData.Cookies)) }

    /** The same after "Clear cookies and site data" for the site alone. */
    @Test
    fun aServiceWorkerThatKeepsWritingLeavesNothingOnceItsSiteIsCleared() =
        aServiceWorkerThatKeepsWritingLeavesNothing { browser, profile, host -> browser.clearSiteData(profile, host) {} }

    private fun aServiceWorkerThatKeepsWritingLeavesNothing(clear: (BrowserState, Profile, String) -> Unit) {
        // It writes in bursts, so some requests are on their way through the engine at any moment,
        // and keeps itself running for a minute, past its idle time.
        val worker = "script:self.addEventListener('install', e => self.skipWaiting());" +
            "self.addEventListener('activate', e => { e.waitUntil(clients.claim()); e.waitUntil(new Promise(r => setTimeout(r, 60000))) });" +
            "let open = 0; setInterval(() => { while (open < 60) { open++; fetch('/worker-cookie', { cache: 'no-store' }).catch(() => {}).then(() => open--) } }, 20);"
        val pages = mapOf(
            "/worker-page" to "<title>registering</title><script>navigator.serviceWorker.register('/worker.js')" +
                ".then(() => navigator.serviceWorker.ready).then(() => { document.title = 'registered' }, e => { document.title = 'failed ' + e })</script>",
            "/worker.js" to worker,
            "/worker-cookie" to "set-cookie:worker=1",
            "/echo" to "echo-cookies",
        )
        TestServer(pages, loopback = true).use { server ->
            val (personal, _) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            onMain { mine.load(server.url("/worker-page")) }
            await("the worker runs", 45_000) { mine.title == "registered" || mine.title.startsWith("failed") }
            assertEquals("registered", onMain { mine.title })
            // The worker's requests are answered with a cookie for the page's paths.
            await("the worker writes") { server.requests.count { it.first.startsWith("/worker-cookie") } > 5 }
            // Its page has gone; the worker goes on.
            load(mine, TestPages.page("<title>away</title>"), "away")
            val before = server.requests.count { it.first.startsWith("/worker-cookie") }
            await("the worker still writes") { server.requests.count { it.first.startsWith("/worker-cookie") } > before + 5 }

            onMain { clear(browser, personal, android.net.Uri.parse(server.url("/")).host!!) }
            Thread.sleep(3_000)
            val after = server.requests.count { it.first.startsWith("/worker-cookie") }
            Thread.sleep(1_000)
            assertEquals("the worker still sent requests after the clear", after, server.requests.count { it.first.startsWith("/worker-cookie") })
            onMain { mine.load(server.url("/echo")) }
            await("the cookies page") { !mine.isLoading && mine.title.startsWith("cookies:") }
            assertEquals("cookies:", onMain { mine.title.trim() })
        }
    }

    /**
     * A page's last request can outlive it (fetch with keepalive). One whose answer comes once the
     * Profile's cookies and site data are cleared doesn't set its cookie again.
     */
    @Test
    fun anAnswerThatComesAfterTheClearLeavesNoCookie() =
        anAnswerAfterLeavesNoCookie { profile, _, done -> WebProfile.of(profile.id).clear(context) { done() } }

    /** The same after "Clear cookies and site data" for the site alone. */
    @Test
    fun anAnswerThatComesAfterTheSitesClearLeavesNoCookie() =
        anAnswerAfterLeavesNoCookie { profile, host, done -> app.jrny.browser.engine.InsecureSites.clearSiteData(host, WebProfile.of(profile.id)) { done() } }

    private fun anAnswerAfterLeavesNoCookie(clear: (Profile, String, () -> Unit) -> Unit) {
        val pages = mapOf(
            "/page" to "<title>asked</title><script>fetch('/late', { keepalive: true }).catch(() => {})</script>",
            "/late" to "slow:$LATE_MS:set-cookie:late=1",
            "/echo" to "echo-cookies",
        )
        TestServer(pages).use { server ->
            val (personal, _) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            onMain { mine.load(server.url("/page")) }
            await("the request") { server.requests.any { it.first == "/late" } }
            val asked = System.currentTimeMillis()
            load(mine, TestPages.page("<title>away</title>"), "away")
            val cleared = java.util.concurrent.CountDownLatch(1)
            onMain { clear(personal, android.net.Uri.parse(server.url("/")).host!!) { cleared.countDown() } }
            assertTrue(cleared.await(20, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("the clear took longer than the answer, so this shows nothing", System.currentTimeMillis() - asked < LATE_MS)
            Thread.sleep(asked + LATE_MS + 1_000 - System.currentTimeMillis())
            onMain { mine.load(server.url("/echo")) }
            await("the cookies page") { !mine.isLoading && mine.title.startsWith("cookies:") }
            assertEquals("cookies:", onMain { mine.title.trim() })
        }
    }

    /**
     * A page's new window has one Tab, whoever asks for it first. On a busy device the screen can
     * show the saved Tab before the engine has its session: here everything the browser waits for
     * comes 300 ms late, and the list of Tabs doesn't.
     */
    @Test
    fun aWindowTheScreenShowsBeforeTheEngineHasItIsTheEnginesOwn() {
        val late = object : kotlinx.coroutines.CoroutineDispatcher() {
            private val main = android.os.Handler(android.os.Looper.getMainLooper())
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                main.postDelayed(block, 300)
            }
        }
        val browser = newBrowser(dispatcher = late)
        val opener = active(browser).selected
        val profile = active(browser).profile
        val tab = show(browser, opener.id)
        val address = "https://window.example/sign-in"
        var shown: app.jrny.browser.tab.Tab? = null
        val screen = CoroutineScope(Dispatchers.Main.immediate).launch {
            tabs.tabs(firstWindow(profile.id)).collect { list -> list.firstOrNull { it.url == address }?.let { if (shown == null) shown = browser.tabFor(it) } }
        }
        try {
            var given: org.mozilla.geckoview.GeckoSession? = null
            onMain { tab.session.navigationDelegate!!.onNewSession(tab.session, address)!!.accept { given = it } }
            await("the engine got its session") { given != null }
            await("the screen shows the window") { shown != null }
            assertTrue("the screen shows another Tab than the engine's", onMain { shown!!.session === given })
            assertTrue(onMain { shown!!.isWindow })
        } finally {
            runBlocking { screen.cancelAndJoin() }
        }
    }

    /** A page asked for while the Profile's cookies and site data are being cleared comes once they are gone. */
    @Test
    fun aPageAskedForWhileTheProfileIsClearedComes() =
        aPageAskedForDuringAClearComes { browser, profile, _ -> browser.clearBrowsingData(profile, setOf(BrowsingData.Cookies)) }

    /** The same while only its site is being cleared. */
    @Test
    fun aPageAskedForWhileItsSiteIsClearedComes() =
        aPageAskedForDuringAClearComes { browser, profile, host -> browser.clearSiteData(profile, host) {} }

    private fun aPageAskedForDuringAClearComes(clear: (BrowserState, Profile, String) -> Unit) {
        // The answer takes longer than the clear, so a request sent before the clear ended would be dropped.
        val pages = mapOf("/first" to "<title>first</title>", "/next" to "slow:1500:<title>next</title>")
        TestServer(pages).use { server ->
            val (personal, _) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            load(mine, server.url("/first"), "first")
            onMain {
                clear(browser, personal, android.net.Uri.parse(server.url("/")).host!!)
                mine.load(server.url("/next"))
            }
            await("the page asked for") { !mine.isLoading && mine.title == "next" }
            assertEquals(server.url("/next"), onMain { mine.url })
        }
    }

    /**
     * Two clears of cookies and site data in a row: the page held for the first loads again only
     * once the second has finished, and finds nothing either wrote back.
     */
    @Test
    fun twoClearsInARowLoadThePageOnlyOnceBothAreDone() {
        val writer = "<title>loading</title><script>" +
            "document.title = 'found ' + (document.cookie.indexOf('back=') >= 0) + ' at ' + Date.now();" +
            "setInterval(function () { document.cookie = 'back=' + Date.now() + '; max-age=600' }, 2);" +
            "</script>"
        TestServer(mapOf("/writer" to writer), loopback = true).use { server ->
            val (personal, _) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            onMain { mine.load(server.url("/writer")) }
            await("first load") { mine.title.startsWith("found false") }
            onMain { mine.reload() }
            await("it wrote") { mine.title.startsWith("found true") }
            val first = onMain { mine.title }
            // Both in one turn of the main thread, so the second starts while the first runs: a
            // first clear that ended before a pause would rightly load the page twice.
            onMain {
                browser.clearBrowsingData(personal, setOf(BrowsingData.Cookies))
                browser.clearBrowsingData(personal, setOf(BrowsingData.Cookies))
            }
            await("the page loads again") { mine.title != first && mine.title.startsWith("found") }
            assertTrue(onMain { mine.title }, onMain { mine.title }.startsWith("found false"))
            val loads = server.requests.count { it.first == "/writer" }
            Thread.sleep(2_000)
            assertEquals("the page loaded once after both", loads, server.requests.count { it.first == "/writer" })
            load(mine, TestPages.page("<title>done</title>"), "done")
            val cleared = java.util.concurrent.CountDownLatch(1)
            onMain { WebProfile.of(personal.id).clear(context) { cleared.countDown() } }
            assertTrue(cleared.await(10, java.util.concurrent.TimeUnit.SECONDS))
        }
    }

    @Test
    fun removingADownloadStopsItIfItIsStillRunningWhateverTheListLastShowed() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/a.zip", "a.zip")) }
        await("a listed") { browser.downloads.value.size == 1 }
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/b.zip", "b.zip")) }
        await("b listed") { browser.downloads.value.size == 2 }
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/c.zip", "c.zip")) }
        await("listed") { browser.downloads.value.size == 3 }
        val (c, b, a) = onMain { browser.downloads.value }
        downloader.status[b.fileUri!!] = DownloadStatus.Running(50, 100)
        // Left unfinished when the app ended.
        downloader.status[c.fileUri!!] = DownloadStatus.Failed()

        onMain { browser.removeDownload(a) }
        onMain { browser.removeDownload(b) }
        onMain { browser.removeDownload(c) }
        await("removed") { browser.downloads.value.isEmpty() }
        // The one still running is stopped and the unfinished one deleted. The finished file stays.
        assertEquals(setOf(b.fileUri, c.fileUri), downloader.cancelled.toSet())
    }

    @Test
    fun aPageOnTheReadingListKeepsReaderViewsCopyButNoneComesFromAPrivateTab() {
        val words = "Okapis live in the rainforest of the Congo, and they eat leaves, fruit and fungi. ".repeat(12)
        val article = { title: String -> "<title>$title</title><article><h1>$title</h1><p>$words</p><p>$words</p></article>" }
        val server = TestServer(mapOf("/story" to article("Story"), "/secret" to article("Secret")))
        try {
            val browser = newBrowser()
            val shown = active(browser).selected
            val profile = active(browser).profile.id
            val tab = show(browser, shown.id)
            load(tab, server.url("/story"), "Story")
            await("an article") { tab.readerable }
            onMain { browser.toggleReading(shown, server.url("/story"), "Story") }
            await("saved with its copy") { browser.readingList.value.singleOrNull()?.savedCopy == true }
            assertTrue(runBlocking { browser.readingCopy(profile, server.url("/story")) }!!.html.contains("rainforest"))

            val (_, privateTab) = openPrivate(browser)
            load(privateTab, server.url("/secret"), "Secret")
            await("an article") { privateTab.readerable }
            val private = active(browser).selected
            onMain { browser.toggleReading(private, server.url("/secret"), "Secret") }
            Thread.sleep(2_000)
            assertEquals(listOf(server.url("/story")), browser.readingList.value.map { it.url })
            assertFalse(
                "nothing of the Private Tab's page is kept",
                database.query("SELECT article FROM reading_copies", null).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }.any { "Secret" in it },
            )

            onMain { browser.deleteReading(browser.readingList.value.single()) }
            await("removed") { browser.readingList.value.isEmpty() }
            assertNull(runBlocking { browser.readingCopy(profile, server.url("/story")) })
        } finally {
            server.close()
        }
    }

    @Test
    fun aPrivateTabsSavedFileIsNamedOnlyInThatTab() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        val private = shown.copy(id = TabId(-1), isPrivate = true)
        val request = DownloadRequest("data:text/plain;base64,aGk=", "secret.txt", "text/plain", -1, source = DownloadSource.FromPage)
        onMain { browser.saveDownload(private, tab, request) }
        // It names the Private Tab it came from, so the screen shows it there only.
        await("saved") { browser.pageFileSaved == SavedFileNotice(TabId(-1), "secret.txt", saved = true) }
        assertEquals(emptyList<Any>(), onMain { browser.downloads.value })
    }

    @Test
    fun aNewSaveForgetsTheLastOnesNotice() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        // A file with nothing to read: it can't be saved.
        onMain { browser.saveDownload(shown, tab, DownloadRequest("data:text/plain", "report.txt", "text/plain", -1, source = DownloadSource.FromPage)) }
        val failed = SavedFileNotice(shown.id, "report.txt", saved = false)
        await("failed") { browser.pageFileSaved == failed }
        // The next save starts with no notice, so the last one's failure isn't taken for its own.
        // Right after the call there is no notice yet, or already this save's own: when the work
        // handed to other threads ends before the main thread waits for it (FakeDownloader saves
        // at once), the save finishes within the call.
        val next = DownloadRequest("data:text/plain;base64,aGk=", "report.txt", "text/plain", -1, source = DownloadSource.FromPage)
        assertNotEquals("the last save's failure", failed, onMain { browser.saveDownload(shown, tab, next); browser.pageFileSaved })
        await("saved") { browser.pageFileSaved == SavedFileNotice(shown.id, "report.txt", saved = true) }
    }

    @Test
    fun aFileTheDeviceHasNoRoomForNamesTheReason() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        downloader.room = false
        val file = DownloadSource.Response(java.io.ByteArrayInputStream(ByteArray(4)))
        onMain { browser.saveDownload(shown, tab, DownloadRequest("https://files.example/big.iso", "big.iso", "application/octet-stream", 4, source = file)) }
        await("told") { browser.pageFileSaved == SavedFileNotice(shown.id, "big.iso", saved = false, noRoom = true) }
    }

    @Test
    fun deletingAProfileEmptiesItsListOfDownloads() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build) }
        await("work active") { browser.active.value?.profile?.id == work.id }
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/a.zip", "a.zip")) }
        await("listed") { browser.downloads.value.size == 1 }

        onMain { browser.delete(work) }
        await("personal active") { browser.active.value?.profile?.id == personal.id }
        assertEquals(emptyList<Download>(), runBlocking { repositories.downloads.downloads(work.id).first() })
    }

    @Test
    fun wipingAProfilesWebDataDeletesItsCookies() {
        val cookie = "jrny_wipe=${System.nanoTime()}"
        // A new address for each look, so each is a load of its own: more than the 15 s wait can
        // use, as each look takes at least the wait's 100 ms.
        val echoes = (0 until 200).associate { "/echo$it" to "echo-cookies" }
        TestServer(echoes + ("/set" to "set-cookie:$cookie")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile.id
            val tab = show(browser, active(browser).selected.id)
            loadUntil(tab, server.url("/set")) { it == "cookie set" }
            loadUntil(tab, server.url("/echo0")) { it.startsWith("cookies:") }
            assertTrue(onMain { tab.title }, onMain { tab.title }.contains(cookie))

            var handed = false
            onMain { WebProfile.of(profile).clear(context) { handed = true } }
            await("wipe handed to the engine") { handed }
            // GeckoView gives no word when the wipe is done; it is within moments.
            var look = 1
            awaitTrue("cookie wiped") {
                loadUntil(tab, server.url("/echo${look++}")) { it.startsWith("cookies:") }
                !onMain { tab.title }.contains(cookie)
            }
        }
    }

    @Test
    fun aPrivateTabHasItsOwnCookiesWhichGoWhenTheLastOneCloses() {
        val cookie = "jrny_private=${System.nanoTime()}"
        TestServer(mapOf("/set" to "set-cookie:$cookie", "/echo" to "echo-cookies")).use { server ->
            val browser = newBrowser()
            val normal = active(browser).selected.id
            val normalTab = show(browser, normal)

            val (first, firstTab) = openPrivate(browser)
            loadUntil(firstTab, server.url("/set")) { it == "cookie set" }

            // A second Private Tab of the Profile shares the first one's store.
            val (second, secondTab) = openPrivate(browser)
            loadUntil(secondTab, server.url("/echo")) { it.startsWith("cookies:") }
            assertTrue(onMain { secondTab.title }, onMain { secondTab.title }.contains(cookie))

            // The Profile's own Tab doesn't see it.
            loadUntil(normalTab, server.url("/echo")) { it.startsWith("cookies:") }
            assertFalse(onMain { normalTab.title }, onMain { normalTab.title }.contains(cookie))

            // Once the last Private Tab has closed, a new one starts with nothing.
            onMain { browser.closeTab(first) }
            onMain { browser.closeTab(second) }
            await("back on the normal tab") { browser.active.value?.selected?.id == normal }
            show(browser, normal)
            val (_, freshTab) = openPrivate(browser)
            loadUntil(freshTab, server.url("/echo")) { it.startsWith("cookies:") }
            assertFalse(onMain { freshTab.title }, onMain { freshTab.title }.contains(cookie))
        }
    }

    /**
     * GeckoView's own clear of one store left a private store's cookies in memory while another
     * private page was open in the app. A new Private Tab of the Profile gets a store of its own,
     * and the ended store is wiped of them too (SPEC, "Private Tabs").
     */
    @Test
    fun aNewPrivateTabNeverSeesTheCookiesOfTheLastOne() {
        val cookie = "jrny_private=${System.nanoTime()}"
        TestServer(mapOf("/set" to "set-cookie:$cookie", "/echo" to "echo-cookies")).use { server ->
            val browser = newBrowser()
            val normal = active(browser).selected.id
            show(browser, normal)
            val profile = active(browser).profile
            // A private page that stays open, as an ephemeral Custom Tab or another Profile's
            // Private Tab does, so the engine keeps every private store's cookies.
            val other = onMain { Tab(context, WebProfile.ephemeralOf(profile.id, 9_999)) }
            var ended: Tab? = null
            try {
                loadUntil(other, server.url("/echo")) { it.startsWith("cookies:") }
                val (first, firstTab) = openPrivate(browser)
                val session = privateTabs.current(profile.id)!!.session
                loadUntil(firstTab, server.url("/set")) { it == "cookie set" }
                onMain { browser.closeTab(first) }
                await("back on the normal tab") { browser.active.value?.selected?.id == normal }
                show(browser, normal)
                await("the session ended") { privateTabs.current(profile.id) == null }

                val (_, freshTab) = openPrivate(browser)
                loadUntil(freshTab, server.url("/echo")) { it.startsWith("cookies:") }
                assertFalse(onMain { freshTab.title }, onMain { freshTab.title }.contains(cookie))

                // Nor does a page under the ended store's name: its cookies went from the engine's
                // memory as the session ended. PrivateStorageTest shows the cookie is there before.
                val old = onMain { Tab(context, WebProfile.privateOf(profile.id, session)) }.also { ended = it }
                loadUntil(old, server.url("/echo")) { it.startsWith("cookies:") }
                assertFalse(onMain { old.title }, onMain { old.title }.contains(cookie))
            } finally {
                onMain {
                    other.destroy()
                    ended?.destroy()
                }
            }
        }
    }

    @Test
    fun aPrivateTabIsListedAfterTheSavedTabsAndLeavesNoHistory() {
        TestServer(mapOf("/secret" to "<title>Secret</title>")).use { server ->
            val browser = newBrowser()
            val personal = active(browser).profile.id
            val normal = active(browser).selected.id
            show(browser, normal)

            val (private, tab) = openPrivate(browser)
            loadUntil(tab, server.url("/secret")) { it == "Secret" }
            await("kept in memory") { browser.active.value?.selected?.title == "Secret" }

            val listed = active(browser).tabs
            assertEquals(listOf(normal, private), listed.map { it.id })
            assertEquals(listOf(false, true), listed.map { it.isPrivate })
            assertEquals(listOf(false, true), listed.map { it.selected })
            // Nothing of it is in the database or in the history.
            assertEquals(listOf(normal), runBlocking { tabs.tabs(firstWindow(personal)).first() }.map { it.id })
            Thread.sleep(300)
            assertEquals(emptyList<Visit>(), onMain { browser.visits.value })

            // Choosing the saved Tab shows it again, and the Private Tab stays open.
            val profile = active(browser).profile
            onMain { browser.selectTab(profile, normal) }
            await("normal selected") { browser.active.value?.selected?.id == normal }
            assertEquals(2, active(browser).tabs.size)
        }
    }

    @Test
    fun aPrivateTabChosenRightAfterASavedTabStaysChosen() {
        val browser = newBrowser()
        val profile = active(browser).profile
        val normal = active(browser).selected.id
        show(browser, normal)
        val (private, _) = openPrivate(browser)
        val other = runBlocking { tabs.open(firstWindow(profile.id)) }
        await("other listed") { browser.active.value?.tabs?.any { it.id == other } == true }

        // The saved Tab's choice is still being written when the Private Tab is chosen.
        onMain {
            browser.selectTab(profile, normal)
            browser.selectTab(profile, private)
        }
        Thread.sleep(500)
        assertEquals(private, active(browser).selected.id)

        // A saved Tab chosen last wins as before.
        onMain { browser.selectTab(profile, normal) }
        await("saved tab shown") { browser.active.value?.selected?.id == normal }
    }

    @Test
    fun anIncomingLinkNeverOpensInAPrivateTab() {
        val browser = newBrowser()
        show(browser, active(browser).selected.id)
        val (private, _) = openPrivate(browser)

        onMain { browser.openIncomingLink(titled("link")) }
        await("link shown instead of the private tab") { browser.active.value?.selected?.url == titled("link") }
        val shown = active(browser).selected
        assertFalse(shown.isPrivate)
        assertTrue(active(browser).tabs.any { it.id == private })
    }

    @Test
    fun aPageAnExtensionOpensFromAPrivateTabIsPrivate() {
        val browser = newBrowser()
        val profile = active(browser).profile
        val normal = active(browser).selected.id
        show(browser, normal)
        openPrivate(browser)
        val saved = active(browser).tabs.count { !it.isPrivate }

        val reported = "https://example.com/report?page=secret"
        onMain { browser.openFromExtension(profile, reported, private = false) }
        await("opened as a Private Tab") { browser.active.value?.selected?.let { it.isPrivate && it.url == reported } == true }
        Thread.sleep(300)
        assertEquals(saved, active(browser).tabs.count { !it.isPrivate })
        assertEquals(listOf(normal), runBlocking { tabs.tabs(firstWindow(profile.id)).first() }.map { it.id })
        assertEquals(emptyList<Visit>(), runBlocking { repositories.history.visits(profile.id).first() })
    }

    @Test
    fun theFilesAPrivateTabsPagesGotGoWithItsLastPrivateTab() {
        val browser = newBrowser()
        val first = active(browser).selected.id
        show(browser, first)
        val (private, tab) = openPrivate(browser)
        val captures = java.io.File(context.cacheDir, app.jrny.browser.tab.UploadFiles.CAPTURE_FOLDER).apply { mkdirs() }
        val photo = java.io.File(captures, "private-photo-${System.nanoTime()}.jpg").apply { writeText("a photo") }
        val normal = java.io.File(captures, "normal-photo-${System.nanoTime()}.jpg").apply { writeText("a photo") }
        try {
            val store = onMain { tab.profile }
            assertEquals(android.net.Uri.fromFile(photo), app.jrny.browser.tab.UploadFiles.readable(context, android.net.Uri.fromFile(photo), store))
            app.jrny.browser.tab.UploadFiles.readable(context, android.net.Uri.fromFile(normal))

            onMain { browser.closeTab(private) }
            show(browser, first)
            await("the private photo deleted") { !photo.exists() }
            assertTrue("a normal Tab's photo stays until the next start", normal.exists())
        } finally {
            photo.delete()
            normal.delete()
        }
    }

    @Test
    fun aPageAnExtensionOpensInAPrivateStoreIsPrivate() {
        val browser = newBrowser()
        val profile = active(browser).profile
        show(browser, active(browser).selected.id)

        onMain { browser.openFromExtension(profile, "https://example.com/", private = true) }
        await("opened as a Private Tab") { browser.active.value?.selected?.isPrivate == true }
    }

    @Test
    fun privateTabsOutliveTheActivityButNotTheProcess() {
        val first = newBrowser()
        show(first, active(first).selected.id)
        val (private, tab) = openPrivate(first)
        load(tab, titled("kept"), "kept navigate")
        await("kept in memory") { first.active.value?.selected?.title == "kept navigate" }

        // The activity is recreated: a new BrowserState, the same process.
        onMain { first.destroy() }
        val recreated = newBrowser()
        await("private tab back") { recreated.active.value?.selected?.id == private }
        val back = show(recreated, private)
        await("reloaded") { !back.isLoading && back.title == "kept navigate" }

        // Android killed the app: nothing in memory survives, and no Private Tab comes back.
        onMain { recreated.destroy() }
        privateTabs = PrivateTabs()
        val restarted = newBrowser()
        assertTrue(active(restarted).tabs.none { it.isPrivate })
    }

    @Test
    fun closingTheAppsWindowEndsEveryPrivateTabEvenIfTheProcessLivesOn() {
        val cookie = "jrny_closed=${System.nanoTime()}"
        TestServer(mapOf("/set" to "set-cookie:$cookie", "/echo" to "echo-cookies")).use { server ->
            val first = newBrowser()
            show(first, active(first).selected.id)
            val (_, tab) = openPrivate(first)
            loadUntil(tab, server.url("/set")) { it == "cookie set" }

            // What the activity does when it finishes: the same process and PrivateTabs go on.
            onMain {
                first.closeAllPrivateTabs()
                first.destroy()
            }
            assertEquals(0, onMain { first.liveTabCount })

            val reopened = newBrowser()
            assertTrue(active(reopened).tabs.none { it.isPrivate })
            show(reopened, active(reopened).selected.id)
            // A Private Tab opened now starts with nothing of the one before.
            val (_, fresh) = openPrivate(reopened)
            loadUntil(fresh, server.url("/echo")) { it.startsWith("cookies:") }
            assertFalse(onMain { fresh.title }, onMain { fresh.title }.contains(cookie))
        }
    }

    @Test
    fun aLockedProfilesPageIsNeverNamedByTheMediaControls() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val tab = show(browser, active(browser).selected.id)
        assertFalse(onMain { app.jrny.browser.media.MediaPlayback.locked(tab) })
        onMain { browser.update(personal.copy(locked = true)) }
        await("locked") { browser.activeProfile.value?.locked == true }
        assertTrue(onMain { app.jrny.browser.media.MediaPlayback.locked(tab) })
    }

    @Test
    fun tabPreviewsGoWithTheirTabAndALockedProfileOrLockedPrivateTabsKeepNone() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val shown = active(browser).selected
        show(browser, shown.id)
        val image = androidx.compose.ui.graphics.ImageBitmap(4, 4)
        fun previewOf(tab: SavedTab) = onMain { browser.previews.of(tab) }

        // A normal Tab keeps one, for its address only.
        val page = shown.copy(url = "https://example.com/")
        onMain { browser.keepPreview(page, page.url!!, image) }
        assertEquals(image, previewOf(page))
        assertNull(previewOf(page.copy(url = "https://example.com/other")))

        // Closed, it goes with the Tab.
        onMain { browser.openTab(personal) }
        await("second Tab") { browser.active.value?.tabs?.size == 2 }
        onMain { browser.closeTab(shown.id) }
        assertNull(previewOf(page))

        // A Tab that closed while its picture was taken keeps none.
        await("closed") { browser.active.value?.tabs?.none { it.id == shown.id } == true }
        onMain { browser.keepPreview(page, page.url!!, image) }
        assertNull(previewOf(page))

        // Turning the lock on drops the Profile's, and a locked Profile keeps no more.
        val other = active(browser).selected.copy(url = "https://example.org/")
        onMain { browser.keepPreview(other, other.url!!, image) }
        assertEquals(image, previewOf(other))
        onMain { browser.update(personal.copy(locked = true)) }
        await("locked") { browser.activeProfile.value?.locked == true }
        assertNull(previewOf(other))
        onMain { browser.keepPreview(other, other.url!!, image) }
        assertNull(previewOf(other))
    }

    @Test
    fun lockedPrivateTabsLosePreviewsWhenThePersonLeaves() {
        val browser = newBrowser()
        show(browser, active(browser).selected.id)
        onMain { browser.setLockPrivateTabs(true) }
        openPrivate(browser)
        val private = active(browser).selected.copy(url = "https://example.com/")
        val image = androidx.compose.ui.graphics.ImageBitmap(4, 4)
        onMain { browser.keepPreview(private, private.url!!, image) }
        assertEquals(image, onMain { browser.previews.of(private) })
        onMain { browser.lockAll() }
        assertNull(onMain { browser.previews.of(private) })
        // Behind the lock's screen, none is taken.
        onMain { browser.keepPreview(private, private.url!!, image) }
        assertNull(onMain { browser.previews.of(private) })
    }

    @Test
    fun aLockedProfilesDownloadIsNeverNamedInANotification() {
        val browser = newBrowser()
        val personal = active(browser).profile
        onMain { browser.update(personal.copy(locked = true)) }
        await("locked") { browser.activeProfile.value?.locked == true }
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        onMain { browser.saveDownload(shown, tab, offered("https://example.com/plan.pdf", "plan.pdf")) }
        await("download kept") { downloader.received.size == 1 }
        // Not named, so its notification has no Pause or Retry either.
        assertFalse(downloader.notice[downloader.received.single().address]!!.named)
        assertTrue(downloader.notice[downloader.received.single().address]!!.locked)
        // It is still on the Profile's own list.
        await("listed") { browser.downloads.value.size == 1 }
    }

    @Test
    fun aPrivateTabsDownloadIsLockedWhilePrivateTabsLock() {
        val browser = newBrowser()
        show(browser, active(browser).selected.id)
        onMain { browser.setLockPrivateTabs(true) }
        await("lock on") { browser.settings.value.lockPrivateTabs }
        val (_, tab) = openPrivate(browser)
        val private = active(browser).selected
        onMain { browser.saveDownload(private, tab, offered("https://example.com/file.zip", "file.zip")) }
        await("download kept") { downloader.received.size == 1 }
        assertEquals(FileNotice(private = true, locked = true), downloader.notice[downloader.received.single().address])
    }

    @Test
    fun aPrivateTabStaysPrivate() {
        val (personal, work) = personalAndWork()
        val browser = newBrowser()
        show(browser, active(browser).selected.id)
        val (_, tab) = openPrivate(browser)
        load(tab, titled("private"), "private navigate")
        await("kept in memory") { browser.active.value?.selected?.url == titled("private") }
        val private = active(browser).selected

        // It can't be moved to, or opened in, another Profile as a saved Tab.
        onMain { browser.moveTab(private, work) }
        onMain { browser.openInProfile(private, work) }
        Thread.sleep(400)
        assertEquals(personal.id, active(browser).profile.id)
        assertTrue(runBlocking { tabs.tabs(firstWindow(work.id)).first() }.none { it.url == titled("private") })

        // Its download is kept, but isn't put on the Profile's list.
        onMain { browser.saveDownload(private, tab, offered("https://example.com/file.zip", "file.zip")) }
        await("download kept") { downloader.received.size == 1 }
        // Its notification won't name it.
        assertEquals(FileNotice(private = true, locked = false), downloader.notice[downloader.received.single().address])
        Thread.sleep(300)
        assertEquals(emptyList<Download>(), onMain { browser.downloads.value })

        // Deleting its Profile closes it.
        runBlocking { profiles.activate(work.id) }
        await("work active") { browser.active.value?.profile?.id == work.id }
        onMain { browser.delete(personal) }
        await("personal gone") { browser.profiles.value.none { it.id == personal.id } }
        await("private tabs closed") { privateTabs.current(personal.id) == null }
    }

    @Test
    fun savingAPageAsPdfPutsItInDownloadsAndOnTheListExceptFromAPrivateTab() {
        TestServer(mapOf("/report" to "<title>Report</title><p>numbers</p>", "/secret" to "<title>Secret</title><p>hidden</p>")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            load(tab, server.url("/report"), "Report")
            val shown = active(browser).selected
            onMain { browser.savePageAsPdf(shown, tab) }
            await("saved", 30_000) { browser.pageFileSaved != null }
            assertEquals(SavedFileNotice(shown.id, "Report.pdf", saved = true), onMain { browser.pageFileSaved })
            val pdf = downloader.received.single()
            assertEquals("application/pdf", pdf.mimeType)
            assertEquals("%PDF", String(pdf.bytes.copyOf(4)))
            await("listed") { browser.downloads.value.size == 1 }
            val listed = onMain { browser.downloads.value.single() }
            assertEquals("Report.pdf" to server.url("/report"), listed.fileName to listed.url)
            assertEquals(false, listed.webFile)

            val (privateId, privateTab) = openPrivate(browser)
            load(privateTab, server.url("/secret"), "Secret")
            val privateSaved = active(browser).selected
            assertEquals(privateId, privateSaved.id)
            onMain {
                browser.dismissPageFileSaved()
                browser.savePageAsPdf(privateSaved, privateTab)
            }
            await("private saved", 30_000) { browser.pageFileSaved?.saved == true }
            assertEquals(2, downloader.received.size)
            assertEquals(FileNotice(private = true, locked = false), downloader.notice[downloader.received[1].address])
            Thread.sleep(300)
            assertEquals(1, onMain { browser.downloads.value.size })
        }
    }

    @Test
    fun aFailedDownloadIsRetriedInItsProfileFromWhereItStopped() {
        TestServer(mapOf("/report.txt" to "ranged:report.txt:0123456789")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            onMain { tab.load(server.url("/report.txt")) }
            await("offered") { tab.download != null }
            val request = onMain { tab.download!! }
            val shown = active(browser).selected
            onMain {
                browser.saveDownload(shown, tab, request)
                tab.dismissDownload(kept = true)
            }
            await("listed") { browser.downloads.value.size == 1 }
            val listed = onMain { browser.downloads.value.single() }
            assertTrue(listed.webFile)
            assertEquals("\"v1\"", listed.validator)

            // The connection dropped after 4 bytes.
            val file = listed.fileUri!!
            downloader.status[file] = DownloadStatus.Failed()
            downloader.partial[file] = 4
            val profile = active(browser).profile
            // The file written again still runs, so the retry waits on it.
            downloader.resumedStatus = DownloadStatus.Running(40, 100)
            // A second tap while the file is fetched again does nothing, and the row runs meanwhile.
            onMain {
                browser.retryDownload(profile, listed)
                browser.retryDownload(profile, listed)
            }
            assertEquals(DownloadStatus.Running(), runBlocking { browser.downloadStatuses(listOf(listed)) }[listed.id])
            // Once the file is written again, the row shows how far it got.
            await("resumed", 20_000) { downloader.resumed.isNotEmpty() }
            assertEquals(DownloadStatus.Running(40, 100), runBlocking { browser.downloadStatuses(listOf(listed)) }[listed.id])
            downloader.resumedStatus = null
            downloader.status[file] = DownloadStatus.Done(10)
            Thread.sleep(1_000)
            val (resumed, append, bytes) = downloader.resumed.single()
            assertEquals(file, resumed)
            assertTrue(append)
            assertEquals("456789", String(bytes))

            // A file a page made can't be fetched again: its page opens in a new Tab instead.
            onMain { browser.retryDownload(profile, listed.copy(webFile = false)) }
            await("opened behind") { browser.openedBehind?.url == listed.url }
        }
    }

    /** The cookie notice offer comes over a page once the person has reached a few, and goes for good once answered. */
    @Test
    fun theCookieOfferComesOverAPageAfterAFewPagesAndGoesOnceAnswered() {
        TestServer((1..BrowserState.COOKIE_BAR_AFTER_PAGES).associate { "/$it" to "<title>page $it</title>" }).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            assertTrue(onMain { browser.cookieOfferDue })
            for (page in 1..BrowserState.COOKIE_BAR_AFTER_PAGES) {
                assertFalse(onMain { browser.cookieBarDue })
                load(tab, server.url("/$page"), "page $page")
            }
            await("the bar is due") { browser.cookieBarDue }
            assertFalse("nothing changes before the answer", onMain { browser.settings.value.hideCookieNotices })
            onMain { browser.answerCookieOffer(true) }
            assertFalse(onMain { browser.cookieBarDue })
            assertTrue(onMain { browser.settings.value.hideCookieNotices })
            // A new run asks no more.
            assertFalse(newBrowser().cookieOfferDue)
        }
    }

    /**
     * The offer to turn on "Check for new versions" waits for a run after the cookie notice offer
     * was answered, or comes at once when there is no cookie offer, and goes for good once answered.
     */
    @Test
    fun theOfferToCheckForNewVersionsComesOnceAfterTheCookieOffer() {
        val first = newBrowser()
        assertFalse("asked in the same run as the cookie offer", onMain { first.updateOfferDue(cookieOfferMade = true) })
        assertTrue("without a cookie offer it comes at once", onMain { first.updateOfferDue(cookieOfferMade = false) })
        onMain { first.answerCookieOffer(false) }
        assertFalse("still the same run", onMain { first.updateOfferDue(cookieOfferMade = true) })

        val next = newBrowser()
        assertTrue(onMain { next.updateOfferDue(cookieOfferMade = true) })
        assertFalse("over a page only after a few pages", onMain { next.updateBarDue(cookieOfferMade = true) })
        onMain { next.answerUpdateOffer(check = true) }
        assertTrue(onMain { next.settings.value.checkForUpdates })
        assertFalse(onMain { next.updateOfferDue(cookieOfferMade = true) })
        assertFalse("a new run asks no more", newBrowser().updateOfferDue(cookieOfferMade = false))
    }

    /** Setting "Hide cookie notices" in Settings, either way, leaves the offer nothing to ask. */
    @Test
    fun settingHideCookieNoticesEndsTheOffer() {
        val browser = newBrowser()
        assertTrue(onMain { browser.cookieOfferDue })
        onMain { browser.updateSettings { it.copy(hideCookieNotices = true) } }
        await("the offer is gone") { !browser.cookieOfferDue }
        onMain { browser.updateSettings { it.copy(hideCookieNotices = false) } }
        assertFalse(newBrowser().cookieOfferDue)
    }

    /** The bar that says nothing saves a sign-in shows once ever, and keeps no site. */
    @Test
    fun theSignInNoticeShowsOnceEver() {
        val browser = newBrowser()
        assertFalse(onMain { browser.signInNotice })
        onMain { browser.signedInWithoutManager() }
        assertTrue(onMain { browser.signInNotice })
        onMain { browser.dismissSignInNotice() }
        onMain { browser.signedInWithoutManager() }
        assertFalse("shown twice", onMain { browser.signInNotice })
        val again = newBrowser()
        onMain { again.signedInWithoutManager() }
        assertFalse("shown again in a new run", onMain { again.signInNotice })
        // What it keeps is one flag, no site.
        val kept = context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE).all.filterKeys { "sign_in" in it }
        assertEquals(mapOf("sign_in_notice_shown" to true), kept)
    }

    /**
     * A shown page that failed for want of a connection loads again once the device is online,
     * as Chrome's does. One that failed while online, here a refused connection, waits for "Try
     * again".
     */
    @Test
    fun aPageThatFailedOfflineLoadsAgainOnceTheDeviceIsOnline() {
        val gone = TestServer(emptyMap(), loopback = true)
        val port = android.net.Uri.parse(gone.url("/")).port
        val address = gone.url("/back")
        gone.close()
        val before = app.jrny.browser.tab.ErrorPages.online
        try {
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            for (offline in listOf(false, true)) {
                app.jrny.browser.tab.ErrorPages.online = { !offline }
                val kind = if (offline) app.jrny.browser.tab.ErrorPages.Kind.Offline else app.jrny.browser.tab.ErrorPages.Kind.Refused
                onMain { tab.load(address) }
                await("failed as $kind", 30_000) { tab.loadError == kind && !tab.isLoading }
                TestServer(mapOf("/back" to "<title>back</title>"), loopback = true, port = port).use { server ->
                    onMain { browser.networkReturned() }
                    if (offline) {
                        await("loaded again", 30_000) { !tab.isLoading && tab.title == "back" }
                    } else {
                        Thread.sleep(2_000)
                        assertEquals(emptyList<Pair<String, String>>(), server.requests.toList())
                    }
                }
            }
        } finally {
            app.jrny.browser.tab.ErrorPages.online = before
        }
    }

    @Test
    fun aDownloadABrokenConnectionStoppedGoesOnOnceTheDeviceIsOnlineAgain() {
        TestServer(mapOf("/report.txt" to "ranged:report.txt:0123456789", "/paused.txt" to "ranged:paused.txt:0123456789")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            fun listed(path: String): Download {
                onMain { tab.load(server.url(path)) }
                await("offered $path") { tab.download != null }
                val request = onMain { tab.download!! }
                val shown = active(browser).selected
                onMain {
                    browser.saveDownload(shown, tab, request)
                    tab.dismissDownload(kept = true)
                }
                await("listed $path") { browser.downloads.value.any { it.url == server.url(path) } }
                return onMain { browser.downloads.value.first { it.url == server.url(path) } }
            }
            val broken = listed("/report.txt")
            val paused = listed("/paused.txt")
            downloader.status[broken.fileUri!!] = DownloadStatus.Failed(Failure.Network)
            downloader.partial[broken.fileUri!!] = 4
            downloader.status[paused.fileUri!!] = DownloadStatus.Failed(Failure.Paused)

            val retriedBefore = onMain { browser.downloadsRetried }
            onMain { browser.networkReturned() }
            await("resumed", 20_000) { downloader.resumed.isNotEmpty() }
            Thread.sleep(1_000)
            // An open Downloads list learns of it, so it shows the file running again.
            assertEquals(retriedBefore + 1, onMain { browser.downloadsRetried })
            // Only the one the connection stopped, from where it stopped. A paused one waits for the person.
            assertEquals(listOf(broken.fileUri to "456789"), downloader.resumed.map { it.first to String(it.third) })

            // Each goes on by itself only a few times.
            repeat(BrowserState.MAX_AUTO_RESUMES) {
                downloader.status[broken.fileUri!!] = DownloadStatus.Failed(Failure.Network)
                val before = downloader.resumed.size
                onMain { browser.networkReturned() }
                val deadline = System.currentTimeMillis() + 5_000
                while (downloader.resumed.size == before && System.currentTimeMillis() < deadline) Thread.sleep(100)
            }
            assertEquals(BrowserState.MAX_AUTO_RESUMES, downloader.resumed.size)
        }
    }

    /**
     * A file that waited for the network goes on by itself once it is back while the window shows
     * another Profile, and also when Android ended the app meanwhile: the new process finds the
     * address in the preferences file, and the app's services fetch it with no window. A file of
     * a Profile whose lock is on waits for the person's Retry (SPEC, "Browsing features").
     */
    @Test
    fun aWaitingFileGoesOnInAProfileNoWindowShowsAndAfterTheProcessEnded() {
        TestServer(mapOf("/work.txt" to "ranged:work.txt:0123456789", "/bank.txt" to "ranged:bank.txt:0123456789")).use { server ->
            val (personal, work) = personalAndWork()
            val bank = runBlocking { profiles.create("Bank", ProfileColor.Teal, ProfileIcon.Build, locked = true).also { profiles.activate(personal.id) } }
            val browser = newBrowser()
            await("Personal shown") { browser.active.value?.profile?.id == personal.id }
            val services = BrowserServices(context, repositories, downloader, privateTabs, settings, linkWrappers, suggestions, siteIcons, scope = servicesScope)
            val files = listOf(work to "work.txt", bank to "bank.txt").map { (profile, name) ->
                val file = "content://test/$name"
                runBlocking { repositories.downloads.addSaved(profile.id, file, DownloadRequest(server.url("/$name"), name, "text/plain", 10, validator = "\"v1\"")) }
                downloader.status[file] = DownloadStatus.Failed(Failure.Network)
                downloader.partial[file] = 4
                file
            }
            val kept = context.getSharedPreferences("download_waits", Context.MODE_PRIVATE)
            val before = DownloadWaits.elsewhere
            try {
                DownloadWaits.reset()
                DownloadWaits.elsewhere = services::goOnWaiting
                files.forEach { DownloadWaits.wait(context, it) }
                // Android ends the app: what the process held is gone, the preferences file stays.
                DownloadWaits.reset()
                DownloadWaits.restore(context)
                DownloadWaits.networkReturned()
                await("Work's file went on", 20_000) { downloader.resumed.isNotEmpty() }
                Thread.sleep(1_000)
                assertEquals(listOf(files[0] to "456789"), downloader.resumed.map { it.first to String(it.third) })
                // The locked Profile's file no longer waits by itself: its notification's Retry asks for the lock.
                await("the locked file forgotten") { !kept.contains(files[1]) }
            } finally {
                DownloadWaits.elsewhere = before
                files.forEach { DownloadWaits.forget(context, it) }
                DownloadWaits.reset()
            }
        }
    }

    /**
     * A file the app's services fetch again in the background is fetched once: Retry on its
     * notification or row while that runs, or once it is written, appends nothing a second time.
     */
    @Test
    fun aFileFetchedInTheBackgroundIsNotFetchedAgainByRetry() {
        TestServer(mapOf("/work.txt" to "ranged:work.txt:0123456789")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            await("Personal shown") { browser.active.value?.profile?.id == personal.id }
            val services = BrowserServices(context, repositories, downloader, privateTabs, settings, linkWrappers, suggestions, siteIcons, scope = servicesScope)
            val file = "content://test/work.txt"
            runBlocking { repositories.downloads.addSaved(work.id, file, DownloadRequest(server.url("/work.txt"), "work.txt", "text/plain", 10, validator = "\"v1\"")) }
            downloader.status[file] = DownloadStatus.Failed(Failure.Network)
            downloader.partial[file] = 4
            // The background's fetch is still writing when Retry comes.
            downloader.resumedStatus = DownloadStatus.Running(6, 10)
            try {
                onMain { services.goOnWaiting(setOf(file)) }
                await("went on in the background", 20_000) { downloader.resumed.isNotEmpty() }
                onMain { browser.retrySaved(file) }
                await("Work shown") { browser.active.value?.profile?.id == work.id }
                Thread.sleep(3_000)
                assertEquals(1, downloader.resumed.size)
                // Written whole: a Retry that comes late fetches nothing either.
                downloader.resumedStatus = null
                downloader.status[file] = DownloadStatus.Done(10)
                Thread.sleep(1_000)
                val shown = active(browser).profile
                onMain { browser.retryDownload(shown, browser.downloads.value.single()) }
                Thread.sleep(3_000)
                assertEquals(1, downloader.resumed.size)
                assertNull(onMain { browser.openedBehind })
            } finally {
                downloader.resumedStatus = null
                DownloadWaits.forget(context, file)
            }
        }
    }

    @Test
    fun retryOnTheNotificationTriesTheListedFileAgainInItsProfile() {
        TestServer(mapOf("/report.txt" to "ranged:report.txt:0123456789")).use { server ->
            val browser = newBrowser()
            show(browser, active(browser).selected.id)
            val profile = active(browser).profile
            runBlocking { repositories.downloads.addSaved(profile.id, "content://test/report.txt", DownloadRequest(server.url("/report.txt"), "report.txt", "text/plain", 10, validator = "\"v1\"")) }
            await("listed") { browser.downloads.value.size == 1 }
            downloader.status["content://test/report.txt"] = DownloadStatus.Failed(Failure.Network)
            downloader.partial["content://test/report.txt"] = 4
            // A file no list holds is nothing to retry.
            onMain { browser.retrySaved("content://test/other.txt") }
            onMain { browser.retrySaved("content://test/report.txt") }
            await("resumed", 20_000) { downloader.resumed.isNotEmpty() }
            assertEquals(listOf("content://test/report.txt" to "456789"), downloader.resumed.map { it.first to String(it.third) })
        }
    }

    @Test
    fun retryOnTheNotificationOfAFileOfAProfileNotShownShowsThatProfileAndTriesIt() {
        TestServer(mapOf("/work.txt" to "ranged:work.txt:0123456789")).use { server ->
            val browser = newBrowser()
            show(browser, active(browser).selected.id)
            val personal = active(browser).profile
            val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).also { profiles.activate(personal.id) } }
            await("Personal shown") { browser.active.value?.profile?.id == personal.id && browser.profiles.value.size == 2 }
            Thread.sleep(500)
            assertEquals(personal.id, onMain { browser.active.value!!.profile.id })
            runBlocking { repositories.downloads.addSaved(work.id, "content://test/work.txt", DownloadRequest(server.url("/work.txt"), "work.txt", "text/plain", 10, validator = "\"v1\"")) }
            downloader.status["content://test/work.txt"] = DownloadStatus.Failed(Failure.Network)
            downloader.partial["content://test/work.txt"] = 4
            onMain { browser.retrySaved("content://test/work.txt") }
            // The file is fetched only while its Profile is shown, so Retry shows it.
            await("Work shown") { browser.active.value?.profile?.id == work.id }
            await("resumed", 20_000) { downloader.resumed.isNotEmpty() }
            assertEquals(listOf("content://test/work.txt" to "456789"), downloader.resumed.map { it.first to String(it.third) })
        }
    }

    @Test
    fun aRetryThatCantReachTheSiteOrGoesOnByItselfOpensNoTab() {
        TestServer(mapOf("/page.html" to "<title>a page</title>")).use { server ->
            val browser = newBrowser()
            show(browser, active(browser).selected.id)
            val profile = active(browser).profile
            // A port nothing listens on, as for a device that is offline.
            val closed = java.net.ServerSocket(0).use { "http://127.0.0.1:${it.localPort}/big.iso" }
            fun listed(url: String, name: String): Download {
                runBlocking { repositories.downloads.addSaved(profile.id, "content://test/$name", DownloadRequest(url, name, "application/octet-stream", 10)) }
                await("listed $name") { browser.downloads.value.any { it.fileName == name } }
                return onMain { browser.downloads.value.first { it.fileName == name } }.also {
                    downloader.status[it.fileUri!!] = DownloadStatus.Failed(Failure.Network)
                    downloader.partial[it.fileUri!!] = 4
                }
            }
            val offline = listed(closed, "big.iso")
            val tabsBefore = active(browser).tabs.size

            // Retry with no connection: the row stays failed for the network, and no Tab opens.
            val retried = onMain { browser.downloadsRetried }
            onMain { browser.retryDownload(profile, offline) }
            await("retried", 20_000) { browser.downloadsRetried == retried + 1 && runBlocking { browser.downloadStatuses(listOf(offline)) }[offline.id] == DownloadStatus.Failed(Failure.Network) }
            Thread.sleep(1_000)
            assertNull(onMain { browser.openedBehind })
            assertEquals(tabsBefore, active(browser).tabs.size)

            // The site answers with a page now, twice, as the network comes and goes: still no Tab without a tap.
            onMain { browser.removeDownload(offline) }
            val page = listed(server.url("/page.html"), "page.iso")
            repeat(2) {
                val asked = server.requests.count { it.first == "/page.html" }
                onMain { browser.networkReturned() }
                await("asked again", 20_000) { server.requests.count { it.first == "/page.html" } > asked }
                await("ended", 20_000) { runBlocking { browser.downloadStatuses(listOf(page)) }[page.id] == DownloadStatus.Failed(Failure.Network) }
            }
            assertNull(onMain { browser.openedBehind })
            assertEquals(tabsBefore, active(browser).tabs.size)
            assertEquals(emptyList<Any>(), downloader.resumed.toList())

            // A tap on it opens its address in a new Tab, where the site can offer the file anew.
            onMain { browser.retryDownload(profile, page) }
            await("opened behind", 20_000) { browser.openedBehind?.url == page.url }
        }
    }

    @Test
    fun aFinishedDownloadsFileCanBeDeletedWithItsRow() {
        TestServer(mapOf("/report.txt" to "download:report.txt:0123456789")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            onMain { tab.load(server.url("/report.txt")) }
            await("offered") { tab.download != null }
            val shown = active(browser).selected
            onMain {
                browser.saveDownload(shown, tab, tab.download!!)
                tab.dismissDownload(kept = true)
            }
            await("listed") { browser.downloads.value.size == 1 }
            val listed = onMain { browser.downloads.value.single() }
            downloader.canDelete = false
            assertFalse(runBlocking { browser.deleteDownload(listed) })
            assertEquals(1, onMain { browser.downloads.value.size })
            downloader.canDelete = true
            assertTrue(runBlocking { browser.deleteDownload(listed) })
            assertEquals(listOf(listed.fileUri), downloader.deleted)
            await("its row gone") { browser.downloads.value.isEmpty() }
        }
    }

    @Test
    fun suggestionsArePagesOfTheProfileThenSearchesFromTheChosenEngine() {
        val browser = newBrowser()
        val personal = active(browser).profile
        runBlocking {
            repositories.bookmarks.add(personal.id, "https://kotlinlang.org/", "Kotlin")
            repositories.history.record(personal.id, "https://example.com/kotlin-news")
            repositories.history.record(personal.id, "https://example.com/other")
        }
        await("loaded") { browser.bookmarks.value.size == 1 && browser.visits.value.size == 2 }
        onMain { browser.updateSettings { it.copy(searchEngine = SearchEngine.DuckDuckGo) } }
        val tab = active(browser).selected

        val offered = runBlocking { browser.suggest(tab, " kotlin ") }
        assertEquals(
            listOf(
                Suggestion("Kotlin", "https://kotlinlang.org/", Suggestion.Kind.Bookmark),
                Suggestion("https://example.com/kotlin-news", "https://example.com/kotlin-news", Suggestion.Kind.History),
                Suggestion("kotlin one", null, Suggestion.Kind.Search),
                Suggestion("kotlin two", null, Suggestion.Kind.Search),
            ),
            offered,
        )
        assertEquals(listOf(SearchEngine.DuckDuckGo to "kotlin"), asked.toList())
    }

    @Test
    fun aNameGoSearchesForIsOfferedAsASiteAndOpensOnceVisited() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val tab = active(browser).selected
        val search = Suggestion("wiki.acme", null, Suggestion.Kind.Search)
        val site = Suggestion("wiki.acme", "http://wiki.acme", Suggestion.Kind.Site)

        // Unknown: the search first, the site after it, and the name goes to no search engine.
        assertEquals(listOf(search, site), runBlocking { browser.suggest(tab, "wiki.acme") })
        assertTrue(asked.isEmpty())
        assertFalse(runBlocking { browser.visitedSite(tab, "http://wiki.acme") })

        // Visited over https: the site comes first, and Go opens it.
        runBlocking { repositories.history.record(personal.id, "https://wiki.acme/start") }
        await("visited") { browser.visits.value.size == 1 }
        assertEquals(site, runBlocking { browser.suggest(tab, "wiki.acme") }.first())
        assertTrue(runBlocking { browser.visitedSite(tab, "http://wiki.acme") })
        // A site that only starts the same is not the one visited.
        assertFalse(runBlocking { browser.visitedSite(tab, "http://wiki.acm") })

        // A Private Tab draws on no history.
        openPrivate(browser)
        assertFalse(runBlocking { browser.visitedSite(active(browser).selected, "http://wiki.acme") })
    }

    @Test
    fun pagesAreShownBeforeTheSearchEngineAnswers() {
        val browser = newBrowser()
        val personal = active(browser).profile
        runBlocking { repositories.history.record(personal.id, "https://example.com/kotlin-news") }
        await("loaded") { browser.visits.value.size == 1 }
        val tab = active(browser).selected
        val answer = kotlinx.coroutines.CompletableDeferred<Unit>()
        engineAnswers = answer
        val shown = java.util.concurrent.LinkedBlockingQueue<List<Suggestion>>()
        val background = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val history = Suggestion("https://example.com/kotlin-news", "https://example.com/kotlin-news", Suggestion.Kind.History)

        val offered = background.async { browser.suggest(tab, "kotlin") { shown += it } }
        assertEquals(listOf(history), shown.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(offered.isCompleted)
        answer.complete(Unit)
        assertEquals(
            listOf(history, Suggestion("kotlin one", null, Suggestion.Kind.Search), Suggestion("kotlin two", null, Suggestion.Kind.Search)),
            runBlocking { offered.await() },
        )

        // A keyword's own search is shown before its engine answers too.
        val searx = app.jrny.browser.settings.CustomSearch.of("https://searx.example.org/search?q=%s", "sx", "https://searx.example.org/ac?q=%s")!!
        onMain { browser.updateSettings { it.copy(customSearches = listOf(searx)) } }
        val again = kotlinx.coroutines.CompletableDeferred<Unit>()
        engineAnswers = again
        val keyed = background.async { browser.suggest(tab, "sx weather") { shown += it } }
        assertEquals(listOf(Suggestion("weather", null, Suggestion.Kind.Search, engine = searx)), shown.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(keyed.isCompleted)
        again.complete(Unit)
        assertEquals(3, runBlocking { keyed.await() }.size)
    }

    @Test
    fun openTabsAreOfferedFirstAndSwitchingFromAnEmptyTabClosesIt() {
        val browser = newBrowser()
        val personal = active(browser).profile
        val invoice = runBlocking {
            tabs.open(firstWindow(personal.id), "https://billing.example.com/invoices/42").also { tabs.savePage(it, "https://billing.example.com/invoices/42", "Invoice 42") }
        }
        runBlocking { repositories.history.record(personal.id, "https://billing.example.com/invoices/42") }
        val empty = runBlocking { tabs.open(firstWindow(personal.id)) }
        show(browser, empty)
        openPrivate(browser)
        val private = active(browser).selected
        await("pages loaded") { browser.active.value?.tabs.orEmpty().any { it.id == invoice && it.title == "Invoice 42" } }

        // A Private Tab offers nothing; and from a normal one, no Private Tab is offered.
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(private, "invoice") })
        val from = active(browser).tabs.single { it.id == empty }
        val offered = runBlocking { browser.suggest(from, "invoice") }.filter { it.kind != Suggestion.Kind.Search }
        // The open Tab, and not its page a second time from the history.
        assertEquals(listOf(Suggestion("Invoice 42", "https://billing.example.com/invoices/42", Suggestion.Kind.OpenTab, invoice)), offered)

        onMain { browser.selectTab(personal, empty) }
        await("empty tab shown") { browser.active.value?.selected?.id == empty }
        val shown = active(browser).selected
        onMain { browser.switchToTab(personal, shown, invoice) }
        await("switched") { browser.active.value?.selected?.id == invoice }
        await("empty tab closed") { browser.active.value?.tabs?.none { it.id == empty } == true }
    }

    @Test
    fun whatIsTypedGoesToTheSearchEngineOnlyWhenItMay() {
        val browser = newBrowser()
        show(browser, active(browser).selected.id)
        val tab = active(browser).selected

        // An address, or text shaped like credentials, is never sent.
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "https://bank.example/account?token=abc") })
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "user:secret@example.com") })
        // Nor is a password typed before its "@", at a pause in typing.
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "admin:hunter2") })
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "   ") })

        // Nothing is sent from a Private Tab.
        openPrivate(browser)
        val private = active(browser).selected
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(private, "private search") })

        // Nothing is sent with the setting off.
        onMain { browser.updateSettings { it.copy(suggestions = false) } }
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "weather") })
        assertEquals(emptyList<Pair<SearchChoice, String>>(), asked.toList())

        onMain { browser.updateSettings { it.copy(suggestions = true) } }
        assertEquals(2, runBlocking { browser.suggest(tab, "weather") }.size)
        assertEquals(listOf(SearchEngine.Google to "weather"), asked.toList())

        // Nor to the person's own search engine, which is asked for no suggestions.
        onMain { browser.updateSettings { it.copy(searchEngine = app.jrny.browser.settings.CustomSearch.parse("https://kagi.com/search?q=%s")!!) } }
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "weather") })
        assertEquals(1, asked.size)

        // A keyword asks only its engine, for the rest, and only one of their own that has a suggestions address.
        val searx = app.jrny.browser.settings.CustomSearch.of("https://searx.example.org/search?q=%s", "sx", "https://searx.example.org/ac?q=%s")!!
        val kagi = app.jrny.browser.settings.CustomSearch.of("https://kagi.com/search?q=%s", "k")!!
        onMain { browser.updateSettings { it.copy(searchEngine = SearchEngine.Google, customSearches = listOf(searx, kagi)) } }
        val keyed = runBlocking { browser.suggest(tab, "sx  weather ") }
        assertEquals(searx to "weather", asked.last())
        assertEquals(Suggestion("weather", null, Suggestion.Kind.Search, engine = searx), keyed.first())
        assertTrue(keyed.size > 1 && keyed.all { it.engine == searx && it.kind == Suggestion.Kind.Search })
        assertEquals(listOf(Suggestion("weather", null, Suggestion.Kind.Search, engine = kagi)), runBlocking { browser.suggest(tab, "k weather") })
        assertEquals(2, asked.size)
        // Text shaped like credentials after a keyword goes nowhere, and isn't offered as a search.
        assertEquals(emptyList<Suggestion>(), runBlocking { browser.suggest(tab, "sx user:secret@example.com") })
        // Text an "@" could turn into credentials is offered as the search Go makes, and isn't sent.
        assertEquals(listOf(Suggestion("admin:hunter2", null, Suggestion.Kind.Search, engine = searx)), runBlocking { browser.suggest(tab, "sx admin:hunter2") })
        assertEquals(2, asked.size)
    }

    @Test
    fun safeBrowsingFollowsTheSettingAlsoForPagesAlreadyOpen() {
        val browser = newBrowser()
        show(browser, active(browser).selected.id)
        assertTrue(onMain { Engine.safeBrowsing(context) })
        assertEquals(listOf(true, true), googleListUpdates())
        onMain { browser.updateSettings { it.copy(safeBrowsing = false) } }
        await("off for every page") { !Engine.safeBrowsing(context) }
        // Off, nothing reaches Google: its lists stop downloading too. Mozilla's list of harmful
        // extensions, from Remote Settings, stays on.
        assertEquals(org.mozilla.geckoview.ContentBlocking.SafeBrowsing.HARMFULADDON, onMain { Engine.runtime(context).settings.contentBlocking.safeBrowsingCategories })
        assertEquals(listOf(false, false), googleListUpdates())
        onMain { browser.updateSettings { it.copy(safeBrowsing = true) } }
        await("on again") { Engine.safeBrowsing(context) }
        assertEquals(listOf(true, true), googleListUpdates())
    }

    @androidx.annotation.OptIn(markerClass = [org.mozilla.geckoview.ExperimentalGeckoViewApi::class])
    private fun googleListUpdates(): List<Any?> = Engine.GOOGLE_LIST_UPDATES.map { name ->
        onMain { org.mozilla.geckoview.GeckoPreferenceController.getGeckoPref(name) }.poll(10_000)?.value
    }

    @Test
    fun closingTheShownTabShowsAnotherAndFreesItsSession() {
        val browser = newBrowser()
        val personal = active(browser).profile.id
        val keep = runBlocking { tabs.open(firstWindow(personal)) }
        show(browser, keep)
        val close = runBlocking { tabs.open(firstWindow(personal)) }
        show(browser, close)

        onMain { browser.closeTab(close) }
        await("closed") { browser.active.value?.tabs?.none { it.id == close } == true }
        assertEquals(keep, active(browser).selected.id)
        show(browser, keep)
        assertFalse(onMain { browser.isLive(close) })
    }

    /** A page on 127.0.0.1, a secure origin, that asks for the camera and puts the answer in its title. */
    private val askForCamera =
        "<title>asking</title><script>navigator.mediaDevices.getUserMedia({video:true})" +
            ".then(function(s){s.getTracks().forEach(function(t){t.stop()});document.title='granted'}," +
            "function(e){document.title='denied'})</script>"

    @Test
    fun aSiteTheProfileBlockedIsRefusedWithoutAskingAndAnAllowedOneSkipsTheQuestion() {
        // Android's own prompt is a system dialog a test can't answer, so the app already has the camera.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.CAMERA)
        TestServer(mapOf("/cam" to askForCamera), loopback = true).use { server ->
            val url = server.url("/cam")
            val origin = app.jrny.browser.site.SiteOrigin.of(url)!!
            val browser = newBrowser()
            val profile = active(browser).profile
            val tab = show(browser, active(browser).selected.id)

            runBlocking { repositories.siteSettings.set(profile.id, origin, app.jrny.browser.site.SiteSetting.Camera, false) }
            load(tab, url, "denied")
            assertEquals(null, onMain { tab.permissionAsk })

            // Allowed: the window only has Android's permission left to check.
            runBlocking { repositories.siteSettings.set(profile.id, origin, app.jrny.browser.site.SiteSetting.Camera, true) }
            onMain { tab.load(url) }
            await("decided ask") { tab.permissionAsk?.decided == true }
            onMain { tab.permissionAsk!!.grant() }
            await("granted") { tab.title == "granted" }
        }
    }

    /** "Always allow" in one Profile is that Profile's: the same site in another Profile asks again (SPEC, "Site permissions and Site settings"). */
    @Test
    fun aSiteAllowedInOneProfileStillAsksInAnother() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.CAMERA)
        TestServer(mapOf("/cam" to askForCamera), loopback = true).use { server ->
            val url = server.url("/cam")
            val origin = app.jrny.browser.site.SiteOrigin.of(url)!!
            val (personal, work) = personalAndWork()
            runBlocking { repositories.siteSettings.set(personal.id, origin, app.jrny.browser.site.SiteSetting.Camera, true) }
            val browser = newBrowser()
            runBlocking { profiles.activate(work.id) }
            await("work active") { browser.active.value?.profile?.id == work.id }
            val tab = show(browser, active(browser).selected.id)
            onMain { tab.load(url) }
            await("asked") { tab.permissionAsk != null }
            assertFalse("Work took Personal's answer", onMain { tab.permissionAsk!!.decided })
            onMain { tab.permissionAsk!!.deny() }
            await("denied") { tab.title == "denied" }
        }
    }

    /**
     * A site's sign-in asked while its Tab is behind another waits for the Tab, and shows once it is
     * shown, as in Firefox and Chrome. "Open in new Tab" opens a Tab that loads only once shown, and
     * a Tab left behind while its page loads keeps the ask.
     */
    @Test
    fun aSignInAskedBehindAnotherTabShowsOnceTheTabDoes() {
        TestServer(mapOf("/secret" to "auth:ana:s3cret:<title>secret</title>", "/plain" to "<title>plain</title>")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val first = active(browser).selected
            val shown = show(browser, first.id)
            load(shown, server.url("/plain"), "plain")

            // Opened behind from the link menu.
            onMain { browser.openInNewTab(first, server.url("/secret")) }
            await("opened behind") { browser.active.value?.tabs?.size == 2 }
            val behind = active(browser).tabs.single { it.id != first.id }
            assertEquals(first.id, active(browser).selected.id)
            onMain { browser.selectTab(profile, behind.id) }
            val tab = show(browser, behind.id)
            await("the sign-in once shown") { tab.httpAuth != null }
            onMain { tab.httpAuth!!.cancel() }

            // Asked while the Tab is behind another.
            onMain { browser.selectTab(profile, first.id) }
            show(browser, first.id)
            onMain { tab.load(server.url("/secret")) }
            await("asked behind") { tab.httpAuth != null }
            onMain { browser.selectTab(profile, behind.id) }
            show(browser, behind.id)
            assertTrue("the sign-in went while the Tab was behind", onMain { tab.httpAuth != null })
        }
    }

    @Test
    fun aDialogAskedBehindAnotherTabShowsOnceTheTabDoes() {
        // A page that asks a question a moment after it loads, as a mail app asks "Stay signed in?".
        TestServer(mapOf("/ask" to "<title>ask</title><script>setTimeout(() => { document.title = confirm('Stay signed in?') ? 'stayed' : 'left' }, 1500)</script>", "/plain" to "<title>plain</title>")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val first = active(browser).selected
            val shown = show(browser, first.id)
            load(shown, server.url("/plain"), "plain")
            onMain { browser.openInNewTab(first, server.url("/plain")) }
            await("opened behind") { browser.active.value?.tabs?.size == 2 }
            val behind = active(browser).tabs.single { it.id != first.id }
            onMain { browser.selectTab(profile, behind.id) }
            val tab = show(browser, behind.id)
            load(tab, server.url("/ask"), "ask")
            // The Tab goes behind another before its page asks.
            onMain { browser.selectTab(profile, first.id) }
            show(browser, first.id)
            await("asked behind") { tab.prompt != null }
            assertEquals("ask", onMain { tab.title })
            onMain { browser.selectTab(profile, behind.id) }
            show(browser, behind.id)
            assertTrue("the question went while the Tab was behind", onMain { tab.prompt != null })
        }
    }

    @Test
    fun aTabThatIsntOnScreenCantAsk() {
        TestServer(mapOf("/cam" to askForCamera), loopback = true).use { server ->
            val browser = newBrowser()
            val first = active(browser).selected
            val hidden = show(browser, first.id)
            // Another Tab goes on screen; the first stays live but hidden.
            val profile = active(browser).profile
            onMain { browser.openTab(profile) }
            await("second tab") { browser.active.value?.selected?.id != first.id }
            show(browser, active(browser).selected.id)

            load(hidden, server.url("/cam"), "denied")
            assertEquals(null, onMain { hidden.permissionAsk })
        }
    }


    @Test
    fun aLinkForAnotherAppThatNobodyTappedWaitsForOpen() {
        val browser = newBrowser()
        val tab = show(browser, active(browser).selected.id)
        val start = TestPages.page("<title>start</title><script>setTimeout(function(){location.href='tel:+15550100'},0)</script>")
        onMain { tab.load(start) }
        await("handoff offered") { tab.handoff != null }
        assertEquals("tel", onMain { tab.handoff!!.scheme })
        // The page stays where it was.
        assertEquals(start, onMain { tab.url })
    }

    @Test
    fun anIntentLinkForAWebPageLoadsInTheTab() {
        TestServer(mapOf("/target" to "<title>target</title>")).use { server ->
            val browser = newBrowser()
            val tab = show(browser, active(browser).selected.id)
            val target = server.url("/target")
            val hostAndPath = target.removePrefix("http://")
            val start = TestPages.page("<title>start</title><script>setTimeout(function(){location.href='intent://$hostAndPath#Intent;scheme=http;end'},0)</script>")
            onMain { tab.load(start) }
            await("target loaded") { tab.title == "target" }
            assertEquals(null, onMain { tab.handoff })
        }
    }

    @Test
    fun anIntentLinkThatNamesOkapiLoadsInThePrivateTab() {
        TestServer(mapOf("/target" to "<title>target</title>")).use { server ->
            val browser = newBrowser()
            val (id, tab) = openPrivate(browser)
            val count = active(browser).tabs.size
            val hostAndPath = server.url("/target").removePrefix("http://")
            val okapi = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            val start = TestPages.page("<title>start</title><script>setTimeout(function(){location.href='intent://$hostAndPath#Intent;scheme=http;package=$okapi;end'},0)</script>")
            onMain { tab.load(start) }
            await("target loaded") { tab.title == "target" }
            assertEquals(null, onMain { tab.handoff })
            assertEquals(count, active(browser).tabs.size)
            assertTrue(active(browser).tabs.single { it.id == id }.isPrivate)
        }
    }

    @Test
    fun openInNewTabKeepsTheShownTabShown() {
        val browser = newBrowser()
        val first = active(browser).selected
        show(browser, first.id)
        onMain { browser.openInNewTab(first, "https://example.com/next") }
        await("opened behind") { browser.active.value?.tabs?.any { it.url == "https://example.com/next" } == true }
        assertEquals(first.id, active(browser).selected.id)
        assertEquals("https://example.com/next", onMain { browser.openedBehind?.url })
    }

    @Test
    fun aDataImageSavedFromThePageIsDecodedAndListedInItsProfile() {
        val browser = newBrowser()
        val shown = active(browser).selected
        val tab = show(browser, shown.id)
        val request = DownloadRequest("data:text/csv;base64,YSxiCjEsMgo=", "table.csv", "text/csv", -1, source = DownloadSource.FromPage)
        onMain { browser.saveDownload(shown, tab, request) }
        await("saved") { browser.pageFileSaved == SavedFileNotice(shown.id, "table.csv", saved = true) }
        assertEquals("a,b\n1,2\n", String(downloader.saved.values.single().second))
        await("listed") { browser.downloads.value.size == 1 }
        val listed = onMain { browser.downloads.value.single() }
        assertEquals("table.csv", listed.fileName)
        assertTrue(listed.fileUri != null)
    }

    @Test
    fun aFileThePageMakesIsOfferedWithItsNameAndSavedOnceThePersonAgrees() {
        // The page makes a file, offers it, and drops its own address for it a moment later, as
        // file-saving scripts do.
        val maker = "<title>maker</title><a id=a download='notes.txt'>save</a><script>" +
            "var u=URL.createObjectURL(new Blob(['hello from the page'],{type:'text/plain'}));" +
            "var a=document.getElementById('a');a.href=u;a.click();setTimeout(function(){URL.revokeObjectURL(u)},1000)</script>"
        TestServer(mapOf("/maker" to maker)).use { server ->
            val browser = newBrowser()
            val shown = active(browser).selected
            val tab = show(browser, shown.id)
            onMain { tab.load(server.url("/maker")) }
            await("offered") { tab.download != null }
            // The link names the file.
            await("named") { tab.download?.fileName == "notes.txt" }
            val request = onMain { tab.download!! }
            assertTrue(request.savedInBackground)
            // Long after the page dropped its address, the person agrees.
            Thread.sleep(2000)
            assertTrue(downloader.received.isEmpty())
            onMain {
                browser.saveDownload(shown, tab, request)
                tab.dismissDownload(kept = true)
            }
            await("saved") { downloader.received.size == 1 }
            assertEquals("hello from the page", String(downloader.received.single().bytes))
            // It is listed under the page that made it.
            await("listed") { browser.downloads.value.size == 1 }
            assertEquals(server.url("/maker"), onMain { browser.downloads.value.single().url })
        }
    }

    @Test
    fun aClosedTabCanBeOpenedAgainInItsPlace() {
        TestServer(mapOf("/first" to "<title>first</title>", "/second" to "<title>second</title>")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val first = active(browser).selected
            load(show(browser, first.id), server.url("/first"), "first")
            onMain { browser.openTab(profile) }
            await("second tab") { browser.active.value?.tabs?.size == 2 }
            val second = active(browser).selected
            load(show(browser, second.id), server.url("/second"), "second")
            awaitSaved(browser, first.id, server.url("/first"), "first")

            onMain { browser.closeTab(first.id) }
            await("undo offered") { browser.justClosed.singleOrNull()?.tabId == first.id }
            await("listed") { browser.recentlyClosed.value?.second.orEmpty().size == 1 }
            // The Tab list hears of the close after Undo is offered: until it does, the old list,
            // which still has the Tab, would pass for it being back.
            await("closed") { browser.active.value?.tabs?.none { it.id == first.id } == true }
            onMain { browser.undoClose() }
            await("back in its place") { browser.active.value?.tabs?.firstOrNull()?.id == first.id }
            assertEquals(first.id, active(browser).selected.id)
            assertEquals(server.url("/first"), active(browser).selected.url)
            await("off the list") { browser.recentlyClosed.value?.second.orEmpty().isEmpty() }
        }
    }

    @Test
    fun closeAllTabsClosesEveryTabInOneStepAndOneUndoBringsEveryPageBack() {
        val count = 15
        TestServer((0 until count).associate { "/p$it" to "<title>p$it</title>" }).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val first = active(browser).selected
            load(show(browser, first.id), server.url("/p0"), "p0")
            awaitSaved(browser, first.id, server.url("/p0"), "p0")
            (1 until count).forEach { n -> runBlocking { tabs.openBehind(firstWindow(profile.id), server.url("/p$n"))!! } }
            await("all listed") { browser.active.value?.tabs?.size == count }
            val order = active(browser).tabs.map { it.id }
            onMain { browser.openPrivateTab(profile) }
            await("private tab") { browser.active.value?.tabs?.size == count + 1 }
            onMain { browser.selectTab(profile, first.id) }
            show(browser, first.id)
            // The Tab list changes once for the whole close, not once for each Tab.
            val lists = java.util.concurrent.atomic.AtomicInteger()
            val watching = CoroutineScope(Dispatchers.Default).launch { tabs.tabs(firstWindow(profile.id)).drop(1).collect { lists.incrementAndGet() } }
            Thread.sleep(500)

            onMain { browser.closeAllTabs() }
            await("one empty Tab left") { browser.active.value?.tabs?.let { it.size == 1 && it.single().url == null } == true }
            await("one offer for every page") { browser.justClosed.size == count }
            val every = (0 until count).map { server.url("/p$it") }.toSet()
            await("every page on the list of closed Tabs") { browser.recentlyClosed.value?.second.orEmpty().map { it.url }.toSet() == every }
            Thread.sleep(500)
            runBlocking { watching.cancelAndJoin() }
            assertTrue("the Tab list changed ${lists.get()} times", lists.get() <= 3)

            onMain { browser.undoClose() }
            await("every page back in its place") { browser.active.value?.tabs?.map { it.id } == order }
            assertEquals(first.id, active(browser).selected.id)
            await("off the list") { browser.recentlyClosed.value?.second.orEmpty().isEmpty() }

            // Closed again and the offer let go: Recently closed keeps its latest 10.
            onMain { browser.closeAllTabs() }
            await("closed again") { browser.justClosed.size == count }
            onMain { browser.endUndo() }
            val end = System.currentTimeMillis() + 10_000
            while (closedRows(profile.id) != 10) {
                check(System.currentTimeMillis() < end) { "Recently closed kept ${closedRows(profile.id)}" }
                Thread.sleep(100)
            }
        }
    }

    /** How many closed Tabs of [profile] are kept on the disk. */
    private fun closedRows(profile: app.jrny.browser.profile.ProfileId): Int =
        database.query("SELECT COUNT(*) FROM closed_tabs WHERE profileId = ?", arrayOf<Any>(profile.value.toLong())).use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun oneUndoBringsBackEveryTabThatOneActionClosedEvenPastTheListsTen() {
        val count = 12
        TestServer((0 until count).associate { "/p$it" to "<title>p$it</title>" }).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val kept = active(browser).selected
            val ids = (0 until count).map { n -> runBlocking { tabs.openBehind(firstWindow(profile.id), server.url("/p$n"))!! } }
            await("all listed") { browser.active.value?.tabs?.size == count + 1 }
            val order = active(browser).tabs.map { it.id }
            show(browser, kept.id)

            // As the Inactive Tabs' "Close all" or a Folder's "Close its Tabs" does.
            onMain { browser.closeTabs(ids) }
            await("one offer for all") { browser.justClosed.size == count }
            await("all closed") { browser.active.value?.tabs?.map { it.id } == listOf(kept.id) }
            await("all on the list until the offer ends") { browser.recentlyClosed.value?.second.orEmpty().size == count }
            onMain { browser.undoClose() }
            await("all back in their places") { browser.active.value?.tabs?.map { it.id } == order }
            assertEquals((0 until count).map { server.url("/p$it") }, ids.map { id -> active(browser).tabs.single { it.id == id }.url })
            // The Tab on screen stays on screen.
            assertEquals(kept.id, active(browser).selected.id)
            await("off the list") { browser.recentlyClosed.value?.second.orEmpty().isEmpty() }

            // Closed again and the offer let go: the list keeps its latest 10.
            onMain { browser.closeTabs(ids) }
            await("offered again") { browser.justClosed.size == count }
            onMain { browser.dismissJustClosed() }
            await("trimmed to 10") { browser.recentlyClosed.value?.second.orEmpty().size == 10 }

            // Closed together once more, and then a Tab of another Profile closes while "Undo"
            // shows: this Profile's list keeps its latest 10 all the same.
            val more = (0 until count).map { n -> runBlocking { tabs.openBehind(firstWindow(profile.id), server.url("/p$n"))!! } }
            await("listed again") { browser.active.value?.tabs?.size == count + 1 }
            onMain { browser.closeTabs(more) }
            await("offered once more") { browser.justClosed.size == count }
            awaitTrue("kept for the offer") { closedRows(profile.id) == count }
            val work = runBlocking { profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build) }
            runBlocking { profiles.activate(work.id) }
            await("in Work") { browser.active.value?.profile?.id == work.id }
            val workTab = runBlocking { tabs.open(firstWindow(work.id), server.url("/p0")) }
            await("Work's Tab listed") { browser.active.value?.tabs?.any { it.id == workTab } == true }
            onMain { browser.closeTab(workTab) }
            await("Work's offer") { browser.justClosed.singleOrNull()?.profileId == work.id }
            awaitTrue("the first Profile's trimmed to 10") { closedRows(profile.id) == 10 }

            // Android ends the app while "Undo" shows: the next start keeps the latest 10.
            runBlocking { profiles.activate(profile.id) }
            await("back in the first Profile") { browser.active.value?.profile?.id == profile.id }
            val last = (0 until count).map { n -> runBlocking { tabs.openBehind(firstWindow(profile.id), server.url("/p$n"))!! } }
            await("listed a last time") { browser.active.value?.tabs?.size == count + 1 }
            onMain { browser.closeTabs(last) }
            awaitTrue("kept for the last offer") { closedRows(profile.id) == count }
            // The app's process ends: nothing of this BrowserState runs any more.
            runBlocking { scopes.single().coroutineContext.job.cancelAndJoin() }
            Thread.sleep(7_000)
            assertEquals(count, closedRows(profile.id))
            newBrowser()
            awaitTrue("trimmed at the start") { closedRows(profile.id) == 10 }
        }
    }

    @Test
    fun aClosedTabReopenedFromTheListCantBeReopenedAgainWithUndo() {
        TestServer(mapOf("/page" to "<title>page</title>")).use { server ->
            val browser = newBrowser()
            val profile = active(browser).profile
            val first = active(browser).selected
            load(show(browser, first.id), server.url("/page"), "page")
            onMain { browser.openTab(profile) }
            await("second tab") { browser.active.value?.tabs?.size == 2 }
            show(browser, active(browser).selected.id)
            awaitSaved(browser, first.id, server.url("/page"), "page")

            onMain { browser.closeTab(first.id) }
            await("listed") { browser.recentlyClosed.value?.second.orEmpty().size == 1 }
            await("closed") { browser.active.value?.tabs?.none { it.id == first.id } == true }
            val closed = onMain { browser.recentlyClosed.value!!.second.single() }
            onMain { browser.reopenClosed(closed) }
            await("reopened") { browser.active.value?.tabs?.count { it.url == server.url("/page") } == 1 }
            await("no undo left") { browser.justClosed.isEmpty() }
            onMain { browser.undoClose() }
            Thread.sleep(500)
            assertEquals(1, onMain { browser.active.value!!.tabs.count { it.url == server.url("/page") } })
        }
    }

    @Test
    fun aPrivateTabOrAnEmptyTabIsNeverRemembered() {
        val browser = newBrowser()
        val profile = active(browser).profile
        val empty = active(browser).selected
        onMain { browser.openTab(profile) }
        await("second tab") { browser.active.value?.tabs?.size == 2 }
        onMain { browser.closeTab(empty.id) }
        val (privateId, privateTab) = openPrivate(browser)
        load(privateTab, titled("secret"), "secret navigate")
        onMain { browser.closeTab(privateId) }
        Thread.sleep(500)
        assertTrue(onMain { browser.justClosed.isEmpty() })
        assertTrue(onMain { browser.recentlyClosed.value?.second.orEmpty().isEmpty() })
    }

    @Test
    fun aShortcutOpensInItsOwnProfileAndAnUnknownOneOpensNothing() {
        // Personal is the Active Profile: the shortcut still opens in Work.
        val (personal, work) = personalAndWork()
        val shortcut = runBlocking { repositories.shortcuts.add(work.id, "https://example.com/work", "Work page") }!!
        val browser = newBrowser()
        await("personal active") { browser.active.value?.profile?.id == personal.id }
        assertTrue(runBlocking { browser.openShortcut(shortcut.id) })
        await("work active") { browser.active.value?.profile?.id == work.id }
        await("page open") { browser.active.value?.selected?.url == "https://example.com/work" }
        assertFalse(runBlocking { browser.openShortcut("okapi-not-a-shortcut") })
    }

    @Test
    fun clearingCookiesSignsTheProfileOutAndLeavesOthersAlone() {
        TestServer(mapOf("/a" to "set-cookie:a=1", "/b" to "set-cookie:b=2", "/echo" to "echo-cookies")).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            assertEquals(WebProfile.of(personal.id), mine.profile)
            val theirs = onMain { Tab(context, WebProfile.of(work.id)) }
            try {
                load(mine, server.url("/a"), "cookie set")
                load(theirs, server.url("/b"), "cookie set")
                onMain { browser.clearBrowsingData(personal, setOf(BrowsingData.Cookies, BrowsingData.Cache)) }
                // The clear runs in the background: each look asks the server again.
                awaitTrue("personal signed out") {
                    loadUntil(mine, server.url("/echo")) { it.startsWith("cookies:") }
                    onMain { mine.title.trim() } == "cookies:"
                }
                load(theirs, server.url("/echo"), "cookies: b=2")
            } finally {
                onMain { theirs.destroy() }
            }
        }
    }

    @Test
    fun clearingSiteDataEmptiesTheProfilesCacheStorageAndLeavesOthersAlone() {
        // Cache Storage needs a secure origin: a server on 127.0.0.1 is one.
        val page = "<title>cache</title><script>" +
            "function count(){caches.keys().then(function(k){document.title='caches '+k.length})}" +
            "caches.open('okapi-test').then(function(c){return c.put('/x',new Response('a'))}).then(count)</script>"
        // A page of the same site that only counts: the clear loads the Profile's open pages again,
        // and the first page would make its cache again.
        val counting = "<title>counting</title><script>caches.keys().then(function(k){document.title='left '+k.length})</script>"
        TestServer(mapOf("/cache" to page, "/count" to counting), loopback = true).use { server ->
            val (personal, work) = personalAndWork()
            val browser = newBrowser()
            val mine = show(browser, active(browser).selected.id)
            assertEquals(WebProfile.of(personal.id), mine.profile)
            val theirs = onMain { Tab(context, WebProfile.of(work.id)) }
            try {
                load(mine, server.url("/cache"), "caches 1")
                load(theirs, server.url("/cache"), "caches 1")
                load(mine, server.url("/count"), "left 1")

                onMain { browser.clearBrowsingData(personal, setOf(BrowsingData.Cookies)) }
                // The clear runs in the background: each look asks the page again.
                val count = "caches.keys().then(function(k){document.title='left '+k.length})"
                awaitTrue("personal emptied") {
                    runInPage(mine, count)
                    Thread.sleep(200)
                    onMain { mine.title } == "left 0"
                }
                runInPage(theirs, count)
                await("work kept") { theirs.title == "left 1" }
            } finally {
                onMain { theirs.destroy() }
            }
        }
    }

    private companion object {
        /** How many times an unloaded Tab comes back with a page asked for in it. */
        /** How long the server takes to answer a request that outlives its page: longer than a clear takes. */
        const val LATE_MS = 6_000L

        const val ROUNDS = 5

        /** Deriving the backup's key takes the real work factor here: a few seconds on an emulator. */
        const val BACKUP_WAIT_MS = 60_000L
    }

    /**
     * The window makes a Tab live as it draws it, and calls it shown only a moment later. Ctrl+W on
     * the last Private Tab in that moment destroys its session at once and ends the private store.
     * Ctrl+R and Ctrl+F right after it, in the same main-thread task, act on the Tab selected next:
     * [BrowserState.active] follows a closed Private Tab before the call returns, so they never
     * make the closed Tab live again, which would need its ended session ("No private session").
     */
    @Test
    fun reloadRightAfterTheLastPrivateTabClosesBeforeItWasShownDoesNothing() {
        val browser = newBrowser()
        val profile = active(browser).profile
        onMain { browser.openPrivateTab(profile) }
        await("private selected") { browser.active.value?.selected?.isPrivate == true }
        val private = onMain { browser.active.value!!.selected }
        // Drawn, not yet shown.
        onMain { browser.tabFor(private) }

        val selectedNext = onMain {
            browser.run(Shortcut.CloseTab, ShortcutRequests())
            val afterClose = browser.active.value!!.selected.id
            browser.run(Shortcut.Reload, ShortcutRequests())
            afterClose
        }
        assertNotEquals(private.id, selectedNext)
        onMain {
            browser.run(Shortcut.Find, ShortcutRequests())
        }
        await("private closed") { browser.active.value?.tabs?.none { it.isPrivate } == true }
        assertFalse(browser.isLive(private.id))
        assertNull(privateTabs.current(profile.id))
    }
}
