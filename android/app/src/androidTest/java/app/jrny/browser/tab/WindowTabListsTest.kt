package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

/**
 * Two browser windows of one Profile over the Tab database (ADR 0018): whatever the order of
 * opening, closing, moving, switching, closing a window and the app ending, each Tab of a Profile
 * on screen is in exactly one window's list, each such list has one selected Tab, and a window's
 * selection changes only by what that window does.
 */
@RunWith(AndroidJUnit4::class)
class WindowTabListsTest {

    private val database = JrnyDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    private val profiles = ProfileRepository(database.profiles())
    private var tabs = TabRepository(database.tabs())
    private val personal = ProfileId("1")
    private var work = ProfileId("2")

    /** The windows open, by slot, each with the Profile it shows, as BrowserWindows keeps them. */
    private val windows = mutableMapOf<WindowSlot, ProfileId>()

    @Before
    fun firstProfile() = runBlocking {
        profiles.ensureFirstProfile("Personal")
        work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
    }

    @After
    fun close() = database.close()

    private fun listOf(slot: WindowSlot): TabList {
        val profile = windows.getValue(slot)
        return TabList(profile, slot, shared = windows[slot.other] == profile)
    }

    private suspend fun listed(slot: WindowSlot): List<SavedTab> = tabs.tabs(listOf(slot)).first()

    private suspend fun selected(slot: WindowSlot): TabId = listed(slot).single { it.selected }.id

    /** Each window's list, emptied, gets an empty Tab, as BrowserState's does. */
    private suspend fun settle() = windows.keys.forEach { tabs.ensureOne(listOf(it)) }

    /** The window [slot] shows [profile] as BrowserState.show does: a new window, or a switch. */
    private suspend fun show(slot: WindowSlot, profile: ProfileId, fresh: Boolean) {
        tabs.apply(WindowChange(slot, windows[slot], profile, windows[slot.other], fresh))
        windows[slot] = profile
        settle()
    }

    /** The person closes the window [slot], as MainActivity's onDestroy does. */
    private suspend fun closeWindow(slot: WindowSlot) {
        tabs.apply(WindowChange(slot, windows[slot], null, windows[slot.other], fresh = false))
        windows -= slot
        settle()
    }

    private suspend fun check(step: String) {
        for (profile in windows.values.toSet()) {
            val showers = windows.filterValues { it == profile }.keys
            val lists = showers.associateWith { listed(it) }
            val all = tabs.tabsOfProfile(profile).first().map { it.id }.toSet()
            val ids = lists.values.flatMap { list -> list.map { it.id } }
            assertEquals("$step: a Tab in two lists", ids.size, ids.toSet().size)
            assertEquals("$step: a Tab in no list", all, ids.toSet())
            lists.forEach { (slot, list) ->
                assertTrue("$step: $slot lists nothing", list.isNotEmpty())
                assertEquals("$step: $slot selects one", 1, list.count { it.selected })
            }
        }
    }

    @Test
    fun aWindowOpenedBesideTheOtherOfItsProfileStartsWithAnEmptyTabAndTakesNone() = runBlocking {
        show(WindowSlot.First, personal, fresh = false)
        val a = tabs.open(listOf(WindowSlot.First), "https://a.example/")
        val b = tabs.open(listOf(WindowSlot.First), "https://b.example/")
        tabs.select(a, WindowSlot.First)
        show(WindowSlot.Second, personal, fresh = true)
        assertEquals(a, selected(WindowSlot.First))
        assertTrue(listed(WindowSlot.First).map { it.id }.containsAll(listOf(a, b)))
        val own = listed(WindowSlot.Second).single()
        assertEquals(null, own.url)
        check("joined")
        // Closing the second window gives its Tabs to the first, which keeps showing its own.
        val c = tabs.open(listOf(WindowSlot.Second), "https://c.example/")
        closeWindow(WindowSlot.Second)
        assertEquals(a, selected(WindowSlot.First))
        assertTrue(c in listed(WindowSlot.First).map { it.id })
        check("closed")
    }

