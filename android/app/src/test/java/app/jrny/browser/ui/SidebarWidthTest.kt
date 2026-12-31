package app.jrny.browser.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Sidebar widens with Android's text size, and the page keeps its room (SPEC, "Layout"). */
class SidebarWidthTest {
    @Test
    fun theSidebarWidensWithTheTextSizeUpToAShareMore() {
        assertEquals(288f, sidebarWidth(1280.dp, 1f).value, 0.01f)
        // Smaller text never narrows it.
        assertEquals(288f, sidebarWidth(1280.dp, 0.85f).value, 0.01f)
        assertEquals(374.4f, sidebarWidth(1280.dp, 1.3f).value, 0.01f)
        assertEquals(403.2f, sidebarWidth(1280.dp, 2f).value, 0.01f)
    }

    @Test
    fun thePageKeepsAtLeastWhatItHasInTheNarrowestSidebarLayout() {
        // At 200% in an 900dp window, the page keeps 552dp.
        assertEquals(348f, sidebarWidth(900.dp, 2f).value, 0.01f)
        // At 840dp the Sidebar keeps its normal width.
        assertEquals(288f, sidebarWidth(840.dp, 2f).value, 0.01f)
    }
}
