package app.jrny.browser.library

/**
 * What a bookmark file holds, in its order (SPEC, "Bookmark files"): Folders and bookmarks, each
 * bookmark naming its Folder by name, and how many of its addresses weren't web pages. Another
 * browser's Folders within Folders come as one Folder each, named by their path.
 */
data class BookmarkFile(
    val entries: List<FileEntry>,
    /** Addresses left out because they aren't `http` or `https` ones, such as `javascript:` or `place:`. */
    val notWeb: Int = 0,
    /** Bookmarks and Folders the file holds beyond the most a Profile keeps. A Folder left out gives its bookmarks to the top level. */
    val overLimit: Int = 0,
)

sealed interface FileEntry {
    /** A Folder, where the file starts it. [addedAt] is in milliseconds, or null when the file has no date. */
    data class Folder(val name: String, val addedAt: Long? = null) : FileEntry

    /** A bookmark, in the Folder named [folder] or at the top level with null. */
    data class Bookmark(val url: String, val title: String, val addedAt: Long? = null, val folder: String? = null) : FileEntry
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
) {
    sealed interface Step {
        /** A Folder to add, found by [key], its name in lower case, as backups and sync find one. */
        data class NewFolder(val key: String, val name: String, val addedAt: Long?) : Step

        /** A bookmark to add, in the Folder of [folder], a key, or at the top level with null. */
        data class NewBookmark(val url: String, val title: String, val addedAt: Long?, val folder: String?) : Step
    }

    val bookmarks: Int get() = steps.count { it is Step.NewBookmark }
    val folders: Int get() = steps.count { it is Step.NewFolder }

    companion object {
        /** The most bookmarks and Folders a Profile keeps: what a backup holds of one (SPEC, "Backup"). */
        const val MAX_BOOKMARKS = 10_000
        const val MAX_FOLDERS = 1_000

        /** What joins the names of another browser's Folders within Folders, "Work / Clients". */
        const val PATH_SEPARATOR = " / "

        /** A Folder's key: its name in lower case, as a backup's merge and sync compare names. */
        fun key(name: String): String = name.lowercase()

        /**
         * What [file] adds to a Profile that has the bookmarks [have], by address, and the Folders
         * [haveFolders], their names by key. A Folder the Profile has takes the file's bookmarks of
         * that name; a new one is added only when a bookmark goes in it, and a path that starts
         * with a Folder's name, ignoring case, is spelled as that Folder is. Once the Profile would hold
         * [MAX_FOLDERS], a new Folder is left out, and counted so, and its bookmarks go to the top
         * level; once it would hold [MAX_BOOKMARKS], the rest are left out. Only Folders that get a
         * bookmark count toward the limit.
         */
        fun plan(file: BookmarkFile, have: Set<String>, haveFolders: Map<String, String>): BookmarkImport {
            val seen = HashSet(have)
            val folders = HashSet(haveFolders.keys)
            val names = HashMap(haveFolders)
            var bookmarks = have.size
            var already = 0
            var overLimit = file.overLimit
            // A new Folder waits here, in its place, until a bookmark goes in it.
            val waiting = LinkedHashMap<String, Step.NewFolder>()
            val dropped = HashSet<String>()
            val steps = ArrayList<Step>()
            file.entries.forEach { entry ->
                when (entry) {
                    is FileEntry.Folder -> {
                        val key = key(entry.name)
                        if (key !in folders && key !in waiting) {
                            val name = respelled(entry.name, names)
                            names[key] = name
                            val folder = Step.NewFolder(key, name, entry.addedAt)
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
                                val key = entry.folder?.let(::key)
                                val folder = key?.takeIf { it in folders || (it in waiting && folders.size < MAX_FOLDERS) }
                                folder?.let(waiting::remove)?.let { folders += it.key }
                                if (key != null && folder == null && key in waiting && dropped.add(key)) overLimit++
                                steps += Step.NewBookmark(entry.url, entry.title, entry.addedAt, folder)
                            }
                        }
                    }
                }
            }
            // A Folder no bookmark went in isn't added.
            val empty = waiting.values.toSet()
            return BookmarkImport(steps.filter { it !in empty }, already, overLimit, file.notWeb)
        }

        /** [path] with its longest start that names a Folder in [names], by key, spelled as that Folder is. */
        private fun respelled(path: String, names: Map<String, String>): String {
            val parts = path.split(PATH_SEPARATOR)
            for (i in parts.size - 1 downTo 1) {
                val known = names[key(parts.take(i).joinToString(PATH_SEPARATOR))] ?: continue
                val name = known + PATH_SEPARATOR + parts.drop(i).joinToString(PATH_SEPARATOR)
                // A spelling of another length, which some letters' lower case has, would change the key.
                return if (key(name) == key(path)) name else path
            }
            return path
        }
    }
}
