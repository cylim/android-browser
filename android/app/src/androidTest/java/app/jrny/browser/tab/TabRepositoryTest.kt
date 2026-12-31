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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The Tab rules (SPEC, "Tabs") against a throwaway database. */
@RunWith(AndroidJUnit4::class)
class TabRepositoryTest {

    private val database = JrnyDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    private val profiles = ProfileRepository(database.profiles())
    private val tabs = TabRepository(database.tabs())
    private val personal = ProfileId("1")

    @Before
    fun firstProfile() = runBlocking { profiles.ensureFirstProfile("Personal") }

    @After
    fun close() = database.close()

    private suspend fun tabsOf(profile: ProfileId = personal) = tabs.tabs(firstWindow(profile)).first()
    private suspend fun selected(profile: ProfileId = personal) = tabsOf(profile).single { it.selected }.id

    @Test
    fun aProfileAlwaysHasOneTab() = runBlocking {
        tabs.ensureOne(firstWindow(personal))
        tabs.ensureOne(firstWindow(personal))
        val only = tabsOf().single()
        assertNull(only.url)
        assertEquals(only.id, selected())
    }

    @Test
    fun aProfileBeingDeletedGetsNoNewEmptyTab() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        tabs.open(firstWindow(work), "https://example.com/")
        profiles.delete(work)
        // Its Tab list has just emptied, which would otherwise ask for an empty Tab.
        tabs.ensureOne(firstWindow(work))
        assertEquals(emptyList<SavedTab>(), tabsOf(work))
    }

    @Test
    fun aNewTabGoesAtTheEndAndIsSelected() = runBlocking {
        val first = tabs.open(firstWindow(personal), "https://example.com/")
        val second = tabs.open(firstWindow(personal), "https://example.org/")
        assertEquals(listOf(first, second), tabsOf().map { it.id })
        assertEquals(second, selected())
        tabs.select(first, WindowSlot.First)
        assertEquals(first, selected())
    }

    @Test
    fun tabsKeepTheOrderThePersonGivesThemAndANewOneGoesAfter() = runBlocking {
        val a = tabs.open(firstWindow(personal))
        val b = tabs.open(firstWindow(personal))
        val c = tabs.open(firstWindow(personal))
        tabs.reorder(personal, listOf(c, a, b))
        assertEquals(listOf(c, a, b), tabsOf().map { it.id })
        val d = tabs.open(firstWindow(personal), "https://example.com/")
        val e = tabs.openBehind(firstWindow(personal), "https://example.org/")!!
        assertEquals(listOf(c, a, b, d, e), tabsOf().map { it.id })
    }

    @Test
    fun reorderingSomeTabsLeavesEveryTabNotNamedInItsPlace() = runBlocking {
        // An Inactive Tab the list hides sits first, and one opened during a drag sits last.
        val hidden = tabs.open(firstWindow(personal), "https://hidden.example/")
        val a = tabs.open(firstWindow(personal), "https://a.example/")
        val between = tabs.open(firstWindow(personal), "https://between.example/")
        val b = tabs.open(firstWindow(personal), "https://b.example/")
        val late = tabs.open(firstWindow(personal), "https://late.example/")
        tabs.reorder(personal, listOf(b, a))
        assertEquals(listOf(hidden, b, between, a, late), tabsOf().map { it.id })
        // A Tab closed meanwhile is passed over.
        tabs.close(late)
        tabs.reorder(personal, listOf(a, late, b))
        assertEquals(listOf(hidden, a, between, b), tabsOf().map { it.id })
        assertEquals(listOf(hidden, a, between, b, tabs.open(firstWindow(personal))), tabsOf().map { it.id })
    }

    @Test
    fun aTabIsShownWhenOpenedAndWhenShownAgain() = runBlocking {
        val before = System.currentTimeMillis()
        val a = tabs.open(firstWindow(personal), "https://a.example/")
        assertTrue(tabsOf().single { it.id == a }.shownAt >= before)
        tabs.markShown(a, now = 42)
        assertEquals(42L, tabsOf().single { it.id == a }.shownAt)
    }

    @Test
    fun undoPutsAClosedTabBackInTheOrderThePersonGaveIt() = runBlocking {
        val a = tabs.open(firstWindow(personal), "https://a.example/")
        val b = tabs.open(firstWindow(personal), "https://b.example/")
        val c = tabs.open(firstWindow(personal), "https://c.example/")
        tabs.reorder(personal, listOf(c, a, b))
        val closed = tabs.closeRemembering(a, "https://a.example/", "A")!!
        val back = tabs.reopen(closed, atEnd = false, firstWindow(closed.profileId))!!
        assertEquals(listOf(c, back, b), tabsOf().map { it.id })

        val again = tabs.closeRemembering(back, "https://a.example/", "A")!!
        val atEnd = tabs.reopen(again, atEnd = true, firstWindow(again.profileId))!!
        assertEquals(listOf(c, b, atEnd), tabsOf().map { it.id })
    }

    @Test
    fun aNewWindowsTabGoesRightAfterItsOpenerAndIsSelected() = runBlocking {
        val a = tabs.open(firstWindow(personal), "https://a.example/")
        val b = tabs.open(firstWindow(personal), "https://b.example/")
        val fromA = tabs.openNextTo(a, "https://a.example/window")!!
        // A window of that window goes after it, and a second one of a's between them both and b.
        val fromWindow = tabs.openNextTo(fromA, null)!!
        val secondFromA = tabs.openNextTo(a, null)!!
        // From the last Tab, it goes at the end, and so does a Tab opened as usual.
        val fromB = tabs.openNextTo(b, null)!!
        val plain = tabs.open(firstWindow(personal))
        assertEquals(listOf(a, secondFromA, fromA, fromWindow, b, fromB, plain), tabsOf().map { it.id })
        assertEquals(plain, selected())
        tabs.close(plain)
        assertEquals(fromB, selected())
        assertEquals("https://a.example/window", tabsOf().single { it.id == fromA }.url)
        // An opener that closed meanwhile opens nothing.
        tabs.close(b)
        assertNull(tabs.openNextTo(b, null))
    }

    @Test
    fun closingTheSelectedTabSelectsTheMostRecentlyUsedOne() = runBlocking {
        val a = tabs.open(firstWindow(personal))
        val b = tabs.open(firstWindow(personal))
        val c = tabs.open(firstWindow(personal))
        tabs.select(a, WindowSlot.First)
        tabs.select(c, WindowSlot.First)
        tabs.close(c)
        assertEquals(listOf(a, b), tabsOf().map { it.id })
        assertEquals(a, selected())
    }

    @Test
    fun closingTheLastTabLeavesAnEmptyOne() = runBlocking {
        val only = tabs.open(firstWindow(personal), "https://example.com/")
        tabs.close(only)
        val replacement = tabsOf().single()
        assertNull(replacement.url)
        assertEquals(true, replacement.id != only)
    }

    @Test
    fun theAddressTitleAndScrollPositionAreKept() = runBlocking {
        val id = tabs.open(firstWindow(personal))
        tabs.savePage(id, "https://example.com/page", "A page")
        tabs.saveScroll(id, 1234)
        val saved = tabsOf().single()
        assertEquals("https://example.com/page", saved.url)
        assertEquals("A page", saved.title)
        assertEquals(1234, saved.scrollY)
    }

    @Test
    fun eachProfileHasItsOwnTabsAndSelection() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val mine = tabs.open(firstWindow(personal), "https://example.com/")
        val theirs = tabs.open(firstWindow(work), "https://example.org/")
        tabs.open(firstWindow(work))
        tabs.select(theirs, WindowSlot.First)
        assertEquals(listOf(mine), tabsOf(personal).map { it.id })
        assertEquals(mine, selected(personal))
        assertEquals(theirs, selected(work))
    }

    @Test
    fun aMoveCarriesOnlyTheAddressClosesTheOriginalAndActivatesTheTarget() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        profiles.activate(personal)
        val keep = tabs.open(firstWindow(personal), "https://example.com/keep")
        val original = tabs.open(firstWindow(personal))
        tabs.savePage(original, "https://example.com/inbox", "Inbox (3) for the Personal Account")
        tabs.saveScroll(original, 900)

        val moved = tabs.move(original, firstWindow(work), "https://example.com/inbox")!!.tab

        assertEquals(listOf(keep), tabsOf(personal).map { it.id })
        val arrived = tabsOf(work).single { it.id == moved }
        assertEquals("https://example.com/inbox", arrived.url)
        // The title and scroll position belong to the source Profile's page (ADR 0003).
        assertEquals("", arrived.title)
        assertEquals(0, arrived.scrollY)
        assertEquals(moved, selected(work))
        assertEquals(work, profiles.activeProfile.first()!!.id)
    }

    @Test
    fun undoAfterAMoveClosesTheMovedTabsAndPutsTheOriginalsBackInTheSourceProfile() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        profiles.activate(personal)
        val a = tabs.open(firstWindow(personal), "https://a.example/")
        val b = tabs.open(firstWindow(personal), "https://b.example/")
        val c = tabs.open(firstWindow(personal), "https://c.example/")
        tabs.select(b, WindowSlot.First)
        val moved = tabs.move(listOf(Moving(a, "https://a.example/", "A"), Moving(b, "https://b.example/", "B")), firstWindow(work))
        assertEquals(listOf(c), tabsOf(personal).map { it.id })
        assertEquals(listOf("https://a.example/", "https://b.example/"), tabsOf(work).map { it.url })
        // Remembered where they were, in the same step.
        assertEquals(listOf(a, b), moved.map { it.closed!!.tabId })
        assertEquals(work, profiles.activeProfile.first()!!.id)

        val back = tabs.undoMove(firstWindow(personal), moved, shown = b)
        assertEquals(listOf(a, b, c), tabsOf(personal).map { it.id })
        assertEquals(listOf(a, b), back)
        assertEquals(b, selected(personal))
        assertEquals(personal, profiles.activeProfile.first()!!.id)
        assertTrue(tabsOf(work).none { it.url == "https://a.example/" || it.url == "https://b.example/" })
        // Taken off Recently closed again.
        assertEquals(0, database.closedTabs().observe(personal.value.toLong()).first().size)
    }

    @Test
    fun undoAfterAMoveWhoseOriginalsWereClearedKeepsTheMovedTabs() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        profiles.activate(personal)
        val a = tabs.open(firstWindow(personal), "https://a.example/")
        val b = tabs.open(firstWindow(personal), "https://b.example/")
        tabs.open(firstWindow(personal), "https://c.example/")
        val moved = tabs.move(listOf(Moving(a, "https://a.example/", "A"), Moving(b, "https://b.example/", "B")), firstWindow(work))
        // Clear browsing data takes the originals off Recently closed while "Undo" still shows.
        ClosedTabRepository(database.closedTabs()).clear(personal)

        assertEquals(emptyList<TabId>(), tabs.undoMove(firstWindow(personal), moved, shown = b))
        assertEquals(listOf("https://a.example/", "https://b.example/"), tabsOf(work).map { it.url })
        assertEquals(listOf("https://c.example/"), tabsOf(personal).map { it.url })
    }

    @Test
    fun movingAProfilesLastTabLeavesItAnEmptyOne() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val only = tabs.open(firstWindow(personal), "https://example.com/")
        tabs.move(only, firstWindow(work), "https://example.com/")
        assertNull(tabsOf(personal).single().url)
    }

    @Test
    fun undoingTheMoveOrTheCloseOfAProfilesLastTabTakesTheEmptyOneAway() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        profiles.activate(personal)
        val only = tabs.open(firstWindow(personal), "https://example.com/")
        val moved = tabs.move(listOf(Moving(only, "https://example.com/", "Example")), firstWindow(work))
        tabs.undoMove(firstWindow(personal), moved, shown = only)
        assertEquals(listOf("https://example.com/"), tabsOf(personal).map { it.url })

        val closed = tabs.closeRemembering(only, "https://example.com/", "Example")!!
        assertNull(tabsOf(personal).single().url)
        tabs.reopen(closed, atEnd = false, firstWindow(closed.profileId))
        assertEquals(listOf("https://example.com/"), tabsOf(personal).map { it.url })

        // An empty Tab beside a page stays: only a Profile's one and only empty Tab is replaced.
        tabs.open(firstWindow(personal), "https://example.org/")
        tabs.open(firstWindow(personal), null)
        val again = tabs.closeRemembering(tabsOf(personal).first { it.url == "https://example.com/" }.id, "https://example.com/", "Example")!!
        tabs.reopen(again, atEnd = false, firstWindow(again.profileId))
        assertEquals(3, tabsOf(personal).size)

        // An empty Tab the person had before the closed Tab opened stays too.
        tabsOf(personal).forEach { tabs.close(it.id) }
        val empty = tabsOf(personal).single()
        assertNull(empty.url)
        val page = tabs.open(firstWindow(personal), "https://example.net/")
        val pageClosed = tabs.closeRemembering(page, "https://example.net/", "Net")!!
        assertEquals(listOf(empty.id), tabsOf(personal).map { it.id })
        tabs.reopen(pageClosed, atEnd = false, firstWindow(pageClosed.profileId))
        assertEquals(setOf(empty.id), tabsOf(personal).filter { it.url == null }.map { it.id }.toSet())
        assertEquals(2, tabsOf(personal).size)
    }

    @Test
    fun aMoveToTheSameOrADeletedProfileDoesNothing() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val tab = tabs.open(firstWindow(personal), "https://example.com/")
        assertNull(tabs.move(tab, firstWindow(personal), "https://example.com/"))
        profiles.delete(work)
        assertNull(tabs.move(tab, firstWindow(work), "https://example.com/"))
        assertNull(tabs.openIn(firstWindow(work), "https://example.com/"))
        assertEquals(listOf(tab), tabsOf(personal).map { it.id })
        assertEquals(emptyList<SavedTab>(), tabsOf(work))
    }

    @Test
    fun openInProfileKeepsTheOriginalAndActivatesTheTarget() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        profiles.activate(personal)
        val original = tabs.open(firstWindow(personal), "https://example.com/doc")

        val copy = tabs.openIn(firstWindow(work), "https://example.com/doc")!!

        assertEquals(listOf(original), tabsOf(personal).map { it.id })
        assertEquals("https://example.com/doc", tabsOf(work).single { it.id == copy }.url)
        assertEquals(copy, selected(work))
        assertEquals(work, profiles.activeProfile.first()!!.id)
    }

    @Test
    fun aLinkIsNotOpenedInADeletedProfile() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        val opened = tabs.openUrl(firstWindow(work), "https://example.com/")!!
        assertEquals(opened, selected(work))

        profiles.delete(work)
        assertNull(tabs.openUrl(firstWindow(work), "https://example.com/late"))
        assertEquals(emptyList<SavedTab>(), tabsOf(work))
    }

    @Test
    fun deletingAProfileClosesItsTabs() = runBlocking {
        val work = profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).id
        tabs.open(firstWindow(work), "https://example.org/secret")
        profiles.delete(work)
        assertEquals(emptyList<SavedTab>(), tabsOf(work))
    }
}
