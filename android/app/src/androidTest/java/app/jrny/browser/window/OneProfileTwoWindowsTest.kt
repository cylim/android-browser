package app.jrny.browser.window

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.profile.Profile
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.SavedTab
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two browser windows of one Profile on one set of services, as the two activities have them
 * (ADR 0018): each lists and selects its own Tabs, no page is live in both, and what one window
 * does stays in it.
 */
@RunWith(AndroidJUnit4::class)
class OneProfileTwoWindowsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val privateTabs = PrivateTabs()
    private val settingsFile = "test-one-profile-two-windows-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = java.io.File(context.cacheDir, "test-one-profile-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private val windows = mutableListOf<BrowserState>()
    private lateinit var services: BrowserServices
    private lateinit var personal: Profile

    @Before
    fun start() {
        runBlocking {
            repositories.profiles.ensureFirstProfile("Personal")
            personal = repositories.profiles.activeProfile.first()!!
        }
        services = BrowserServices(context, repositories, FakeDownloader(), privateTabs, settings, linkWrappers, SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(iconFolder), scope = servicesScope)
    }

    @After
    fun close() {
        onMain { windows.forEach(BrowserState::destroy) }
        runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
    }

    /** A window showing Personal, as an activity makes one: the second opened for it beside the first when [opensNew]. */
    private fun window(slot: WindowSlot, opensNew: Boolean = false): BrowserState {
        val window = onMain { BrowserState(context, services, scope, restoredProfile = personal.id, slot = slot, opensNew = opensNew) }
        windows += window
        await("Personal shown in $slot") { window.active.value?.profile?.id == personal.id }
        return window
    }

    private fun listed(window: BrowserState): List<SavedTab> = window.active.value!!.tabs

    private fun selected(window: BrowserState): TabId = window.active.value!!.selected.id

    /** The window's selected Tab, shown and live, as BrowserScreen makes it. */
    private fun shown(window: BrowserState): Pair<TabId, Tab> = onMain {
        val selected = window.active.value!!.selected
        selected.id to window.tabFor(selected).also { window.shown(selected.id) }
    }

    private fun load(tab: Tab, url: String, title: String) {
        onMain { tab.load(url) }
        await("loaded $title") { !tab.isLoading && tab.title == title }
    }

    private fun assertApart(first: BrowserState, second: BrowserState) {
        val a = listed(first).map { it.id }.toSet()
        val b = listed(second).map { it.id }.toSet()
        assertTrue("a Tab in both windows' lists: ${a intersect b}", (a intersect b).isEmpty())
        val all = runBlocking { repositories.tabs.tabsOfProfile(personal.id).first() }.map { it.id }.toSet()
        assertEquals("a Tab in neither window's list", all, a + b)
        assertTrue("a page live in both windows", onMain { (a + b).none { first.isLive(it) && second.isLive(it) } })
    }

    @Test
    fun aSecondWindowOfTheProfileStartsEmptyAndEachSelectsItsOwnTabs() {
        val first = window(WindowSlot.First)
        val (old) = shown(first)
        onMain { first.openTab(personal) }
        await("a second Tab") { selected(first) != old }
        val (kept) = shown(first)

        val second = window(WindowSlot.Second, opensNew = true)
        await("its own empty Tab") { listed(second).size == 1 && listed(second).single().id != kept }
        assertNull(listed(second).single().url)
        assertEquals("the first window's Tab changed", kept, selected(first))
        assertEquals(setOf(old, kept), listed(first).map { it.id }.toSet())
        shown(second)
        assertApart(first, second)

        // A Tab opened or chosen in one window leaves the other's alone.
        onMain { second.openTab(personal) }
        await("the second window's new Tab") { listed(second).size == 2 }
        assertEquals(kept, selected(first))
        onMain { first.selectTab(personal, old) }
        await("the first window shows its old Tab") { selected(first) == old }
        assertEquals(listed(second).last().id, selected(second))
        shown(first)
        shown(second)
        assertApart(first, second)
    }

    @Test
    fun tappingTheProfileBothWindowsShowKeepsThisWindowInFront() {
        val first = window(WindowSlot.First)
        val second = window(WindowSlot.Second, opensNew = true)
        // The second window opened last, so it is the one the app finds showing Personal.
        var broughtUp = false
        onMain { second.onBringToFront = { broughtUp = true } }
        val kept = selected(first)
        onMain { first.switchTo(personal) }
        await("Personal still shown") { first.active.value?.profile?.id == personal.id }
        assertTrue("the second window came to the front", !broughtUp)
        assertEquals(kept, selected(first))
        assertApart(first, second)
    }

    @Test
    fun aTabMovedToTheOtherWindowShowsThereWithItsBackPagesAndIsLiveOnlyThere() {
        val first = window(WindowSlot.First)
        val second = window(WindowSlot.Second, opensNew = true)
        shown(second)
        val (id, page) = shown(first)
        load(page, TestPages.page("<title>one</title>"), "one")
        load(page, TestPages.page("<title>two</title>"), "two")
        await("both pages described") { page.sessionState?.size == 2 }

        onMain { first.moveToOtherWindow(first.active.value!!.selected) }
        await("shown in the second window") { selected(second) == id }
        await("gone from the first") { listed(first).none { it.id == id } }
        val (_, there) = shown(second)
        assertFalse("still live in the first window", onMain { first.isLive(id) })
        await("its page") { !there.isLoading && there.title == "two" }
        await("its Back page") { there.canGoBack }
        assertApart(first, second)
    }

    @Test
    fun closingAWindowGivesItsTabsToTheOtherWhichKeepsShowingItsOwn() {
        val first = window(WindowSlot.First)
        val (kept) = shown(first)
        val second = window(WindowSlot.Second, opensNew = true)
        onMain { second.openTab(personal) }
        await("a second Tab there") { listed(second).size == 2 }
        val theirs = listed(second).map { it.id }

        // The person swipes the second window away, as MainActivity's onDestroy does.
        onMain {
            second.handOverOnClose(services)
            second.closeAllPrivateTabs()
            second.destroy()
        }
        windows -= second
        await("its Tabs in the first window") { listed(first).map { it.id }.containsAll(theirs) }
        assertEquals(kept, selected(first))
    }

    @Test
    fun closeAllTabsAndItsUndoStayInTheirOwnWindow() = TestServer(mapOf("/kept" to "<title>kept</title>", "/mine" to "<title>mine</title>")).use { server ->
        val first = window(WindowSlot.First)
        val (kept, page) = shown(first)
        load(page, server.url("/kept"), "kept")
        val second = window(WindowSlot.Second, opensNew = true)
        val (_, mine) = shown(second)
        load(mine, server.url("/mine"), "mine")
        val closing = listed(second).map { it.id }

        onMain { second.closeAllTabs() }
        await("the Undo offer") { second.justClosed.isNotEmpty() }
        await("an empty Tab in its place") { listed(second).none { it.id in closing } && listed(second).size == 1 }
        assertEquals(listOf(kept), listed(first).map { it.id })
        assertTrue(onMain { first.justClosed.isEmpty() })

        onMain { second.undoClose() }
        await("back in the second window") { listed(second).any { it.id in closing } }
        assertEquals(listOf(kept), listed(first).map { it.id })
        assertApart(first, second)
    }

    /**
     * Close all Tabs keeps every closed Tab while its window offers "Undo", past Recently closed's
     * 10: a Tab the other window closes meanwhile doesn't trim them away (SPEC, "Reopen closed Tab").
     */
    @Test
    fun aCloseInTheOtherWindowLeavesEveryTabOfAnUndoOffer() = TestServer(mapOf("/mine" to "<title>mine</title>")).use { server ->
        val first = window(WindowSlot.First)
        val second = window(WindowSlot.Second, opensNew = true)
        val list = app.jrny.browser.tab.TabList(personal.id, WindowSlot.First, shared = true)
        runBlocking { repeat(14) { repositories.tabs.openBehind(list, server.url("/page$it"), title = "page $it") } }
        await("14 pages in the first window") { listed(first).count { it.url != null } == 14 }
        val closing = listed(first).filter { it.url != null }.map { it.id }.toSet()

        onMain { first.closeAllTabs() }
        await("the Undo offer for all 14") { first.justClosed.size == 14 }
        val (mine, page) = shown(second)
        load(page, server.url("/mine"), "mine")
        onMain { second.closeTab(mine) }
        await("the second window's Undo") { second.justClosed.isNotEmpty() }

        onMain { first.undoClose() }
        await("all 14 back in the first window") { listed(first).map { it.id }.toSet().containsAll(closing) }
        assertApart(first, second)
    }

    @Test
    fun aPrivateTabBelongsToTheWindowThatOpenedIt() {
        val first = window(WindowSlot.First)
        shown(first)
        val second = window(WindowSlot.Second, opensNew = true)
        onMain { second.openPrivateTab(personal) }
        await("a Private Tab shown there") { second.active.value!!.selected.isPrivate }
        assertFalse("the first window shows it", onMain { first.active.value!!.selected.isPrivate })
        assertTrue(listed(first).none { it.isPrivate })
        // Leaving Private Tabs in one window leaves the other's alone.
        onMain { first.leavePrivateTabs(personal) }
        assertTrue(onMain { second.active.value!!.selected.isPrivate })
    }
}
