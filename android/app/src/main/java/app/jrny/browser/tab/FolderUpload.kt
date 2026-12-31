package app.jrny.browser.tab

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/**
 * A folder a page's folder field gets (SPEC, "File upload"): the person picks it in Android's
 * folder picker, which lets Okapi read it until the app ends. GeckoView 162 reads the folder's
 * files itself, by their content addresses, so nothing is copied and nothing stays on the device.
 * It lists the whole folder at once, so a folder of more than [MAX_FILES] files and folders isn't
 * handed over. GeckoView 162 takes a folder only from the device's own storage, the one Android's
 * Files app shows as the device; one from another app, a cloud drive's say, reaches the page as
 * no folder at all, so Okapi says so instead.
 */
internal object FolderUpload {
    /** The most files and folders, in all, a folder field gets. */
    const val MAX_FILES = 1_000

    sealed interface Fit {
        /** It fits; [name] is the folder's, as its app names it, and [files] how many files it and its folders hold. */
        data class Fits(val name: String, val files: Int) : Fit

        data object TooMany : Fit

        data object Unreadable : Fit

        /** It isn't on the device's own storage, so the engine can't hand it to the page. */
        data object Elsewhere : Fit
    }

    /** Whether the folder [tree] holds at most [MAX_FILES] files and folders; it stops counting past them. Off the main thread. */
    fun fit(context: Context, tree: Uri): Fit {
        val resolver = context.contentResolver
        var count = 0
        var files = 0
        val folders = ArrayDeque<String>()
        val name: String
        try {
            val root = DocumentsContract.getTreeDocumentId(tree)
            name = resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, root), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
                .filterNot { it.isISOControl() }.take(MAX_NAME)
            folders += root
            while (folders.isNotEmpty()) {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folders.removeFirst())
                resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE), null, null, null)?.use { rows ->
                    while (rows.moveToNext()) {
                        if (++count > MAX_FILES) return Fit.TooMany
                        if (rows.getString(1) == Document.MIME_TYPE_DIR) folders += rows.getString(0) else files++
                    }
                } ?: return Fit.Unreadable
            }
        } catch (_: RuntimeException) {
            // A provider that refuses or fails, or an address that isn't a folder's.
            return Fit.Unreadable
        }
        return if (tree.authority in storages) Fit.Fits(name, files) else Fit.Elsewhere
    }

    /** The provider of the device's own storage, the only one whose folders GeckoView 162 resolves. */
    private const val DEVICE_STORAGE = "com.android.externalstorage.documents"

    /** The providers whose folders fit: the device's own storage, and for a test another one it names. */
    @androidx.annotation.VisibleForTesting
    internal var storages = setOf(DEVICE_STORAGE)

    /** The longest folder name the question shows. */
    private const val MAX_NAME = 80
}
