package app.jrny.browser.library

/**
 * What a bookmark file holds, in its order (SPEC, "Bookmark files"): Folders and bookmarks, each
 * bookmark naming its Folder by its path, and how many of its addresses weren't web pages.
 */
data class BookmarkFile(
    val entries: List<FileEntry>,
    /** Addresses left out because they aren't `http` or `https` ones, such as `javascript:` or `place:`. */
    val notWeb: Int = 0,
    /** Bookmarks and Folders the file holds beyond the most a Profile keeps. A Folder left out gives its bookmarks to the Folder it is in. */
    val overLimit: Int = 0,
)

sealed interface FileEntry {
    /**
     * A Folder, where the file starts it, by its [path]: the names of the Folders it is in, top level
     * first, and its own. [addedAt] is in milliseconds, or null when the file has no date.
     */
    data class Folder(val path: List<String>, val addedAt: Long? = null) : FileEntry

    /** A bookmark, in the Folder at the path [folder] or at the top level with null. */
    data class Bookmark(val url: String, val title: String, val addedAt: Long? = null, val folder: List<String>? = null) : FileEntry
}

/**
 * The bookmarks and Folders a [BookmarkFile] adds to a Profile, in the file's order: what the
 * Profile has stays as it is, so importing the same file again adds nothing.
 */
data class BookmarkImport(
    val steps: List<Step>,
    /** The file's bookmarks the Profile has already, by address. */
    val already: Int,
    /** Bookmarks and Folders left out because the Profile would hold more than it keeps. */
    val overLimit: Int,
    val notWeb: Int,
    /** The name of the new Folder every new bookmark goes in, or null when they keep the file's places. */
    val into: String? = null,
) {
    sealed interface Step {
        /**
         * A Folder to add, found by [key], its path's key ([FolderTree.key]), as backups and sync
         * find one, inside the Folder of [parent], a key, or at the top level with null.
         */
        data class NewFolder(val key: String, val parent: String?, val name: String, val addedAt: Long?, val collapsed: Boolean = false) : Step

        /** A bookmark to add, in the Folder of [folder], a key, or at the top level with null. */
        data class NewBookmark(val url: String, val title: String, val addedAt: Long?, val folder: String?) : Step
    }

    val bookmarks: Int get() = steps.count { it is Step.NewBookmark }
    val folders: Int get() = steps.count { it is Step.NewFolder }

    companion object {
        /** The most bookmarks and Folders a Profile keeps: what a backup holds of one (SPEC, "Backup"). */
        const val MAX_BOOKMARKS = 10_000
        const val MAX_FOLDERS = 1_000

        /**
         * More new bookmarks than this, and the import question puts them in a new Folder at
         * first, so they don't push the Tabs down the Tab list.
         */
        const val FOLDER_FROM = 20

        /**
         * [base], or "[base] 2", "[base] 3" and on: the first that names no top-level Folder of
         * [haveFolders], by key, and fits a Folder's name.
         */
        fun freeName(base: String, haveFolders: Set<String>): String =
            generateSequence(1) { it + 1 }
                .map { n -> if (n == 1) base.take(FolderName.MAX_LENGTH) else " $n".let { base.take(FolderName.MAX_LENGTH - it.length).trimEnd() + it } }
                .first { FolderTree.key(listOf(it)) !in haveFolders }

        /**
         * As [plan], with every bookmark of [file] in a new top-level Folder named after [base]
         * ([freeName]), which comes collapsed, and the file's Folders inside it. A Folder the
         * file nests [FolderTree.MAX_DEPTH] deep is left out then, and its bookmarks go to the
         * Folder it is in. A Profile that keeps no more Folders gets the plain [plan], with no [into].
         */
        fun plan(file: BookmarkFile, have: Set<String>, haveFolders: Set<String>, into: String?): BookmarkImport {
            if (into == null) return plan(file, have, haveFolders)
            val name = freeName(into, haveFolders)
            val inside = file.entries.mapNotNull { entry ->
                when (entry) {
                    is FileEntry.Folder -> entry.takeIf { it.path.size < FolderTree.MAX_DEPTH }?.copy(path = listOf(name) + entry.path)
                    is FileEntry.Bookmark -> entry.copy(folder = (listOf(name) + entry.folder.orEmpty()).take(FolderTree.MAX_DEPTH))
                }
            }
            val plan = plan(file.copy(entries = listOf(FileEntry.Folder(listOf(name))) + inside), have, haveFolders)
            val key = FolderTree.key(listOf(name))
            // A Profile with the most Folders it keeps gets no new one: the file's places then stand, as the question says.
            if (plan.steps.none { it is Step.NewFolder && it.key == key }) return plan(file, have, haveFolders)
            return plan.copy(
                steps = plan.steps.map { if (it is Step.NewFolder && it.key == key) it.copy(collapsed = true) else it },
                into = name,
            )
        }

        /**
         * What [file] adds to a Profile that has the bookmarks [have], by address, and the Folders
         * [haveFolders], by the keys of their paths. A Folder the Profile has at a path, ignoring
         * case, takes the file's bookmarks there and keeps its spelling; a new one is added only
         * when a bookmark goes in it or in a Folder inside it. Once the Profile would hold
         * [MAX_FOLDERS], a new Folder is left out, and counted so, and its bookmarks go to the
         * Folder it is in; once it would hold [MAX_BOOKMARKS], the rest are left out.
         */
        fun plan(file: BookmarkFile, have: Set<String>, haveFolders: Set<String>): BookmarkImport {
            val seen = HashSet(have)
            val folders = HashSet(haveFolders)
            var bookmarks = have.size
            var already = 0
            var overLimit = file.overLimit
            // A new Folder waits here until a bookmark goes in it or in a Folder inside it.
            val waiting = HashMap<String, Step.NewFolder>()
            val dropped = HashSet<String>()
            val steps = ArrayList<Step>()
            file.entries.forEach { entry ->
                when (entry) {
                    is FileEntry.Folder -> {
                        val key = FolderTree.key(entry.path)
                        if (key !in folders && key !in waiting) {
                            val parent = entry.path.dropLast(1).takeIf { it.isNotEmpty() }?.let(FolderTree::key)
                            val folder = Step.NewFolder(key, parent, entry.path.last(), entry.addedAt)
                            waiting[key] = folder
                            steps += folder
                        }
                    }
                    is FileEntry.Bookmark -> {
                        when {
                            entry.url in seen -> if (entry.url in have) already++
                            bookmarks >= MAX_BOOKMARKS -> overLimit++
                            else -> {
                                seen += entry.url
                                bookmarks++
                                val path = entry.folder.orEmpty()
                                // From the top down, each Folder of the path that is here or can still be added.
                                var placed: String? = null
                                for (depth in 1..path.size) {
                                    val key = FolderTree.key(path.take(depth))
                                    if (key !in folders) {
                                        if (key !in waiting || folders.size >= MAX_FOLDERS) {
                                            if (key in waiting && dropped.add(key)) overLimit++
                                            break
                                        }
                                        folders += key
                                    }
                                    placed = key
                                }
                                steps += Step.NewBookmark(entry.url, entry.title, entry.addedAt, placed)
                            }
                        }
                    }
                }
            }
            // A Folder that holds no new bookmark, not even in a Folder inside it, isn't added.
            return BookmarkImport(steps.filter { it !is Step.NewFolder || it.key in folders }, already, overLimit, file.notWeb)
        }
    }
}
