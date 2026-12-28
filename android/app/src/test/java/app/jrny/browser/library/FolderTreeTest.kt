package app.jrny.browser.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FolderTreeTest {

    // Work > Clients > Acme, and Home at the top level.
    private val tree = mapOf<Long, Long?>(1L to null, 2L to 1L, 3L to 2L, 4L to null)

    @Test
    fun aFolderNeverGoesIntoItselfOrAFolderInsideIt() {
        assertFalse(FolderTree.canMove(tree, 1, 1))
        assertFalse(FolderTree.canMove(tree, 1, 2))
        assertFalse(FolderTree.canMove(tree, 1, 3))
        assertTrue(FolderTree.canMove(tree, 1, 4))
        assertTrue(FolderTree.canMove(tree, 3, null))
        assertTrue(FolderTree.canMove(tree, 3, 4))
        // A Folder that isn't there goes nowhere, and nothing goes into one.
        assertFalse(FolderTree.canMove(tree, 9, null))
        assertFalse(FolderTree.canMove(tree, 3, 9))
    }

    @Test
    fun noMoveMakesTheTreeDeeperThanEight() {
        val chain = (1L..8L).associateWith { if (it == 1L) null else it - 1 }
        assertEquals(8, FolderTree.depth(chain, 8))
        val other = chain + mapOf(20L to null, 21L to 20L)
        assertEquals(2, FolderTree.height(other, 20))
        // Two levels on top of the 7th go to 9; on top of the 6th to 8.
        assertFalse(FolderTree.canMove(other, 20, 7))
        assertTrue(FolderTree.canMove(other, 20, 6))
    }

    @Test
    fun aKeyIsThePathInLowerCaseAndATopLevelFoldersIsItsName() {
        assertEquals("work", FolderTree.key(listOf("Work")))
        assertEquals("work\nclients", FolderTree.key(listOf("Work", "Clients")))
    }

    @Test
    fun aFilesParentMustComeFirstAndATooDeepFolderGoesBesideItsParent() {
        // A parent after its child, the Folder itself, or one not in the list, is the top level.
        assertEquals(listOf(null, 0, null, null, null), FolderTree.parents(listOf(1, 0, 2, 9, -1)))
        val chain = FolderTree.parents(listOf(null) + (0 until 9).toList())
        // The 9th and 10th go beside the 8th, into the 7th.
        assertEquals(listOf(null, 0, 1, 2, 3, 4, 5, 6, 6, 6), chain)
        assertEquals(listOf("a", "b"), FolderTree.paths(listOf("a", "b"), listOf(null, 0))[1])
    }

    /**
     * Thousands of random adds, moves and deletes, each through the rules the database keeps:
     * no Folder ever ends up within itself, without its parent, or deeper than 8.
     */
    @Test
    fun noOrderOfAddsMovesAndDeletesBreaksTheTree() {
        val random = Random(21)
        repeat(200) {
            val parents = mutableMapOf<Long, Long?>()
            var next = 1L
            repeat(60) {
                val ids = parents.keys.toList()
                when (random.nextInt(4)) {
                    0, 1 -> {
                        val parent = ids.randomOrNull(random)?.takeIf { random.nextBoolean() }
                        if (parent == null || FolderTree.depth(parents, parent) < FolderTree.MAX_DEPTH) parents[next++] = parent
                    }
                    2 -> if (ids.isNotEmpty()) {
                        val id = ids.random(random)
                        val to = ids.randomOrNull(random)?.takeIf { random.nextInt(5) > 0 }
                        if (FolderTree.canMove(parents, id, to)) parents[id] = to
                    }
                    else -> if (ids.isNotEmpty()) {
                        // Deleting gives what it held to its own parent.
                        val id = ids.random(random)
                        val up = parents.remove(id)
                        parents.replaceAll { _, parent -> if (parent == id) up else parent }
                    }
                }
                check(parents)
            }
        }
    }

    @Test
    fun anyListOfParentsInAFileMakesATree() {
        val random = Random(7)
        repeat(500) {
            val size = random.nextInt(1, 40)
            val wanted = List(size) { if (random.nextInt(4) == 0) null else random.nextInt(-2, size + 2) }
            val kept = FolderTree.parents(wanted)
            kept.forEachIndexed { index, parent -> assertTrue(parent == null || parent in 0 until index) }
            val asMap = kept.withIndex().associate { (index, parent) -> index.toLong() to parent?.toLong() }
            check(asMap)
        }
    }

    private fun check(parents: Map<Long, Long?>) {
        parents.forEach { (id, parent) ->
            assertTrue("$id's parent $parent is gone", parent == null || parent in parents)
            // Walking up ends at the top level within the depth bound, so there is no cycle.
            var at: Long? = id
            var depth = 0
            while (at != null) {
                depth++
                assertTrue("$id is within itself or too deep", depth <= FolderTree.MAX_DEPTH)
                at = parents[at]
            }
        }
    }
}
