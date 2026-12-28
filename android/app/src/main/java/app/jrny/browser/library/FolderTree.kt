package app.jrny.browser.library

/**
 * The rules of Folders within Folders (ADR 0021). On a device a Folder names its parent by id;
 * between devices and in files it is known by its path, the names from the top level down.
 */
object FolderTree {
    /** The deepest a Folder is: a top-level Folder is at depth 1. */
    const val MAX_DEPTH = 8

    /**
     * What names a Folder on every device and in every file: its path in lower case. A top-level
     * Folder's key is its name in lower case, as before Folders nested.
     */
    fun key(path: List<String>): String = path.joinToString("\n") { it.lowercase() }

    /**
     * The depth of [id] in the tree [parents] gives, each Folder's parent or null: 1 at the top
     * level. A parent that isn't in [parents] counts as the top level.
     */
    fun depth(parents: Map<Long, Long?>, id: Long): Int {
        var depth = 1
        var at = parents[id]
        val seen = hashSetOf(id)
        while (at != null && at in parents && seen.add(at)) {
            depth++
            at = parents[at]
        }
        return depth
    }

    /** How many levels [id] and the Folders inside it take: 1 for a Folder that holds none. */
    fun height(parents: Map<Long, Long?>, id: Long): Int {
        val children = parents.entries.groupBy({ it.value }, { it.key })
        var height = 0
        var level = listOf(id)
        val seen = hashSetOf<Long>()
        while (level.isNotEmpty()) {
            height++
            level = level.flatMap { children[it].orEmpty() }.filter(seen::add)
        }
        return height
    }

    /**
     * Whether Folder [id] may go into [to], or to the top level with null: never into itself or a
     * Folder inside it, and never so the tree is deeper than [MAX_DEPTH]. The one check of every
     * change of parent on a device.
     */
    fun canMove(parents: Map<Long, Long?>, id: Long, to: Long?): Boolean {
        if (id !in parents || (to != null && to !in parents)) return false
        if (to == null) return true
        var at: Long? = to
        val seen = hashSetOf<Long>()
        while (at != null && seen.add(at)) {
            if (at == id) return false
            at = parents[at]
        }
        return depth(parents, to) + height(parents, id) <= MAX_DEPTH
    }

    /**
     * The parents a file's Folders keep, each Folder naming its parent by place in the file's list
     * of Folders. A parent must come before its child, so no file can make a cycle: a later one, or
     * one that isn't in the list, is the top level. A Folder deeper than [MAX_DEPTH] goes beside
     * its parent at that depth.
     */
    fun parents(parents: List<Int?>): List<Int?> {
        val kept = ArrayList<Int?>(parents.size)
        val depths = IntArray(parents.size)
        parents.forEachIndexed { index, wanted ->
            var parent = wanted?.takeIf { it in 0 until index }
            while (parent != null && depths[parent] >= MAX_DEPTH) parent = kept[parent]
            kept += parent
            depths[index] = (parent?.let { depths[it] } ?: 0) + 1
        }
        return kept
    }

    /** Each Folder's path: its parents' names and its own, given each one's [names] and kept [parents]. */
    fun paths(names: List<String>, parents: List<Int?>): List<List<String>> {
        val paths = ArrayList<List<String>>(names.size)
        names.forEachIndexed { index, name -> paths += (parents[index]?.let { paths[it] } ?: emptyList()) + name }
        return paths
    }
}
