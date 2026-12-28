package app.jrny.browser.library

import app.jrny.browser.profile.ProfileColor

/**
 * The color each Folder and bookmark is marked with: a Folder's own, or else that of the nearest
 * Folder it is in that has one, so a group stays one color at every level (ADR 0021).
 */
class FolderColors private constructor(private val folders: Map<Long, ProfileColor>, private val bookmarks: Map<Long, ProfileColor>) {
    fun folder(id: Long): ProfileColor? = folders[id]

    fun bookmark(id: Long): ProfileColor? = bookmarks[id]

    companion object {
        fun of(items: List<PinnedItem>): FolderColors {
            val folders = HashMap<Long, ProfileColor>()
            val bookmarks = HashMap<Long, ProfileColor>()
            fun walk(entries: List<PinnedItem>, above: ProfileColor?) {
                entries.forEach { entry ->
                    when (entry) {
                        is PinnedItem.Page -> above?.let { bookmarks[entry.bookmark.id] = it }
                        is PinnedItem.Group -> {
                            val color = entry.folder.color ?: above
                            color?.let { folders[entry.folder.id] = it }
                            walk(entry.folder.items, color)
                        }
                    }
                }
            }
            walk(items, null)
            return FolderColors(folders, bookmarks)
        }
    }
}
