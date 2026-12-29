package app.jrny.browser.backup

/** Where an export or an import of a backup stands, for the window to show (SPEC, "Backup"). */
sealed interface BackupStep {
    /** Writing the file the person chose. */
    data object Exporting : BackupStep

    /** Written. [visitsLeftOut] of the oldest visits stayed out, so the file isn't too large to import again. */
    data class Exported(val visitsLeftOut: Int = 0) : BackupStep

    /** Reading the file the person chose, or trying their password on it. */
    data object Reading : BackupStep

    /** The file is encrypted. [wrong] says the last password didn't open it. */
    data class NeedsPassword(val wrong: Boolean = false) : BackupStep

    /** The file is open: the person sees what it holds and chooses how to import it. */
    data class Ready(val summary: BackupSummary) : BackupStep

    data object Importing : BackupStep

    data class Imported(val mode: ImportMode) : BackupStep

    data class Failed(val failure: BackupFailure) : BackupStep

    /** Writing the Active Profile's bookmarks to the file the person chose (SPEC, "Bookmark files"). */
    data object ExportingBookmarks : BackupStep

    /** The bookmarks are saved as a file other browsers import. */
    data object BookmarksExported : BackupStep

    /** Reading the bookmark file the person chose. */
    data object ReadingBookmarks : BackupStep

    /** The file is read: the person sees what it adds to which Profile and says yes. */
    data class BookmarksReady(val summary: BookmarkSummary) : BackupStep

    data object ImportingBookmarks : BackupStep

    /** The file's bookmarks are in the Profile [profile] names, in the new Folder [folder] or in the file's places, and "Undo" can take them out again. */
    data class BookmarksImported(val profile: String, val folder: String? = null) : BackupStep

    /** "Undo" took out what the import added. */
    data object BookmarksUndone : BackupStep
}

/**
 * What a bookmark file adds to the Profile [profile] names: [bookmarks] new bookmarks, [folders] new
 * Folders, and how many of its bookmarks are there [already], aren't web addresses ([notWeb]) or
 * don't fit under the Profile's limits ([overLimit]). [newFolder] is the name of the new Folder they
 * can go in instead, which adds [foldersInIt] new Folders, and [inFolder] whether that is the
 * choice at first, as for a large file.
 */
data class BookmarkSummary(
    val profile: String,
    val bookmarks: Int,
    val folders: Int,
    val already: Int,
    val notWeb: Int,
    val overLimit: Int,
    val newFolder: String? = null,
    val foldersInIt: Int = folders,
    val inFolder: Boolean = false,
)

enum class BackupFailure {
    /** The chosen place couldn't be written to. */
    CantWrite,

    /** The chosen file couldn't be read. */
    CantRead,

    /** The database refused the import, so nothing was imported. */
    CantImport,

    /** It isn't an Okapi backup, or it is damaged. */
    NotABackup,

    /** A later version of Okapi made it. */
    TooNew,

    /** Larger than any backup Okapi makes. */
    TooLarge,

    /** The backup would be larger than Okapi can import, so it wasn't saved. */
    TooLargeToSave,

    /** The bookmarks couldn't be written to the chosen place. */
    CantWriteBookmarks,

    /** The chosen file holds no bookmark: it isn't a bookmark file. */
    NoBookmarks,

    /** Larger than any bookmark file Okapi reads. */
    BookmarksTooLarge,

    /** The database refused the bookmarks, so none was imported. */
    CantImportBookmarks;

    companion object {
        fun of(problem: BackupProblem): BackupFailure = when (problem) {
            BackupProblem.NotABackup, BackupProblem.WrongPassword -> NotABackup
            BackupProblem.TooNew -> TooNew
            BackupProblem.TooLarge -> TooLarge
        }
    }
}