    @Test
    fun undoOfCloseAllTabsReopensThemInTheWindowThatClosedThem() = runBlocking {
        show(WindowSlot.First, personal, fresh = false)
        show(WindowSlot.Second, personal, fresh = true)
        val kept = tabs.open(listOf(WindowSlot.First), "https://kept.example/")
        val mine = listOf("https://x.example/", "https://y.example/").map { tabs.open(listOf(WindowSlot.Second), it) }
        val closing = listed(WindowSlot.Second).map { it.id to it.url?.let { url -> url to "" } }
        val closed = tabs.closeAllRemembering(closing)
        settle()
        assertEquals(kept, selected(WindowSlot.First))
        val back = tabs.reopenAll(closed, shown = closed.last().tabId, listOf(WindowSlot.Second))
        assertEquals(mine, back)
        assertTrue(listed(WindowSlot.Second).map { it.id }.containsAll(mine))
        assertEquals(kept, selected(WindowSlot.First))
        check("undone")
    }

    @Test
    fun anyOrderOfWindowAndTabStepsKeepsEachTabInExactlyOneList() = runBlocking {
        repeat(SEEDS) { seed -> walk(Random(seed), "seed $seed") }
    }

    private suspend fun walk(random: Random, name: String) {
        windows.clear()
        show(WindowSlot.First, personal, fresh = false)
        var pages = 0
        repeat(STEPS) { step ->
            val slot = if (random.nextBoolean() || WindowSlot.Second !in windows) WindowSlot.First else WindowSlot.Second
            val other = slot.other
            val before = if (other in windows) selected(other) else null
            var otherMayChange = false
            val label: String
            if (slot !in windows) {
                label = "open window"
                show(slot, if (random.nextBoolean()) personal else work, fresh = true)
            } else {
                val list = listed(slot)
                when (random.nextInt(9)) {
                    0, 1 -> {
                        label = "open Tab"
                        val id = tabs.open(listOf(slot), "https://p${pages++}.example/")
                        settle()
                        assertEquals("$name step $step: a new Tab shows", id, selected(slot))
                    }
                    2 -> {
                        label = "close Tab"
                        tabs.close(list.random(random).id)
                        settle()
                    }
                    3 -> {
                        label = "select"
                        val id = list.random(random).id
                        tabs.select(id, slot)
                        assertEquals("$name step $step: the Tab chosen shows", id, selected(slot))
                    }
                    4 -> {
                        label = "move to the other window"
                        val to = windows[other]?.takeIf { it == windows[slot] }?.let { listOf(other) }
                        if (to != null) {
                            val id = list.random(random).id
                            tabs.moveToWindow(id, to)
                            settle()
                            otherMayChange = true
                            assertEquals("$name step $step: the moved Tab shows there", id, selected(other))
                        }
                    }
                    5 -> {
                        label = "switch Profile"
                        show(slot, if (windows[slot] == personal) work else personal, fresh = true)
                    }
                    6 -> {
                        label = "close window"
                        if (other in windows) closeWindow(slot)
                    }
                    7 -> {
                        label = "close all and undo"
                        val closed = tabs.closeAllRemembering(list.map { it.id to it.url?.let { url -> url to it.title } })
                        settle()
                        if (closed.isNotEmpty()) {
                            val back = tabs.reopenAll(closed, closed.first().tabId, listOf(slot))
                            settle()
                            val here = listed(slot).map { it.id }
                            assertTrue("$name step $step: Undo opens in its own window", here.containsAll(back))
                        }
                    }
                    else -> {
                        label = "the app ends"
                        // Each window comes back with its Profile, the first one alone for a while.
                        tabs = TabRepository(database.tabs())
                        val shown = windows.toMap()
                        windows.clear()
                        shown[WindowSlot.First]?.let { show(WindowSlot.First, it, fresh = false) }
                        check("$name step $step: one window back")
                        shown[WindowSlot.Second]?.let { show(WindowSlot.Second, it, fresh = false) }
                        otherMayChange = true
                    }
                }
            }
            check("$name step $step ($label)")
            if (before != null && !otherMayChange && other in windows) {
                assertEquals("$name step $step ($label): the other window's Tab changed", before, selected(other))
            }
        }
    }

    private companion object {
        const val SEEDS = 12
        const val STEPS = 60
    }
}
