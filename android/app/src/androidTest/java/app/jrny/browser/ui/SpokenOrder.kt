package app.jrny.browser.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * What a screen reader says on this screen, one entry per stop: the merged semantics tree, where a
 * row and its texts are one stop, walked depth first. With [byPosition], each node's children go
 * top to bottom, then left to right, as Compose orders them for TalkBack, by where each starts
 * even when scrolled out of view; without it, in the
 * order the code lays them out. With a dialog open, only the dialog is read.
 */
fun SemanticsNodeInteractionsProvider.spokenStops(byPosition: Boolean): List<String> {
    val stops = mutableListOf<String>()
    fun walk(node: SemanticsNode) {
        val config = node.config
        val said = listOfNotNull(
            config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            config.getOrNull(SemanticsProperties.Text)?.joinToString(" "),
            config.getOrNull(SemanticsProperties.StateDescription),
        ).filter { it.isNotBlank() }
        if (said.isNotEmpty()) stops += said.joinToString(", ")
        val children = node.children
        (if (byPosition) children.sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x })) else children).forEach(::walk)
    }
    // A dialog is a window of its own over the screen, and the reader stays in it.
    walk(onAllNodes(isRoot()).fetchSemanticsNodes().last())
    return stops
}

/**
 * Checks that a screen reader reaches each of [parts] in turn, each in a stop of its own after
 * the one before, and that the order the code lays the stops out in is the order they show in, so
 * TalkBack reads the screen as it looks. A part matches the first later stop that holds it.
 */
fun SemanticsNodeInteractionsProvider.assertSpokenInOrder(vararg parts: String) {
    fun reached(stops: List<String>): List<String> {
        var from = 0
        return parts.map { part ->
            val at = (from until stops.size).firstOrNull { part in stops[it] } ?: return@map "missing: $part"
            from = at + 1
            stops[at]
        }
    }
    val shown = spokenStops(byPosition = true)
    val laidOut = spokenStops(byPosition = false)
    val heard = reached(shown)
    assertTrue("heard in turn $heard, of $shown", heard.none { it.startsWith("missing: ") })
    assertEquals("as laid out as shown", heard, reached(laidOut))
}
