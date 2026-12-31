package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a window's change of Profile writes while the other window shows one (ADR 0018). */
class WindowChangeTest {

    private val personal = ProfileId("1")
    private val work = ProfileId("2")

    @Test
    fun aWindowOpenedBesideTheOneShowingItsProfileJoinsIt() {
        val change = WindowChange(WindowSlot.Second, left = null, shown = personal, other = personal, fresh = true)
        assertEquals(TabList(personal, WindowSlot.Second, shared = true), change.joins)
        assertNull(change.handsOver)
    }

    @Test
    fun aRebuiltWindowKeepsItsOwnTabs() {
        assertNull(WindowChange(WindowSlot.Second, left = null, shown = personal, other = personal, fresh = false).joins)
    }

    @Test
    fun leavingOrClosingHandsTheTabsToTheOtherWindowOnlyWhileItShowsTheProfile() {
        assertEquals(personal, WindowChange(WindowSlot.First, left = personal, shown = work, other = personal, fresh = true).handsOver)
        assertEquals(personal, WindowChange(WindowSlot.First, left = personal, shown = null, other = personal, fresh = false).handsOver)
        assertNull(WindowChange(WindowSlot.First, left = personal, shown = work, other = null, fresh = true).handsOver)
        assertNull(WindowChange(WindowSlot.First, left = personal, shown = personal, other = personal, fresh = true).handsOver)
    }

    @Test
    fun switchingToTheOtherWindowsProfileJoinsItAndLeavesTheOldOneAlone() {
        val change = WindowChange(WindowSlot.First, left = work, shown = personal, other = personal, fresh = true)
        assertEquals(TabList(personal, WindowSlot.First, shared = true), change.joins)
        assertNull(change.handsOver)
    }

    @Test
    fun aListSharedWithTheOtherWindowHasOnlyItsOwnTabs() {
        val mine = SavedTab(TabId(1), personal, null, "", 0, selected = false, slot = WindowSlot.First)
        val theirs = mine.copy(id = TabId(2), slot = WindowSlot.Second)
        assertEquals(listOf(mine), listOf(mine, theirs).filter(TabList(personal, WindowSlot.First, shared = true)::has))
        assertEquals(listOf(mine, theirs), listOf(mine, theirs).filter(TabList.alone(personal, WindowSlot.First)::has))
    }
}
