package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateTabsTest {

    private val tabs = PrivateTabs()
    private val personal = ProfileId("1")
    private val work = ProfileId("2")

    private fun open(profile: ProfileId) = tabs.current(profile)?.tabs.orEmpty()

    private fun alone(profile: ProfileId) = TabList.alone(profile, WindowSlot.First)

    @Test
    fun aNewPrivateTabIsSelectedAndHasANegativeId() {
        val first = tabs.open(alone(personal))
        val second = tabs.open(alone(personal), "https://example.com/")
        assertTrue(first.value < 0 && second.value < 0)
        assertNotEquals(first, second)
        assertEquals(listOf(first, second), open(personal).map { it.id })
        assertEquals(listOf(false, true), open(personal).map { it.selected })
        assertTrue(open(personal).all { it.isPrivate })
        assertEquals("https://example.com/", open(personal).last().url)
    }

    @Test
    fun aPrivateTabCanOpenRightAfterAnother() {
        val a = tabs.open(alone(personal))
        val b = tabs.open(alone(personal))
        val window = tabs.open(alone(personal), "https://example.com/", after = a)
        assertEquals(listOf(a, window, b), open(personal).map { it.id })
        assertEquals(window, open(personal).single { it.selected }.id)
        // After one that is gone, it goes at the end.
        val last = tabs.open(alone(personal), after = TabId(-999))
        assertEquals(last, open(personal).last().id)
    }

    @Test
    fun selectingNoneLeavesTheProfilesNormalTabToShow() {
        val a = tabs.open(alone(personal))
        val b = tabs.open(alone(personal))
        tabs.select(alone(personal), a)
        assertEquals(listOf(true, false), open(personal).map { it.selected })
        tabs.select(alone(personal), null)
        assertEquals(listOf(false, false), open(personal).map { it.selected })
        assertEquals(listOf(a, b), open(personal).map { it.id })
    }

    @Test
    fun thePageAndScrollPositionAreKeptInMemory() {
        val id = tabs.open(alone(personal))
        tabs.savePage(personal, id, "https://example.com/page", "A page")
        tabs.saveScroll(personal, id, 800)
        val saved = open(personal).single()
        assertEquals("https://example.com/page", saved.url)
        assertEquals("A page", saved.title)
        assertEquals(800, saved.scrollY)
    }

    @Test
    fun theSessionEndsWithItsLastTabAndTheNextOneIsNew() {
        val a = tabs.open(alone(personal))
        val b = tabs.open(alone(personal))
        val first = tabs.current(personal)!!.session
        assertNull("one Private Tab is still open", tabs.close(personal, a))
        assertEquals(first, tabs.close(personal, b)!!.session)
        assertNull(tabs.current(personal))
        assertNull(tabs.close(personal, b))

        tabs.open(alone(personal))
        assertNotEquals(first, tabs.current(personal)!!.session)
    }

    @Test
    fun eachProfileHasItsOwnSession() {
        tabs.open(alone(personal))
        tabs.open(alone(work))
        assertNotEquals(tabs.current(personal)!!.session, tabs.current(work)!!.session)
        assertEquals(tabs.current(work)!!.session, tabs.closeAll(work)!!.session)
        assertNull(tabs.current(work))
        assertNull(tabs.closeAll(work))
        assertEquals(1, open(personal).size)
    }

    @Test
    fun closingEverythingEndsEverySession() {
        tabs.open(alone(personal))
        tabs.open(alone(personal))
        tabs.open(alone(work))
        val ended = tabs.closeAll()
        assertEquals(setOf(personal, work), ended.map { it.profile }.toSet())
        assertNull(tabs.current(personal))
        assertNull(tabs.current(work))
        assertEquals(emptyList<PrivateSession>(), tabs.closeAll())
    }

    @Test
    fun whileTwoWindowsShowAProfileEachSelectsItsOwnPrivateTabAndAClosingOneHandsThemOver() {
        val first = TabList(personal, WindowSlot.First, shared = true)
        val second = TabList(personal, WindowSlot.Second, shared = true)
        val a = tabs.open(first)
        val b = tabs.open(second)
        assertEquals(setOf(a, b), open(personal).filter { it.selected }.map { it.id }.toSet())
        // Leaving Private Tabs in one window leaves the other's shown.
        tabs.select(first, null)
        assertEquals(listOf(b), open(personal).filter { it.selected }.map { it.id })
        // The second window closes: its Private Tabs go on in the first, none of them shown there.
        tabs.apply(WindowChange(WindowSlot.Second, left = personal, shown = null, other = personal, fresh = false))
        assertEquals(listOf(WindowSlot.First, WindowSlot.First), open(personal).map { it.slot })
        assertTrue(open(personal).none { it.selected })
    }
}
