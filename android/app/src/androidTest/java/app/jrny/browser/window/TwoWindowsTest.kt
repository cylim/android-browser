package app.jrny.browser.window

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.BrowsingData
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.media.MediaPlayback
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.tab.WindowSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two browser windows on one set of services, as the two activities have them (SPEC, "Two
 * browser windows"): each shows a Profile of its own, and every protection reaches both.
 */
@RunWith(AndroidJUnit4::class)
class TwoWindowsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val profiles = repositories.profiles
    private val privateTabs = PrivateTabs()
    private val settingsFile = "test-two-windows-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = java.io.File(context.cacheDir, "test-two-windows-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private val windows = mutableListOf<BrowserState>()
    private lateinit var services: BrowserServices
    private lateinit var personal: Profile
    private lateinit var work: Profile

    @Before
    fun start() {
        runBlocking {
            profiles.ensureFirstProfile("Personal")
            personal = profiles.activeProfile.first()!!
            work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build)
            profiles.activate(personal.id)
        }
        services = services()
    }

    @After
    fun close() {
        onMain { windows.forEach(BrowserState::destroy) }
        runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
    }

    private fun services(liveTabLimit: Int = app.jrny.browser.LiveTabLimit.MOST) =
        BrowserServices(context, repositories, FakeDownloader(), privateTabs, settings, linkWrappers, SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(iconFolder), liveTabLimit, scope = servicesScope)

    /** A window, as an activity makes one, showing [profile]: the first window, or the second once the first is open. */
    private fun window(profile: Profile, services: BrowserServices = this.services): BrowserState {
        val slot = if (windows.none { it.slot == WindowSlot.First }) WindowSlot.First else WindowSlot.Second
        val window = onMain { BrowserState(context, services, scope, restoredProfile = profile.id, slot = slot) }
        windows += window
        await("${profile.name} shown") { window.active.value?.profile?.id == profile.id }
        return window
    }

    /** The window's selected Tab, shown and live, as BrowserScreen makes it. */
    private fun shown(window: BrowserState): Pair<TabId, Tab> = onMain {
        val selected = window.active.value!!.selected
        selected.id to window.tabFor(selected).also { window.shown(selected.id) }
    }

    private fun load(tab: Tab, url: String, title: (String) -> Boolean) {
        onMain { tab.load(url) }
        await("loaded $url") { !tab.isLoading && title(tab.title) }
    }

    @Test
    fun eachWindowShowsItsOwnProfileAndTakesItsLiveTabsFromTheOther() {
        val first = window(personal)
        shown(first)
        // The first window showed Work for a while: its Work Tab stays live after it goes back.
        onMain { first.switchTo(work) }
        await("Work in the first window") { first.active.value?.profile?.id == work.id }
        val (workTab) = shown(first)
        onMain { first.switchTo(personal) }
        await("Personal again") { first.active.value?.profile?.id == personal.id }
        shown(first)
        assertTrue(onMain { first.isLive(workTab) })

        val second = window(work)
        assertEquals("the first window keeps its Profile", personal.id, onMain { first.activeProfile.value?.id })
        assertFalse("Work's Tab is live in two windows", onMain { first.isLive(workTab) })
        val (again) = shown(second)
        assertEquals(workTab, again)
        assertTrue(onMain { second.isLive(workTab) })
        // Personal, shown in the first window, is in the first window.
        onMain { second.switchTo(personal) }
        assertEquals(work.id, onMain { second.activeProfile.value?.id })
    }

    @Test
    fun theLiveTabLimitCountsBothWindowsAndEachKeepsItsShownTab() {
        val services = services(liveTabLimit = 3)
        val first = window(personal, services)
        val second = window(work, services)
        val (a) = shown(first)
        val (b) = shown(second)
        onMain { first.openTab(personal) }
        await("a second Personal Tab") { first.active.value?.selected?.id != a }
        val (c) = shown(first)
        onMain { second.openTab(work) }
        await("a second Work Tab") { second.active.value?.selected?.id != b }
        val (d) = shown(second)
        assertEquals(3, onMain { first.liveTabCount + second.liveTabCount })
        // The one shown longest ago went, and each window keeps the Tab it shows.
        assertFalse(onMain { first.isLive(a) })
        assertTrue(onMain { second.isLive(b) && first.isLive(c) && second.isLive(d) })
    }

    @Test
    fun theMediaNotificationNeverNamesALockedProfilesPageInEitherWindow() {
        val first = window(personal)
        val (_, firstPage) = shown(first)
        val second = window(work)
        val (_, secondPage) = shown(second)
        runBlocking { profiles.update(personal.copy(locked = true)) }
        await("Personal locked") { first.activeProfile.value?.locked == true }
        // The window made last set the hook; the first window's page is still the locked one.
        assertTrue("a locked Profile's page in the first window is named", onMain { MediaPlayback.locked(firstPage) })
        assertFalse(onMain { MediaPlayback.locked(secondPage) })
    }

    @Test
    fun aLockStaysOpenWhileEitherWindowIsOnScreenAndClosesInBothOnceNoneIs() {
        runBlocking { profiles.update(work.copy(locked = true)) }
        val first = window(personal)
        val second = window(work)
        onMain {
            first.started()
            second.unlock(setOf(Lock.Profile(work.id)))
            second.started()
        }
        assertTrue(onMain { first.locksBefore(work.copy(locked = true)).isEmpty() })
        // The person moves from one window to the other: the second starts, then the first stops.
        onMain { first.stopped() }
        assertTrue("moving between the windows closed the lock", onMain { second.covering(second.active.value!!).isEmpty() })
        onMain { second.stopped() }
        assertEquals(setOf<Lock>(Lock.Profile(work.id)), onMain { second.covering(second.active.value!!) })
    }

    @Test
    fun aWindowFloatingInPictureInPictureDoesNotKeepTheOtherWindowsLockOpen() {
        runBlocking { profiles.update(work.copy(locked = true)) }
        val first = window(personal)
        val second = window(work)
        onMain {
            first.started()
            second.started()
            second.unlock(setOf(Lock.Profile(work.id)))
            // The first window's video floats, which Android only pauses. Then Home in the second.
            first.floatingChanged(true)
            second.stopped()
            // The person opens the second window's card in Recents.
            second.started()
        }
        assertEquals(setOf<Lock>(Lock.Profile(work.id)), onMain { second.covering(second.active.value!!) })
        // Closing the floating window later doesn't count a window off screen twice.
        onMain {
            second.unlock(setOf(Lock.Profile(work.id)))
            first.stopped()
        }
        assertTrue("a closed floating window closed the lock of the window on screen", onMain { second.covering(second.active.value!!).isEmpty() })
    }

    @Test
    fun aFloatingWindowStillFloatsAfterTheScreenTurnsOffAndOn() {
        runBlocking { profiles.update(work.copy(locked = true)) }
        val first = window(personal)
        val second = window(work)
        onMain {
            first.started()
            second.started()
            first.floatingChanged(true)
            // The screen turns off: Android stops both windows, the floating one too.
            first.stopped()
            second.stopped()
            // The screen turns on: both start again, and the first still floats.
            first.started(floating = true)
            second.started()
            second.unlock(setOf(Lock.Profile(work.id)))
            // Home in the second window, then its card in Recents.
            second.stopped()
            second.started()
        }
        assertEquals(setOf<Lock>(Lock.Profile(work.id)), onMain { second.covering(second.active.value!!) })
    }

    @Test
    fun closingOneWindowKeepsThePrivateTabsOfTheOtherAndTheirStore() = TestServer(
        mapOf("/private" to "<title>private</title><script>document.title = 'cookie ' + document.cookie; document.cookie = 'kept=1; max-age=600'</script>"),
        loopback = true,
    ).use { server ->
        val first = window(personal)
        shown(first)
        onMain { first.openPrivateTab(personal) }
        val second = window(work)
        onMain { second.openPrivateTab(work) }
        await("Work's Private Tab") { second.active.value?.selected?.isPrivate == true }
        val (id, page) = shown(second)
        load(page, server.url("/private")) { it.startsWith("cookie") }
        onMain { page.reload() }
        await("its cookie kept") { !page.isLoading && page.title == "cookie kept=1" }

        // The first window closes, as the person swipes it away from Recents.
        onMain {
            first.closeAllPrivateTabs()
            first.clearProfilesOnClose()
            first.destroy()
        }
        windows -= first
        assertNotNull("Work's Private Tabs ended with the other window", privateTabs.current(work.id))
        assertEquals(null, privateTabs.current(personal.id))
        assertTrue(onMain { second.isLive(id) })
        onMain { page.reload() }
        await("reloaded") { !page.isLoading && page.title.startsWith("cookie") }
        assertEquals("the Private Tab's store was emptied under it", "cookie kept=1", onMain { page.title })
    }

    @Test
    fun aLinkTheOtherWindowHandsOnIsAVisitAndOffersItsMoveWhereItShows() = TestServer(mapOf("/a" to "<title>linked</title>")).use { server ->
        val first = window(personal)
        shown(first)
        val second = window(work)
        shown(second)
        onMain { second.focused() }
        val link = server.url("/a")
        runBlocking { repositories.siteRules.save(null, app.jrny.browser.rules.SitePattern.forSiteOf(link)!!, personal.id) }
        // Another app's link reaches the window focused last, and its Site Rule names the other window's Profile.
        onMain { second.openIncomingLink(link) }
        await("the offer in Personal's window") { first.linkOffer != null }
        assertNull(onMain { second.linkOffer })
        await("selected in Personal") { first.active.value?.selected?.url == link }
        shown(first)
        await("a visit", 20_000) { runBlocking { repositories.history.visits(personal.id).first() }.any { it.url == link } }
    }

    @Test
    fun clearingAProfilesCookiesInOneWindowEndsItsPagesInTheOtherFirst() {
        // It writes its cookie every 2ms and as it leaves, as a page that keeps a sign-in would.
        val writer = "<script>" +
            "document.title = 'found ' + document.cookie.includes('back=') + ' at ' + Date.now();" +
            "function write() { document.cookie = 'back=' + Date.now() + '; max-age=600' }" +
            "setInterval(write, 2); addEventListener('pagehide', write);" +
            "</script>"
        TestServer(mapOf("/writer" to writer), loopback = true).use { server ->
            val first = window(personal)
            shown(first)
            val second = window(work)
            val (_, page) = shown(second)
            load(page, server.url("/writer")) { it.startsWith("found false") }
            Thread.sleep(300)
            onMain { page.reload() }
            await("it wrote") { !page.isLoading && page.title.startsWith("found true") }
            repeat(3) { n ->
                Thread.sleep(300)
                val before = onMain { page.title }
                onMain { first.clearBrowsingData(work, setOf(BrowsingData.Cookies)) }
                await("load ${n + 1} after the clear") { page.title != before && page.title.startsWith("found") }
                assertTrue("clear ${n + 1}: ${page.title}", onMain { page.title }.startsWith("found false"))
            }
            onMain { page.load(TestPages.page("<title>done</title>")) }
            await("done") { page.title == "done" }
            val cleared = java.util.concurrent.CountDownLatch(1)
            onMain { WebProfile.of(work.id).clear(context) { cleared.countDown() } }
            assertTrue(cleared.await(10, java.util.concurrent.TimeUnit.SECONDS))
        }
    }

    @Test
    fun clearingAProfilesHistoryInOneWindowTakesTheBackPagesOfItsTabsInTheOther() = TestServer(
        mapOf("/a" to "<title>a</title>", "/b" to "<title>b</title>", "/c" to "<title>c</title>"),
    ).use { server ->
        val first = window(personal)
        shown(first)
        // Both windows show Personal, each with a live Tab of its own (ADR 0018).
        val second = window(personal)
        val (id, page) = shown(second)
        load(page, server.url("/a")) { it == "a" }
        load(page, server.url("/b")) { it == "b" }
        load(page, server.url("/c")) { it == "c" }
        await("Back to b") { page.canGoBack }
        await("its Back pages kept") { runBlocking { repositories.tabPages.pages(id.value) }?.contains(server.url("/b")) == true }
        onMain { first.clearHistory(personal) }
        await("it shows c again") { !page.isLoading && page.url == server.url("/c") && page.title == "c" }
        Thread.sleep(1_500)
        assertFalse("Back still goes to b", onMain { page.canGoBack })
        val kept = runBlocking { repositories.tabPages.pages(id.value) }.orEmpty()
        assertFalse(kept, kept.contains(server.url("/b")) || kept.contains(server.url("/a")))
    }

    @Test
    fun deletingAProfileInOneWindowClosesItsTabsAndItsWindowInTheOther() {
        val first = window(personal)
        shown(first)
        val second = window(work)
        var closed = false
        onMain { second.onCloseWindow = { closed = true } }
        shown(second)
        onMain { first.delete(work) }
        // Personal shows in the first window, and no other Profile is left for the second.
        await("the second window closed") { closed }
        assertEquals(personal.id, onMain { first.activeProfile.value?.id })
    }

    @Test
    fun aDeletedProfilesPageOnScreenEndsAtOnceAndTheWindowNeverListsItAgain() {
        val first = window(work)
        val (workTab, tab) = shown(first)
        load(tab, TestPages.page("<title>work page</title>")) { it == "work page" }
        // Nothing replaces it on screen here: BrowserScreen shows another Tab only once the window lists one.
        onMain { first.delete(work) }
        // The window stops listing them at once, so the screen can't make the page live again.
        await("the window lists the deleted Profile's Tabs no more", 1_000) { first.active.value?.profile?.id != work.id }
        await("Work gone") { first.profiles.value.none { it.id == work.id } }
        await("the deleted Profile's page ended", 2_000) { !first.isLive(workTab) }
        await("Personal shown") { first.active.value?.profile?.id == personal.id }
        assertFalse(onMain { first.isLive(workTab) })
    }

    @Test
    fun aDeletedProfilesWindowShowsAProfileNoOtherWindowShowsAndItsTabsEnd() {
        val bank = runBlocking { profiles.create("Bank", ProfileColor.Green, ProfileIcon.Person).also { profiles.activate(personal.id) } }
        val first = window(personal)
        shown(first)
        val second = window(work)
        val (workTab) = shown(second)
        onMain { first.delete(work) }
        await("the Bank in the second window") { second.active.value?.profile?.id == bank.id }
        shown(second)
        assertFalse("a deleted Profile's Tab stayed live", onMain { second.isLive(workTab) })
        assertEquals(personal.id, onMain { first.activeProfile.value?.id })
    }
}
