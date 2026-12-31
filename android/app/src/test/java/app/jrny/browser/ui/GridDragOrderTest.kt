package app.jrny.browser.ui

import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabId
import org.junit.Assert.assertEquals
import org.junit.Test

/** The grid's order during a drag, while Tabs come and go (SPEC, "Tab Overview"). */
class GridDragOrderTest {
    private fun tab(id: Long, title: String = "t") = SavedTab(TabId(id), ProfileId("1"), "https://example.com/$id", title, scrollY = 0, selected = false)

    private fun ids(tabs: List<SavedTab>) = tabs.map { it.id.value }

    @Test
    fun aTabThatOpensDuringADragComesAfterTheDraggedOrder() {
        val shown = arrangedLike(listOf(tab(2), tab(1)), listOf(tab(1), tab(2), tab(3)))
        assertEquals(listOf(2L, 1L, 3L), ids(shown))
    }

    @Test
    fun aTabThatClosesDuringADragLeavesTheGrid() {
        assertEquals(listOf(1L), ids(arrangedLike(listOf(tab(2), tab(1)), listOf(tab(1)))))
    }

    @Test
    fun eachCardShowsItsTabAsItIsNow() {
        assertEquals("new title", arrangedLike(listOf(tab(1, "old")), listOf(tab(1, "new title"))).single().title)
    }
}
